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
 * Unified all-flavor SMS/Call broadcast receiver forwarding live telephony events
 * to automations, call synergy, and the dual-path Phone Link bus.
 */
class FleetTelephonySmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        when (action) {
            "android.intent.action.PHONE_STATE" -> {
                val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE).orEmpty()
                @Suppress("DEPRECATION")
                val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER).orEmpty()
                FaserfLogger.i("FleetTelephony", "Observed phone state=$state")
                CallSynergyDetector.onTelephonyState(state, incomingNumber)
                PhoneLinkEventBus.emit(
                    eventType = "call_state",
                    data = JSONObject()
                        .put("state", state)
                        .put("number", incomingNumber)
                        .put("timestamp", System.currentTimeMillis()),
                )
                if (state.equals("RINGING", ignoreCase = true)) {
                    AutomationRuntimeBridge.dispatchTelephonyEvent(incomingCall = true)
                }
            }
            "android.provider.Telephony.SMS_RECEIVED" -> {
                FaserfLogger.i("FleetTelephony", "Observed incoming SMS event")
                val msgs = runCatching { Telephony.Sms.Intents.getMessagesFromIntent(intent) }.getOrNull()
                if (!msgs.isNullOrEmpty()) {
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
                    AutomationRuntimeBridge.dispatchTelephonyEvent(incomingCall = false, smsText = body.take(120))
                } else {
                    AutomationRuntimeBridge.dispatchTelephonyEvent(incomingCall = false, smsText = "sms_received")
                }
            }
        }
    }
}
