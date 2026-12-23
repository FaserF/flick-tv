package de.faserf.hermesjarvis.fleet

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import de.faserf.common.FaserfLogger

/**
 * `fullFleet`-only SMS/Call alert receiver (excluded completely from the Play-Protect-clean `standard` APK).
 */
class FleetTelephonySmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == "android.provider.Telephony.SMS_RECEIVED" || action == "android.intent.action.PHONE_STATE") {
            FaserfLogger.i("FleetTelephony", "Observed opt-in event action=$action")
        }
    }
}
