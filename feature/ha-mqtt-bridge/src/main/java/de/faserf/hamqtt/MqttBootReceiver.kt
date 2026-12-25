package de.faserf.hamqtt

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import de.faserf.common.EcosystemConfigStore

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
        }
    }
}
