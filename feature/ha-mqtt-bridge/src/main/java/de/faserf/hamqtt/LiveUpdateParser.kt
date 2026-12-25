// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import android.app.Notification
import android.app.PendingIntent
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import kotlin.math.roundToInt

data class LiveUpdateAction(
    val title: String,
    val pendingIntent: PendingIntent?,
)

/**
 * Normalized representation of an Android 16/17 Promoted Ongoing / `ProgressStyle`
 * Live Update notification (with backward-compatible defaults for earlier callers).
 */
data class LiveUpdateNotification(
    val key: String,
    val packageName: String,
    val title: String,
    val text: String,
    val category: String,
    val progress: Float? = null,
    val contentIntent: PendingIntent? = null,
    val postTimeMs: Long = 0L,
    val shortCriticalText: String = "",
    val appLabel: String = "",
    val isPromoted: Boolean = false,
    val isProgressStyle: Boolean = false,
    val progressIndeterminate: Boolean = false,
    val accentColor: Int? = null,
    val actions: List<LiveUpdateAction> = emptyList(),
)

/**
 * Parses, scores, and ranks ongoing Live Update notifications safely across
 * Android 11–17 while keeping `compileSdk = 35` compatible via reflection guards.
 */
object LiveUpdateParser {
    const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    const val EXTRA_SHORT_CRITICAL_TEXT = "android.shortCriticalText"
    const val EXTRA_PROGRESS = "android.progress"
    const val EXTRA_PROGRESS_MAX = "android.progressMax"
    const val EXTRA_PROGRESS_INDETERMINATE = "android.progressIndeterminate"
    const val EXTRA_PROGRESS_SEGMENTS = "android.progressSegments"
    const val EXTRA_TEMPLATE = "android.template"
    const val PROGRESS_STYLE_TEMPLATE = "android.app.Notification\$ProgressStyle"

    const val MAX_SHORT_CRITICAL_CHARS = 16
    const val MAX_ACTIONS = 2
    const val DEFAULT_LIMIT = 4

    private val PROMOTED_CATEGORIES = setOf(
        "call",
        "navigation",
        "progress",
        "status",
        "stopwatch",
        "alarm",
        "workout",
    )

    private val COMPACT_TOKEN_REGEX = Regex(
        """(?:\b\d{1,2}:\d{2}(?::\d{2})?\b|\b\d{1,3}%(?!\w)|\b\d{1,3}\s?(?:min|mins|m|sec|secs|s|hr|h|km)\b)""",
        RegexOption.IGNORE_CASE,
    )

    private val WHITESPACE_REGEX = Regex("""\s+""")

    fun parseStatusBarNotification(
        sbn: StatusBarNotification,
        appLabel: String = "",
    ): LiveUpdateNotification? {
        val pkg = sbn.packageName?.takeIf { it.isNotBlank() } ?: return null
        val n = sbn.notification ?: return null
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return null
        if ((n.flags and Notification.FLAG_ONGOING_EVENT) == 0) return null
        if (n.category == Notification.CATEGORY_TRANSPORT) return null

        val extras = n.extras
        val title = extras?.getCharSequence("android.title")?.toString().orEmpty().trim()
        if (title.isBlank()) return null

        val text = (
            extras?.getCharSequence("android.text")
                ?: extras?.getCharSequence("android.subText")
            )?.toString().orEmpty().trim()

        val isRequestPromoted = extras?.getBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, false) == true
        val isSystemPromotable = hasPromotableCharacteristics(n)
        val isPromoted = isRequestPromoted || isSystemPromotable

        val template = extras?.getString(EXTRA_TEMPLATE).orEmpty()
        val isProgressStyle = template == PROGRESS_STYLE_TEMPLATE || template.endsWith("ProgressStyle")

        val rawIndeterminate = extras?.getBoolean(EXTRA_PROGRESS_INDETERMINATE, false) == true
        val rawMax = extras?.getInt(EXTRA_PROGRESS_MAX, 0) ?: 0
        val resolvedMax = if (rawMax > 0) {
            rawMax
        } else if (isProgressStyle) {
            extractProgressStyleMax(extras)
        } else {
            0
        }
        val curProgress = extras?.getInt(EXTRA_PROGRESS, 0) ?: 0
        val progress = if (!rawIndeterminate && resolvedMax > 0) {
            (curProgress.toFloat() / resolvedMax.toFloat()).coerceIn(0f, 1f)
        } else {
            null
        }
        val progressIndeterminate = rawIndeterminate && progress == null

        val category = n.category.orEmpty()
        val isRelevant = isPromoted ||
            isProgressStyle ||
            progress != null ||
            progressIndeterminate ||
            category in PROMOTED_CATEGORIES
        if (!isRelevant) return null

        val rawCritical = extras?.getCharSequence(EXTRA_SHORT_CRITICAL_TEXT)?.toString()
        val shortCriticalText = extractShortCriticalText(rawCritical, progress, title)
        val accentColor = n.color.takeIf { it != Notification.COLOR_DEFAULT }
        val actions = n.actions.orEmpty()
            .mapNotNull { action ->
                val actionTitle = action.title?.toString().orEmpty().trim()
                if (actionTitle.isBlank()) null else LiveUpdateAction(actionTitle, action.actionIntent)
            }
            .take(MAX_ACTIONS)

        return LiveUpdateNotification(
            key = sbn.key.orEmpty(),
            packageName = pkg,
            title = title,
            text = text,
            category = category.ifBlank { "ongoing" },
            progress = progress,
            contentIntent = n.contentIntent,
            postTimeMs = sbn.postTime,
            shortCriticalText = shortCriticalText,
            appLabel = appLabel.trim(),
            isPromoted = isPromoted,
            isProgressStyle = isProgressStyle,
            progressIndeterminate = progressIndeterminate,
            accentColor = accentColor,
            actions = actions,
        )
    }

    /**
     * Pure ranking score used for ordering Live Updates before deduplicating.
     */
    fun scoreLiveUpdate(
        isPromoted: Boolean,
        isProgressStyle: Boolean,
        hasProgress: Boolean,
        progressIndeterminate: Boolean,
        hasShortCriticalText: Boolean,
        category: String,
    ): Int {
        var score = 0
        if (isPromoted) score += 100
        if (isProgressStyle) score += 60
        if (hasProgress) score += if (progressIndeterminate) 18 else 35
        if (hasShortCriticalText) score += 20
        score += when (category) {
            "call" -> 45
            "navigation" -> 40
            "alarm", "stopwatch" -> 35
            "workout" -> 25
            "progress" -> 22
            "status" -> 12
            else -> 0
        }
        return score
    }

    fun scoreLiveUpdate(item: LiveUpdateNotification): Int = scoreLiveUpdate(
        isPromoted = item.isPromoted,
        isProgressStyle = item.isProgressStyle,
        hasProgress = item.progress != null || item.progressIndeterminate,
        progressIndeterminate = item.progressIndeterminate,
        hasShortCriticalText = item.shortCriticalText.isNotBlank(),
        category = item.category,
    )

    /**
     * Extracts a compact chip label (`<= 16` chars) from `android.shortCriticalText`,
     * progress percentage, or compact timer/metric tokens in `title`.
     */
    fun extractShortCriticalText(
        rawCritical: String?,
        progress: Float?,
        title: String,
    ): String {
        val cleanedRaw = rawCritical?.replace(WHITESPACE_REGEX, " ")?.trim().orEmpty()
        if (cleanedRaw.isNotEmpty()) {
            return truncateChip(cleanedRaw)
        }
        if (progress != null) {
            val pct = (progress.coerceIn(0f, 1f) * 100f).roundToInt()
            return "$pct%"
        }
        val cleanedTitle = title.replace(WHITESPACE_REGEX, " ").trim()
        if (cleanedTitle.isEmpty()) return ""
        val tokenMatch = COMPACT_TOKEN_REGEX.find(cleanedTitle)?.value
        if (!tokenMatch.isNullOrBlank()) {
            return truncateChip(tokenMatch.trim())
        }
        return truncateChip(cleanedTitle)
    }

    fun rankAndDedupe(
        items: List<LiveUpdateNotification>,
        limit: Int = DEFAULT_LIMIT,
    ): List<LiveUpdateNotification> {
        if (limit <= 0 || items.isEmpty()) return emptyList()
        return items
            .sortedWith(
                compareByDescending<LiveUpdateNotification> { scoreLiveUpdate(it) }
                    .thenByDescending { it.postTimeMs },
            )
            .distinctBy { "${it.packageName}:${it.title}" }
            .take(limit)
    }

    internal fun hasPromotableCharacteristics(notification: Notification): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        return runCatching {
            val method = notification.javaClass.getMethod("hasPromotableCharacteristics")
            method.invoke(notification) as? Boolean ?: false
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    private fun extractProgressStyleMax(extras: Bundle?): Int {
        if (extras == null || Build.VERSION.SDK_INT < 36) return 0
        return runCatching {
            val segments = extras.get(EXTRA_PROGRESS_SEGMENTS) as? List<*> ?: return 0
            var total = 0
            for (segment in segments) {
                if (segment == null) continue
                val getLength = segment.javaClass.getMethod("getLength")
                val len = getLength.invoke(segment) as? Int ?: 0
                if (len > 0) total += len
            }
            total
        }.getOrDefault(0)
    }

    private fun truncateChip(text: String): String {
        if (text.length <= MAX_SHORT_CRITICAL_CHARS) return text
        return text.take(MAX_SHORT_CRITICAL_CHARS - 1).trimEnd() + "…"
    }
}
