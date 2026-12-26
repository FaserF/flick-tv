// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis.fleet

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.TelephonyManager
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.AutomationRuntimeBridge
import de.faserf.hamqtt.CallSynergyDetector
import de.faserf.hamqtt.phonelink.PhoneLinkEventBus
import org.json.JSONObject

/**
 * SMS broadcast receiver protected by `android.permission.BROADCAST_SMS`.
 * Forwards live incoming SMS events to automations and the dual-path Phone Link bus.
 */
class FleetTelephonySmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        FaserfLogger.i("FleetTelephony", "Observed incoming SMS event")
        val msgs = runCatching { Telephony.Sms.Intents.getMessagesFromIntent(intent) }.getOrNull()
        if (msgs.isNullOrEmpty()) return
        val sender = msgs.first().displayOriginatingAddress.orEmpty()
        val body = msgs.joinToString("") { it.messageBody.orEmpty() }
        PhoneLinkEventBus.emit(
            eventType = "sms_received",
            data = JSONObject()
                .put("address", sender)
                .put("sender", sender)
                .put("body", body)
                .put("date", System.currentTimeMillis()),
        )
        if (body.isNotBlank()) {
            AutomationRuntimeBridge.dispatchTelephonyEvent(incomingCall = false, smsText = body.take(120))
        }
    }
}

/**
 * Call-state broadcast receiver verifying actual [TelephonyManager] call state before dispatching.
 */
class FleetPhoneStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val reportedState = intent.getStringExtra(TelephonyManager.EXTRA_STATE).orEmpty()
        val actualCallState = runCatching {
            @Suppress("DEPRECATION")
            tm?.callState
        }.getOrNull()
        val stateMatches = when (actualCallState) {
            TelephonyManager.CALL_STATE_RINGING -> reportedState.equals(TelephonyManager.EXTRA_STATE_RINGING, ignoreCase = true)
            TelephonyManager.CALL_STATE_OFFHOOK -> reportedState.equals(TelephonyManager.EXTRA_STATE_OFFHOOK, ignoreCase = true)
            TelephonyManager.CALL_STATE_IDLE -> reportedState.equals(TelephonyManager.EXTRA_STATE_IDLE, ignoreCase = true)
            null -> false
            else -> false
        }
        if (!stateMatches) {
            FaserfLogger.w("FleetTelephony", "Ignoring spoofed/mismatched PHONE_STATE intent")
            return
        }
        @Suppress("DEPRECATION")
        val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER).orEmpty()
        FaserfLogger.i("FleetTelephony", "Observed verified phone state=$reportedState")
        CallSynergyDetector.onTelephonyState(reportedState, incomingNumber)
        PhoneLinkEventBus.emit(
            eventType = "call_state",
            data = JSONObject()
                .put("state", reportedState)
                .put("number", incomingNumber)
                .put("timestamp", System.currentTimeMillis()),
        )
        if (reportedState.equals(TelephonyManager.EXTRA_STATE_RINGING, ignoreCase = true)) {
            AutomationRuntimeBridge.dispatchTelephonyEvent(incomingCall = true)
        }
    }
}
