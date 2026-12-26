// SPDX-License-Identifier: MIT
package app.flick.tv.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import de.faserf.hamqtt.AutomationConfirmationBroker
import de.faserf.hamqtt.AutomationRuntimeBridge
import de.faserf.notify.android.RichNotificationDispatcher
import de.faserf.notify.android.RichNotificationRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Handles action button taps, automation confirmation prompts, and `RemoteInput` inline replies
 * from Home Assistant & Automation notifications, routing them into [AutomationRuntimeBridge].
 */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == AutomationConfirmationBroker.ACTION_CONFIRM_RECEIVER) {
            val token = intent.getStringExtra(AutomationConfirmationBroker.EXTRA_TOKEN).orEmpty()
            val approved = intent.getBooleanExtra(AutomationConfirmationBroker.EXTRA_APPROVED, false)
            if (token.isNotBlank()) {
                AutomationConfirmationBroker.resolveConfirmation(context, token, approved, receiverScope)
            }
            return
        }
        val actionId = intent.getStringExtra(RichNotificationRequest.EXTRA_ACTION_ID).orEmpty()
        val payload = intent.getStringExtra(RichNotificationRequest.EXTRA_ACTION_PAYLOAD).orEmpty()
        val notifId = intent.getIntExtra(RichNotificationRequest.EXTRA_NOTIFICATION_ID, -1)
        val tag = intent.getStringExtra(RichNotificationRequest.EXTRA_NOTIFICATION_TAG)
        val replyText = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(RichNotificationRequest.EXTRA_REPLY_KEY)
            ?.toString()
            .orEmpty()

        val eventKey = if (replyText.isNotBlank()) "reply:$actionId:$replyText" else "action:$actionId:$payload"
        val handledWellbeing = actionId.startsWith("wb:") &&
            ((context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.eyeCare?.handleWellbeingAction(actionId) == true)
        if (handledWellbeing && notifId >= 0) {
            RichNotificationDispatcher.cancel(context, notifId, tag)
            return
        }
        if (actionId == "auto:open_routines") {
            val open = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("faserf-app://routines")).apply {
                setPackage(context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            runCatching { context.startActivity(open) }
            if (notifId >= 0) RichNotificationDispatcher.cancel(context, notifId, tag)
            return
        }
        if (actionId.startsWith("auto:disable:")) {
            val ruleId = actionId.removePrefix("auto:disable:").trim()
            if (ruleId.isNotBlank() && AutomationRuntimeBridge.setRuleEnabled(ruleId, false)) {
                val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
                val msg = if (isDe) "Routine deaktiviert" else "Routine disabled"
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    android.widget.Toast.makeText(context.applicationContext, msg, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            if (notifId >= 0) RichNotificationDispatcher.cancel(context, notifId, tag)
            return
        }
        if (actionId.isNotBlank()) {
            AutomationRuntimeBridge.dispatchNotificationActionButton(actionId)
            AutomationRuntimeBridge.dispatchCustomBroadcast("faserf.notify.$actionId")
        }
        if (replyText.isNotBlank()) {
            AutomationRuntimeBridge.dispatchNotification(context.packageName, eventKey)
        }
        if (notifId >= 0 && (actionId.equals("dismiss", ignoreCase = true) || actionId.equals("dismiss_ok", ignoreCase = true))) {
            RichNotificationDispatcher.cancel(context, notifId, tag)
        }
    }

    companion object {
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
