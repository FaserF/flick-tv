// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hermesjarvis

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.LiveUpdateParser

/**
 * Publishes native Android 16/17 Promoted Ongoing (`ProgressStyle`) Live Update
 * notifications for Hermes tasks, Home Assistant timers, and launcher OTA progress,
 * falling back cleanly to `NotificationCompat` progress notifications on API 26–35.
 */
object LauncherLiveUpdatePublisher {
    private const val TAG = "LiveUpdatePublisher"

    const val CHANNEL_ID = "launcher_live_updates"
    private const val CHANNEL_NAME = "Live Updates"
    private const val CHANNEL_DESCRIPTION = "Ongoing progress updates for Hermes tasks, timers, and launcher updates."

    private const val PROGRESS_STYLE_CLASS = "android.app.Notification\$ProgressStyle"
    private const val PROGRESS_SEGMENT_CLASS = "android.app.Notification\$ProgressStyle\$Segment"

    private const val ACCENT_HERMES = 0xFF22D3EE.toInt()
    private const val ACCENT_TIMER = 0xFFF59E0B.toInt()
    private const val ACCENT_OTA = 0xFF10B981.toInt()

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW).apply {
            description = CHANNEL_DESCRIPTION
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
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
    ) {
        ensureChannel(context)
        val cleanTitle = title.trim().ifBlank { "Live Update" }
        val cleanDetail = detail.trim()
        val chip = shortChip.trim().take(LiveUpdateParser.MAX_SHORT_CRITICAL_CHARS)
        val clampedProgress = progressPct?.coerceIn(0, 100)
        val effectiveIndeterminate = isIndeterminate || (ongoing && clampedProgress == null)
        val smallIcon = if (ongoing) {
            android.R.drawable.stat_notify_sync
        } else {
            android.R.drawable.stat_sys_download_done
        }

        val extras = Bundle().apply {
            putBoolean(LiveUpdateParser.EXTRA_REQUEST_PROMOTED_ONGOING, ongoing)
            if (chip.isNotBlank()) {
                putCharSequence(LiveUpdateParser.EXTRA_SHORT_CRITICAL_TEXT, chip)
            }
        }

        val notification = if (Build.VERSION.SDK_INT >= 36) {
            buildApi36PromotedNotification(
                context = context,
                title = cleanTitle,
                detail = cleanDetail,
                chip = chip,
                progressPct = clampedProgress,
                isIndeterminate = effectiveIndeterminate,
                ongoing = ongoing,
                tapIntent = tapIntent,
                category = category,
                accentColor = accentColor,
                smallIcon = smallIcon,
                extras = extras,
            )
        } else {
            null
        } ?: buildCompatNotification(
            context = context,
            title = cleanTitle,
            detail = cleanDetail,
            progressPct = clampedProgress,
            isIndeterminate = effectiveIndeterminate,
            ongoing = ongoing,
            tapIntent = tapIntent,
            category = category,
            accentColor = accentColor,
            smallIcon = smallIcon,
            extras = extras,
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (err: SecurityException) {
            FaserfLogger.d(TAG, "Notification permission denied for id=$id: ${err.message}")
        } catch (err: RuntimeException) {
            FaserfLogger.d(TAG, "Failed to post live update id=$id: ${err.message}")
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
        )
    }

    fun dismiss(context: Context, id: Int) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(id)
        }.onFailure { err ->
            FaserfLogger.d(TAG, "Failed to dismiss live update id=$id: ${err.message}")
        }
    }

    private fun buildApi36PromotedNotification(
        context: Context,
        title: String,
        detail: String,
        chip: String,
        progressPct: Int?,
        isIndeterminate: Boolean,
        ongoing: Boolean,
        tapIntent: PendingIntent?,
        category: String,
        accentColor: Int,
        smallIcon: Int,
        extras: Bundle,
    ): Notification? = runCatching {
        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(smallIcon)
            .setContentTitle(title)
            .setContentText(detail)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setOnlyAlertOnce(true)
            .setCategory(category)
            .setColor(accentColor)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addExtras(extras)
        if (tapIntent != null) builder.setContentIntent(tapIntent)

        runCatching {
            builder.javaClass.getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType)
                .invoke(builder, ongoing)
        }

        if (chip.isNotBlank()) {
            runCatching {
                val method = builder.javaClass.getMethod("setShortCriticalText", CharSequence::class.java)
                method.invoke(builder, chip)
            }
        }

        val progressStyle = buildProgressStyleReflection(progressPct, isIndeterminate, accentColor)
        if (progressStyle != null) {
            val styleClass = Class.forName("android.app.Notification\$Style")
            val setStyle = builder.javaClass.getMethod("setStyle", styleClass)
            setStyle.invoke(builder, progressStyle)
        } else if (isIndeterminate || progressPct != null) {
            builder.setProgress(100, progressPct ?: 0, isIndeterminate)
        }

        builder.build()
    }.onFailure { err ->
        FaserfLogger.d(TAG, "API 36 ProgressStyle unavailable, using compat fallback: ${err.message}")
    }.getOrNull()

    private fun buildProgressStyleReflection(
        progressPct: Int?,
        isIndeterminate: Boolean,
        accentColor: Int,
    ): Any? = runCatching {
        val styleClass = Class.forName(PROGRESS_STYLE_CLASS)
        val style = styleClass.getDeclaredConstructor().newInstance()
        if (isIndeterminate) {
            styleClass.getMethod("setProgressIndeterminate", Boolean::class.javaPrimitiveType)
                .invoke(style, true)
        } else if (progressPct != null) {
            runCatching {
                val segmentClass = Class.forName(PROGRESS_SEGMENT_CLASS)
                val segment = segmentClass.getDeclaredConstructor(Int::class.javaPrimitiveType)
                    .newInstance(100)
                segmentClass.getMethod("setColor", Int::class.javaPrimitiveType)
                    .invoke(segment, accentColor)
                styleClass.getMethod("setProgressSegments", List::class.java)
                    .invoke(style, listOf(segment))
            }
            styleClass.getMethod("setStyledByProgress", Boolean::class.javaPrimitiveType)
                .invoke(style, true)
            styleClass.getMethod("setProgress", Int::class.javaPrimitiveType)
                .invoke(style, progressPct)
        } else {
            return null
        }
        style
    }.getOrNull()

    private fun buildCompatNotification(
        context: Context,
        title: String,
        detail: String,
        progressPct: Int?,
        isIndeterminate: Boolean,
        ongoing: Boolean,
        tapIntent: PendingIntent?,
        category: String,
        accentColor: Int,
        smallIcon: Int,
        extras: Bundle,
    ): Notification {
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(smallIcon)
            .setContentTitle(title)
            .setContentText(detail)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(category)
            .setColor(accentColor.takeIf { it != 0 } ?: Color.CYAN)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addExtras(extras)
        if (tapIntent != null) builder.setContentIntent(tapIntent)
        if (isIndeterminate || progressPct != null) {
            builder.setProgress(100, progressPct ?: 0, isIndeterminate)
        }
        return builder.build()
    }
}
