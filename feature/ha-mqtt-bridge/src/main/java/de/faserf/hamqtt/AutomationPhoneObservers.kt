// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CoroutineScope
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight zero-polling system observers registered directly on phones (even when
 * [HaMqttBridgeService] is disabled) so Home/Away presence, screen, battery, and
 * HA numeric-threshold automations run reliably on phones as well as TVs.
 */
internal object AutomationPhoneObservers {
    private const val TAG = "AutomationObservers"
    private val registered = AtomicBoolean(false)

    @Volatile
    private var batteryReceiver: BroadcastReceiver? = null

    fun registerOnce(
        context: Context,
        configStore: EcosystemConfigStore?,
        scope: CoroutineScope,
    ) {
        if (!registered.compareAndSet(false, true)) return
        val ctx = context.applicationContext
        registerNetworkObserver(ctx, configStore, scope)
        registerScreenAndPowerObserver(ctx, configStore, scope)
        if ((ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive == true) {
            attachBatteryReceiver(ctx)
        }
        FaserfLogger.i(TAG, "Registered phone automation observers")
    }

    private fun registerNetworkObserver(
        ctx: Context,
        configStore: EcosystemConfigStore?,
        scope: CoroutineScope,
    ) {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                HomePresenceMonitor.onNetworkChanged(ctx, cm, network, configStore?.current, scope)
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                HomePresenceMonitor.onNetworkChanged(ctx, cm, network, configStore?.current, scope)
            }

            override fun onLost(network: Network) {
                HomePresenceMonitor.onNetworkChanged(ctx, cm, cm.activeNetwork, configStore?.current, scope)
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(callback) }
            .onFailure { err -> FaserfLogger.w(TAG, "NetworkCallback registration failed: ${err.message}", err) }
        val vpnRequest = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        val vpnCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                HomePresenceMonitor.onVpnStateChanged(ctx, cm, configStore?.current, scope)
            }

            override fun onLost(network: Network) {
                HomePresenceMonitor.onVpnStateChanged(ctx, cm, configStore?.current, scope)
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                HomePresenceMonitor.onVpnStateChanged(ctx, cm, configStore?.current, scope)
            }
        }
        runCatching { cm.registerNetworkCallback(vpnRequest, vpnCallback) }
            .onFailure { err -> FaserfLogger.w(TAG, "VPN NetworkCallback registration failed: ${err.message}", err) }
    }

    private fun registerScreenAndPowerObserver(
        ctx: Context,
        configStore: EcosystemConfigStore?,
        scope: CoroutineScope,
    ) {
        val rx = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_ON -> {
                        AutomationRuntimeBridge.dispatchScreenState(true)
                        attachBatteryReceiver(ctx)
                        AutomationSystemMonitors.checkWatchedHaNumericRules(ctx, configStore?.current, scope)
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        AutomationRuntimeBridge.dispatchScreenState(false)
                        detachBatteryReceiver(ctx)
                    }
                    Intent.ACTION_BATTERY_LOW,
                    Intent.ACTION_POWER_CONNECTED,
                    Intent.ACTION_POWER_DISCONNECTED,
                    -> dispatchStickyBatteryState(ctx)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_BATTERY_LOW)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        registerNotExported(ctx, rx, filter)
    }

    @Synchronized
    private fun attachBatteryReceiver(ctx: Context) {
        if (batteryReceiver != null) return
        val rx = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                dispatchBatteryIntent(intent)
            }
        }
        val registeredOk = registerNotExported(ctx, rx, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (registeredOk) batteryReceiver = rx
    }

    @Synchronized
    private fun detachBatteryReceiver(ctx: Context) {
        val rx = batteryReceiver ?: return
        batteryReceiver = null
        runCatching { ctx.unregisterReceiver(rx) }
            .onFailure { err -> FaserfLogger.w(TAG, "Battery receiver unregister warning: ${err.message}", err) }
    }

    private fun dispatchStickyBatteryState(ctx: Context) {
        val sticky = runCatching {
            registerNotExportedIntent(ctx, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return
        dispatchBatteryIntent(sticky)
    }

    private fun dispatchBatteryIntent(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        if (level >= 0) {
            AutomationRuntimeBridge.dispatchBatteryState((level * 100) / scale, charging)
        }
    }

    private fun registerNotExported(ctx: Context, rx: BroadcastReceiver, filter: IntentFilter): Boolean =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.registerReceiver(rx, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                ctx.registerReceiver(rx, filter)
            }
            true
        }.getOrElse { err ->
            FaserfLogger.w(TAG, "Receiver registration failed: ${err.message}", err)
            false
        }

    private fun registerNotExportedIntent(ctx: Context, filter: IntentFilter): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ctx.registerReceiver(null, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            ctx.registerReceiver(null, filter)
        }
}
