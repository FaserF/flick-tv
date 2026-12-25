// SPDX-License-Identifier: MIT
package app.flick.tv.notifications

import android.content.Context
import de.faserf.notify.android.FaserfNotificationChannelRegistry
import de.faserf.notify.android.RichNotificationDispatcher
import de.faserf.notify.android.RichNotificationRequest

/**
 * Thin launcher delegate over centralized `repo-template/notify-android`
 * [RichNotificationDispatcher] for Android 16–18 Promoted Live Updates.
 */
object NativeLiveUpdatesPublisher {
    fun publishProgress(
        context: Context,
        notificationId: Int,
        title: String,
        subtitle: String,
        shortPillText: String,
        progress: Int,
        maxProgress: Int = 100,
    ) {
        if (!app.flick.tv.phone.PhoneLauncherPrefsStore.get(context).current.publishLauncherLiveUpdates) {
            RichNotificationDispatcher.cancel(context, notificationId)
            return
        }
        RichNotificationDispatcher.publish(
            context,
            RichNotificationRequest(
                channelId = FaserfNotificationChannelRegistry.CH_LIVE_UPDATES,
                notificationId = notificationId,
                groupKey = "live_updates",
                title = title,
                body = subtitle,
                ongoing = true,
                silent = true,
                progress = progress,
                progressMax = maxProgress,
                promotedShortText = shortPillText,
                actionReceiverPackage = context.packageName,
            ),
        )
    }

    fun dismiss(context: Context, notificationId: Int) {
        RichNotificationDispatcher.cancel(context, notificationId)
    }
}
