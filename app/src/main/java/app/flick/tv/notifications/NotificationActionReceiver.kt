// SPDX-License-Identifier: MIT
package app.flick.tv.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import de.faserf.hamqtt.AutomationRuntimeBridge
import de.faserf.notify.android.RichNotificationDispatcher
import de.faserf.notify.android.RichNotificationRequest

/**
 * Handles action button taps and `RemoteInput` inline replies from Home Assistant & Automation
 * notifications, routing them straight into [AutomationRuntimeBridge].
 */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val actionId = intent.getStringExtra(RichNotificationRequest.EXTRA_ACTION_ID).orEmpty()
        val payload = intent.getStringExtra(RichNotificationRequest.EXTRA_ACTION_PAYLOAD).orEmpty()
        val notifId = intent.getIntExtra(RichNotificationRequest.EXTRA_NOTIFICATION_ID, -1)
        val tag = intent.getStringExtra(RichNotificationRequest.EXTRA_NOTIFICATION_TAG)
        val replyText = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(RichNotificationRequest.EXTRA_REPLY_KEY)
            ?.toString()
            .orEmpty()

        val eventKey = if (replyText.isNotBlank()) "reply:$actionId:$replyText" else "action:$actionId:$payload"
        AutomationRuntimeBridge.dispatchCustomBroadcast("faserf.notify.$actionId")
        if (replyText.isNotBlank()) {
            AutomationRuntimeBridge.dispatchNotification(context.packageName, eventKey)
        }
        if (notifId >= 0 && actionId.equals("dismiss", ignoreCase = true)) {
            RichNotificationDispatcher.cancel(context, notifId, tag)
        }
    }
}
