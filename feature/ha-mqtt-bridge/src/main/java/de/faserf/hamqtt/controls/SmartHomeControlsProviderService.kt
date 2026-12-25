// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.controls

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.controls.Control
import android.service.controls.ControlsProviderService
import android.service.controls.DeviceTypes
import android.service.controls.actions.ControlAction
import android.service.controls.templates.ControlButton
import android.service.controls.templates.StatelessTemplate
import android.service.controls.templates.ToggleTemplate
import androidx.annotation.RequiresApi
import de.faserf.hamqtt.AutomationRuntimeBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.Flow
import java.util.function.Consumer

/**
 * Native Android Device Controls (`ControlsProviderService`) exposing manual SmartHome Launcher
 * routines and quick toggles directly in the Lockscreen, Power Menu, and Quick Settings panel.
 */
@RequiresApi(Build.VERSION_CODES.R)
class SmartHomeControlsProviderService : ControlsProviderService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun createPublisherForAllAvailable(): Flow.Publisher<Control> = Flow.Publisher { subscriber ->
        val launchPi = pendingLaunchIntent()
        val rules = AutomationRuntimeBridge.engine?.rules?.value.orEmpty().take(12)
        for (rule in rules) {
            val control = Control.StatelessBuilder("routine:${rule.id}", launchPi)
                .setTitle(rule.name)
                .setSubtitle(rule.domain.name)
                .setDeviceType(DeviceTypes.TYPE_ROUTINE)
                .build()
            subscriber.onNext(control)
        }
        val torchControl = Control.StatelessBuilder("quick:torch_toggle", launchPi)
            .setTitle("Taschenlampe")
            .setSubtitle("SmartHome Launcher")
            .setDeviceType(DeviceTypes.TYPE_LIGHT)
            .build()
        subscriber.onNext(torchControl)
        subscriber.onComplete()
    }

    override fun createPublisherFor(controlIds: MutableList<String>): Flow.Publisher<Control> = Flow.Publisher { subscriber ->
        val launchPi = pendingLaunchIntent()
        val rules = AutomationRuntimeBridge.engine?.rules?.value.orEmpty().associateBy { "routine:${it.id}" }
        for (id in controlIds) {
            val rule = rules[id]
            if (rule != null) {
                val ctrl = Control.StatefulBuilder(id, launchPi)
                    .setTitle(rule.name)
                    .setSubtitle(if (rule.enabled) "Aktiv" else "Pausiert")
                    .setDeviceType(DeviceTypes.TYPE_ROUTINE)
                    .setStatus(Control.STATUS_OK)
                    .setControlTemplate(StatelessTemplate(id))
                    .build()
                subscriber.onNext(ctrl)
            } else {
                val ctrl = Control.StatefulBuilder(id, launchPi)
                    .setTitle("Taschenlampe")
                    .setSubtitle("SmartHome Launcher")
                    .setDeviceType(DeviceTypes.TYPE_LIGHT)
                    .setStatus(Control.STATUS_OK)
                    .setControlTemplate(ToggleTemplate(id, ControlButton(false, "Toggle")))
                    .build()
                subscriber.onNext(ctrl)
            }
        }
        subscriber.onComplete()
    }

    override fun performControlAction(controlId: String, action: ControlAction, consumer: Consumer<Int>) {
        if (controlId.startsWith("routine:")) {
            val ruleId = controlId.removePrefix("routine:")
            scope.launch {
                val ok = AutomationRuntimeBridge.engine?.testRun(ruleId)?.allSucceeded == true
                consumer.accept(if (ok) ControlAction.RESPONSE_OK else ControlAction.RESPONSE_FAIL)
            }
        } else {
            AutomationRuntimeBridge.dispatchQuickTileTapped(1)
            consumer.accept(ControlAction.RESPONSE_OK)
        }
    }

    private fun pendingLaunchIntent(): PendingIntent {
        val intent = packageManager.getLaunchIntentForPackage(packageName) ?: Intent()
        return PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
