// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.TelephonyManager

/**
 * Deprecated legacy receiver retained only for manifest compatibility;
 * unified telephony/SMS handling lives in `FleetTelephonySmsReceiver` / `FleetPhoneStateReceiver`.
 */
@Deprecated("Use FleetTelephonySmsReceiver and FleetPhoneStateReceiver in feature:hermes-jarvis")
class AutomationTelephonyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            TelephonyManager.ACTION_PHONE_STATE_CHANGED -> {
                val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
                if (state == TelephonyManager.EXTRA_STATE_RINGING) {
                    AutomationRuntimeBridge.dispatchTelephonyEvent(incomingCall = true)
                }
            }
            Telephony.Sms.Intents.SMS_RECEIVED_ACTION -> {
                val body = runCatching {
                    Telephony.Sms.Intents.getMessagesFromIntent(intent).joinToString(" ") { it.messageBody.orEmpty() }
                }.getOrDefault("")
                if (body.isNotBlank()) {
                    AutomationRuntimeBridge.dispatchTelephonyEvent(incomingCall = false, smsText = body)
                }
            }
        }
    }
}
