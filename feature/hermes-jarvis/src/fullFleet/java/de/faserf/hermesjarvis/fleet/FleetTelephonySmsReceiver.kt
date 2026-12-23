// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis.fleet

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.AutomationRuntimeBridge
import de.faserf.hamqtt.CallSynergyDetector

/**
 * `fullFleet`-only SMS/Call alert receiver (excluded completely from the Play-Protect-clean `standard` APK).
 */
class FleetTelephonySmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        when (action) {
            "android.intent.action.PHONE_STATE" -> {
                val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE).orEmpty()
                @Suppress("DEPRECATION")
                val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER).orEmpty()
                FaserfLogger.i("FleetTelephony", "Observed opt-in phone state=$state")
                CallSynergyDetector.onTelephonyState(state, incomingNumber)
                if (state.equals("RINGING", ignoreCase = true)) {
                    AutomationRuntimeBridge.dispatchTelephonyEvent(incomingCall = true)
                }
            }
            "android.provider.Telephony.SMS_RECEIVED" -> {
                FaserfLogger.i("FleetTelephony", "Observed opt-in SMS event")
                AutomationRuntimeBridge.dispatchTelephonyEvent(incomingCall = false, smsText = "sms_received")
            }
        }
    }
}
