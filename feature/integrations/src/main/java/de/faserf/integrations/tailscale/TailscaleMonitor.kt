// SPDX-License-Identifier: MIT
package de.faserf.integrations.tailscale

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Monitors local Android VPN transport state and wraps official Tailscale intents
 * (`com.tailscale.ipn`): connect/disconnect broadcasts, app launch, and Taildrop share.
 */
class TailscaleMonitor(private val context: Context) {
    private val app = context.applicationContext
    private val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val _isVpnConnected = MutableStateFlow(checkVpnNow())
    val isVpnConnected: StateFlow<Boolean> = _isVpnConnected.asStateFlow()

    private var registered = false
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _isVpnConnected.value = checkVpnNow()
        }

        override fun onLost(network: Network) {
            _isVpnConnected.value = checkVpnNow()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            _isVpnConnected.value = checkVpnNow()
        }
    }

    fun start() {
        if (registered || cm == null) return
        val manager = cm ?: return
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        runCatching {
            manager.registerNetworkCallback(req, callback)
            registered = true
            _isVpnConnected.value = checkVpnNow()
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed registering VPN callback", err)
        }
    }

    fun stop() {
        if (!registered || cm == null) return
        val manager = cm ?: return
        runCatching { manager.unregisterNetworkCallback(callback) }
        registered = false
    }

    fun checkVpnNow(): Boolean = runCatching {
        val manager = cm ?: return@runCatching false
        @Suppress("DEPRECATION")
        manager.allNetworks.any { net ->
            manager.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }
    }.getOrDefault(false)

    fun isTailscaleInstalled(): Boolean = runCatching {
        app.packageManager.getPackageInfo(TAILSCALE_PKG, PackageManager.GET_META_DATA)
        true
    }.getOrDefault(false)

    fun sendConnect(): Result<Unit> = sendVpnBroadcast(ACTION_CONNECT)

    fun sendDisconnect(): Result<Unit> = sendVpnBroadcast(ACTION_DISCONNECT)

    fun toggle(): Result<Unit> = if (checkVpnNow()) sendDisconnect() else sendConnect()

    fun openTailscaleApp(): Boolean {
        val intent = app.packageManager.getLaunchIntentForPackage(TAILSCALE_PKG) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            app.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun shareViaTaildrop(uri: Uri, mimeType: String = "*/*"): Boolean {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            setPackage(TAILSCALE_PKG)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return runCatching {
            app.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun sendVpnBroadcast(action: String): Result<Unit> = runCatching {
        val intent = Intent(action).setClassName(TAILSCALE_PKG, TAILSCALE_RECEIVER)
        app.sendBroadcast(intent)
    }.onFailure { err ->
        FaserfLogger.w(TAG, "Tailscale broadcast failed ($action)", err)
    }

    companion object {
        private const val TAG = "TailscaleMonitor"
        const val TAILSCALE_PKG = "com.tailscale.ipn"
        const val TAILSCALE_RECEIVER = "com.tailscale.ipn.IPNReceiver"
        const val ACTION_CONNECT = "com.tailscale.ipn.CONNECT_VPN"
        const val ACTION_DISCONNECT = "com.tailscale.ipn.DISCONNECT_VPN"
    }
}
