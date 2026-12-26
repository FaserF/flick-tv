// SPDX-License-Identifier: MIT
package app.flick.tv.notifications

import android.content.Context
import de.faserf.notify.android.FaserfNotificationChannelRegistry
import de.faserf.notify.android.ProgressPointSpec
import de.faserf.notify.android.ProgressSegmentSpec
import de.faserf.notify.android.RichNotificationDispatcher
import de.faserf.notify.android.RichNotificationRequest

/**
 * Thin launcher delegate over centralized `repo-template/notify-android`
 * [RichNotificationDispatcher] for Android 16–18 Promoted `ProgressStyle` Live Updates.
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
        segments: List<ProgressSegmentSpec> = emptyList(),
        points: List<ProgressPointSpec> = emptyList(),
    ) {
        if (!app.flick.tv.phone.PhoneLauncherPrefsStore.get(context).current.publishLauncherLiveUpdates) {
            RichNotificationDispatcher.endLiveUpdate(context, notificationId, cancelAfter = true)
            return
        }
        RichNotificationDispatcher.publish(
            context,
            RichNotificationRequest(
                channelId = FaserfNotificationChannelRegistry.CH_LIVE_UPDATES,
                notificationId = notificationId,
                groupKey = "live_updates",
                groupSummaryTitle = if (java.util.Locale.getDefault().language.equals("de", ignoreCase = true)) "Live-Updates" else "Live Updates",
                smallIconRes = app.flick.tv.R.drawable.flick_notification,
                title = title,
                body = subtitle,
                ongoing = true,
                silent = true,
                progress = progress,
                progressMax = maxProgress,
                promotedShortText = shortPillText,
                actionReceiverPackage = context.packageName,
                progressSegments = segments,
                progressPoints = points,
            ),
        )
    }

    fun dismiss(context: Context, notificationId: Int) {
        RichNotificationDispatcher.endLiveUpdate(context, notificationId, cancelAfter = true)
    }
}
