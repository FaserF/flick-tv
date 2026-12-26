// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hermesjarvis

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import de.faserf.hamqtt.LiveUpdateParser
import de.faserf.notify.android.FaserfNotificationChannelRegistry
import de.faserf.notify.android.ProgressPointSpec
import de.faserf.notify.android.ProgressSegmentSpec
import de.faserf.notify.android.RichNotificationDispatcher
import de.faserf.notify.android.RichNotificationRequest

/**
 * Consolidated Android 16 / 17 QPR3 / 18 Promoted Ongoing (`ProgressStyle`) Live Update
 * publisher delegating directly to centralized `de.faserf:notify-android`
 * [RichNotificationDispatcher] (segments, milestone points, status-bar pill, clean demotion).
 */
object LauncherLiveUpdatePublisher {
    const val CHANNEL_ID = FaserfNotificationChannelRegistry.CH_LIVE_UPDATES

    private const val ACCENT_HERMES = 0xFF22D3EE.toInt()
    private const val ACCENT_TIMER = 0xFFF59E0B.toInt()
    private const val ACCENT_OTA = 0xFF10B981.toInt()

    fun ensureChannel(context: Context) {
        FaserfNotificationChannelRegistry.ensureCustomChannel(context, CHANNEL_ID, "Live Updates")
    }

    fun publishTaskProgress(
        context: Context,
        id: Int,
        title: String,
        detail: String,
        shortChip: String,
        progressPct: Int?,
        isIndeterminate: Boolean,
        ongoing: Boolean = true,
        tapIntent: PendingIntent? = null,
        category: String = Notification.CATEGORY_PROGRESS,
        accentColor: Int = ACCENT_HERMES,
        segments: List<ProgressSegmentSpec> = emptyList(),
        points: List<ProgressPointSpec> = emptyList(),
    ) {
        val cleanTitle = title.trim().ifBlank { "Live Update" }
        val cleanDetail = detail.trim()
        val chip = shortChip.trim().take(LiveUpdateParser.MAX_SHORT_CRITICAL_CHARS)
        val clamped = if (isIndeterminate) null else progressPct?.coerceIn(0, 100)
        val resolvedSegments = segments.ifEmpty {
            if (clamped != null) listOf(ProgressSegmentSpec(100, accentColor)) else emptyList()
        }
        val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
        val summaryTitle = when (category) {
            Notification.CATEGORY_STOPWATCH -> if (isDe) "Timer" else "Timers"
            else -> if (isDe) "Live-Updates" else "Live Updates"
        }
        val req = RichNotificationRequest(
            channelId = CHANNEL_ID,
            notificationId = id,
            groupKey = "live_updates:$category",
            groupSummaryTitle = summaryTitle,
            subText = summaryTitle,
            title = cleanTitle,
            body = cleanDetail.ifBlank { if (ongoing) summaryTitle else if (isDe) "Abgeschlossen" else "Completed" },
            ongoing = ongoing,
            silent = true,
            timeoutMs = if (ongoing) 0L else 30_000L,
            progress = clamped,
            progressMax = 100,
            promotedShortText = if (ongoing) chip else "",
            contentIntent = tapIntent,
            actionReceiverPackage = context.packageName,
            progressSegments = resolvedSegments,
            progressPoints = points,
        )
        if (ongoing) {
            RichNotificationDispatcher.publish(context, req)
        } else {
            RichNotificationDispatcher.endLiveUpdate(
                context = context,
                notificationId = id,
                finalRequest = req,
                cancelAfter = false,
                forceFinalIfMissing = true,
            )
        }
    }

    fun publishHermesTask(
        context: Context,
        id: Int,
        taskTitle: String,
        detail: String,
        progressPct: Int? = null,
        isIndeterminate: Boolean = progressPct == null,
        ongoing: Boolean = true,
        tapIntent: PendingIntent? = null,
    ) {
        val chip = when {
            !ongoing -> "Done"
            progressPct != null -> "${progressPct.coerceIn(0, 100)}%"
            else -> "Task"
        }
        publishTaskProgress(
            context = context,
            id = id,
            title = taskTitle,
            detail = detail,
            shortChip = chip,
            progressPct = progressPct,
            isIndeterminate = isIndeterminate,
            ongoing = ongoing,
            tapIntent = tapIntent,
            category = Notification.CATEGORY_PROGRESS,
            accentColor = ACCENT_HERMES,
        )
    }

    fun publishHaTimer(
        context: Context,
        id: Int,
        timerName: String,
        remainingLabel: String,
        progressPct: Int? = null,
        ongoing: Boolean = true,
        tapIntent: PendingIntent? = null,
    ) {
        val chip = remainingLabel.trim().take(LiveUpdateParser.MAX_SHORT_CRITICAL_CHARS)
            .ifBlank { if (ongoing) "Timer" else "Done" }
        publishTaskProgress(
            context = context,
            id = id,
            title = timerName,
            detail = remainingLabel,
            shortChip = chip,
            progressPct = progressPct,
            isIndeterminate = progressPct == null && ongoing,
            ongoing = ongoing,
            tapIntent = tapIntent,
            category = Notification.CATEGORY_STOPWATCH,
            accentColor = ACCENT_TIMER,
        )
    }

    fun publishOtaProgress(
        context: Context,
        id: Int,
        versionLabel: String,
        stageDetail: String,
        progressPct: Int?,
        isIndeterminate: Boolean = progressPct == null,
        ongoing: Boolean = true,
        tapIntent: PendingIntent? = null,
    ) {
        val chip = when {
            !ongoing -> "Ready"
            progressPct != null -> "OTA ${progressPct.coerceIn(0, 100)}%"
            else -> "OTA"
        }
        val otaSegments = listOf(
            ProgressSegmentSpec(50, ACCENT_OTA),
            ProgressSegmentSpec(35, ACCENT_HERMES),
            ProgressSegmentSpec(15, ACCENT_TIMER),
        )
        publishTaskProgress(
            context = context,
            id = id,
            title = "Launcher Update $versionLabel".trim(),
            detail = stageDetail,
            shortChip = chip,
            progressPct = progressPct,
            isIndeterminate = isIndeterminate,
            ongoing = ongoing,
            tapIntent = tapIntent,
            category = Notification.CATEGORY_PROGRESS,
            accentColor = ACCENT_OTA,
            segments = otaSegments,
        )
    }

    fun dismiss(context: Context, id: Int) {
        RichNotificationDispatcher.endLiveUpdate(context, id, cancelAfter = true)
    }
}
