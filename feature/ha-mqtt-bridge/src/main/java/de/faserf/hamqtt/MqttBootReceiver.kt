package de.faserf.hamqtt

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import de.faserf.common.EcosystemConfigStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MqttBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val isTv = context.packageManager.hasSystemFeature("android.software.leanback")
            val alwaysOn = EcosystemConfigStore.readFastBootstrap(context).alwaysOnFleetBridge
            if (isTv || alwaysOn) {
                runCatching { HaMqttBridgeService.start(context) }
            }
            if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
                runCatching {
                    AutomationRuntimeBridge.ensureInitialized(context)
                    AutomationRuntimeBridge.dispatchBootCompleted()
                }
            }
            if (isTv && DefaultHomePersistence.isConfigured(context) && !DefaultHomePersistence.isHomeRoleOrDefaultHeld(context)) {
                val pending = goAsync()
                val appCtx = context.applicationContext
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        DefaultHomePersistence.attemptPrivilegedRestore(
                            context = appCtx,
                        )
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}
