// SPDX-License-Identifier: MIT
package de.faserf.feature.privatedns

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import de.faserf.common.FaserfLogger
import de.faserf.privatedns.PrivateDnsApplyResult
import de.faserf.privatedns.PrivateDnsController
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Monitors Wi-Fi SSID, metered cellular data, and VPN/Tailscale network transitions via
 * [ConnectivityManager.NetworkCallback] and applies matching [PrivateDnsController] auto-rules.
 */
class PrivateDnsAutoSwitchMonitor(
    context: Context,
    private val controller: PrivateDnsController = PrivateDnsController.create(context),
    private val onApplied: ((PrivateDnsApplyResult) -> Unit)? = null,
) {
    private val appContext = context.applicationContext
    private val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val started = AtomicBoolean(false)
    @Volatile private var lastSnapshot: NetworkSnapshot? = null

    private val callback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
            override fun onAvailable(network: Network) = evaluate()
            override fun onLost(network: Network) = evaluate()
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = evaluate()
        }
    } else {
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = evaluate()
            override fun onLost(network: Network) = evaluate()
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = evaluate()
        }
    }

    fun start() {
        val manager = cm ?: return
        if (!started.compareAndSet(false, true)) return
        val request = NetworkRequest.Builder()
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .build()
        runCatching {
            manager.registerNetworkCallback(request, callback)
            evaluate(force = true)
        }.onFailure { err ->
            started.set(false)
            FaserfLogger.w(TAG, "Failed registering Private DNS network monitor", err)
        }
    }

    fun stop() {
        if (!started.compareAndSet(true, false)) return
        runCatching {
            cm?.unregisterNetworkCallback(callback)
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed unregistering Private DNS network monitor", err)
        }
    }

    fun evaluate(force: Boolean = false) {
        val snapshot = captureSnapshot()
        if (!force && snapshot == lastSnapshot) return
        lastSnapshot = snapshot
        val res = runCatching {
            controller.applyAutoRules(
                wifiSsid = snapshot.wifiSsid,
                isMobileData = snapshot.isMeteredCellular,
                isTailscaleConnected = snapshot.isVpnConnected,
            )
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed applying Private DNS auto-rules", err)
        }.getOrNull() ?: return
        onApplied?.invoke(res)
    }

    private fun captureSnapshot(): NetworkSnapshot {
        val manager = cm ?: return NetworkSnapshot("", isMeteredCellular = false, isVpnConnected = false)
        var hasWifi = false
        var hasCellular = false
        var isMetered = manager.isActiveNetworkMetered
        var hasVpn = false
        var ssid = ""

        @Suppress("DEPRECATION")
        val networks = runCatching { manager.allNetworks }.getOrDefault(emptyArray())
        for (net in networks) {
            val caps = manager.getNetworkCapabilities(net) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                hasVpn = true
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                hasWifi = true
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && ssid.isBlank()) {
                    val info = caps.transportInfo as? WifiInfo
                    ssid = cleanSsid(info?.ssid)
                }
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                hasCellular = true
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) {
                    isMetered = true
                }
            }
        }
        if (hasWifi && ssid.isBlank()) {
            ssid = readLegacyWifiSsid()
        }
        val isMeteredCellular = hasCellular && !hasWifi && isMetered
        return NetworkSnapshot(
            wifiSsid = ssid,
            isMeteredCellular = isMeteredCellular,
            isVpnConnected = hasVpn,
        )
    }

    @Suppress("DEPRECATION")
    private fun readLegacyWifiSsid(): String = runCatching {
        val wm = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return@runCatching ""
        cleanSsid(wm.connectionInfo?.ssid)
    }.getOrDefault("")

    private fun cleanSsid(raw: String?): String {
        val cleaned = raw?.trim()?.removeSurrounding("\"").orEmpty()
        return if (cleaned == "<unknown ssid>") "" else cleaned
    }

    private data class NetworkSnapshot(
        val wifiSsid: String,
        val isMeteredCellular: Boolean,
        val isVpnConnected: Boolean,
    )

    companion object {
        private const val TAG = "PrivateDnsAutoSwitch"
    }
}
