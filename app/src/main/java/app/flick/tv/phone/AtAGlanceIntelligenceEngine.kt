// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.app.PendingIntent

enum class AtAGlanceCardKind {
    URGENT_WARNING,
    HA_ALERT,
    LIVE_UPDATE,
    CALENDAR_URGENT,
    CALENDAR,
    SMART_HOME,
    HERMES_AGY,
    DATE_WEATHER,
}

enum class AtAGlanceActionKind {
    OPEN_AT_A_GLANCE,
    OPEN_CALENDAR,
    OPEN_SMART_HOME,
    OPEN_HERMES,
    OPEN_PENDING_INTENT,
}

data class AtAGlanceCard(
    val id: String,
    val kind: AtAGlanceCardKind,
    val headline: String,
    val subtitle: String = "",
    val priority: Int,
    val iconKey: String = "date",
    val progress: Float? = null,
    val progressIndeterminate: Boolean = false,
    val chipLabel: String = "",
    val actionLabel: String = "",
    val secondaryPendingIntent: PendingIntent? = null,
    val actionKind: AtAGlanceActionKind = AtAGlanceActionKind.OPEN_AT_A_GLANCE,
    val pendingIntent: PendingIntent? = null,
    val isUrgent: Boolean = false,
)

data class AtAGlanceInput(
    val dateLabel: String,
    val timeLabel: String = "",
    val weatherTempLabel: String = "",
    val weatherConditionLabel: String = "",
    val weatherWarning: String = "",
    val haConfigured: Boolean = false,
    val haAlertTitle: String = "",
    val agyPendingApprovals: Int = 0,
    val lightsOnCount: Int = 0,
    val climateTempLabel: String = "",
    val powerWatts: Int? = null,
    val hermesActiveTasks: Int = 0,
    val aiStatusLabel: String = "",
    val calendarTitle: String = "",
    val calendarDetail: String = "",
    val calendarIsUrgent: Boolean = false,
    val liveUpdates: List<AtAGlanceLiveInput> = emptyList(),
)

data class AtAGlanceLiveInput(
    val key: String,
    val title: String,
    val text: String = "",
    val progress: Float? = null,
    val pendingIntent: PendingIntent? = null,
    val shortCriticalText: String = "",
    val appLabel: String = "",
    val isPromoted: Boolean = false,
    val progressIndeterminate: Boolean = false,
    val primaryActionTitle: String = "",
    val primaryActionIntent: PendingIntent? = null,
)

/**
 * Pure intelligent priority ranker for Google Pixel 18-style Swipeable SmartSpace.
 * Keeps the resting home screen minimal while elevating urgent alerts, live updates,
 * and upcoming calendar events automatically.
 */
object AtAGlanceIntelligenceEngine {
    const val PRIORITY_URGENT = 100
    const val PRIORITY_LIVE = 85
    const val PRIORITY_CONTEXT = 60
    const val PRIORITY_ANCHOR = 10
    const val MAX_CARDS = 4

    fun buildCards(input: AtAGlanceInput): List<AtAGlanceCard> {
        val candidates = mutableListOf<AtAGlanceCard>()
        val seenHeadlines = mutableSetOf<String>()

        fun addUnique(card: AtAGlanceCard) {
            val norm = card.headline.trim().lowercase()
            if (norm.isBlank() || !seenHeadlines.add(norm)) return
            candidates.add(card)
        }

        if (input.weatherWarning.isNotBlank()) {
            addUnique(
                AtAGlanceCard(
                    id = "weather_warning",
                    kind = AtAGlanceCardKind.URGENT_WARNING,
                    headline = input.weatherWarning.trim(),
                    subtitle = listOf(input.weatherTempLabel, input.dateLabel).filter { it.isNotBlank() }.joinToString(" · "),
                    priority = PRIORITY_URGENT + 2,
                    iconKey = "warning",
                    actionKind = AtAGlanceActionKind.OPEN_AT_A_GLANCE,
                    isUrgent = true,
                ),
            )
        }
        if (input.haAlertTitle.isNotBlank()) {
            addUnique(
                AtAGlanceCard(
                    id = "ha_alert",
                    kind = AtAGlanceCardKind.HA_ALERT,
                    headline = input.haAlertTitle.trim(),
                    subtitle = "Home Assistant",
                    priority = PRIORITY_URGENT + 1,
                    iconKey = "alert",
                    actionKind = AtAGlanceActionKind.OPEN_SMART_HOME,
                    isUrgent = true,
                ),
            )
        }
        if (input.agyPendingApprovals > 0) {
            val n = input.agyPendingApprovals
            addUnique(
                AtAGlanceCard(
                    id = "agy_approvals",
                    kind = AtAGlanceCardKind.HERMES_AGY,
                    headline = if (n == 1) "1 approval waiting" else "$n approvals waiting",
                    subtitle = "Antigravity Fleet",
                    priority = PRIORITY_URGENT,
                    iconKey = "hermes",
                    actionKind = AtAGlanceActionKind.OPEN_HERMES,
                    isUrgent = true,
                ),
            )
        }

        if (input.calendarTitle.isNotBlank() && input.calendarIsUrgent) {
            addUnique(
                AtAGlanceCard(
                    id = "cal_urgent",
                    kind = AtAGlanceCardKind.CALENDAR_URGENT,
                    headline = input.calendarTitle.trim(),
                    subtitle = input.calendarDetail.ifBlank { input.weatherTempLabel },
                    priority = PRIORITY_LIVE + 2,
                    iconKey = "calendar",
                    actionKind = AtAGlanceActionKind.OPEN_CALENDAR,
                    isUrgent = true,
                ),
            )
        }

        input.liveUpdates.take(2).forEach { live ->
            if (live.title.isNotBlank()) {
                val subtitle = listOf(live.appLabel, live.text).filter { it.isNotBlank() }.joinToString(" · ")
                addUnique(
                    AtAGlanceCard(
                        id = "live_${live.key}",
                        kind = AtAGlanceCardKind.LIVE_UPDATE,
                        headline = live.title.trim(),
                        subtitle = subtitle,
                        priority = if (live.isPromoted) PRIORITY_LIVE + 4 else PRIORITY_LIVE,
                        iconKey = "live",
                        progress = live.progress,
                        progressIndeterminate = live.progressIndeterminate,
                        chipLabel = live.shortCriticalText.trim(),
                        actionLabel = live.primaryActionTitle.trim(),
                        secondaryPendingIntent = live.primaryActionIntent,
                        actionKind = AtAGlanceActionKind.OPEN_PENDING_INTENT,
                        pendingIntent = live.pendingIntent,
                    ),
                )
            }
        }

        if (input.calendarTitle.isNotBlank() && !input.calendarIsUrgent) {
            addUnique(
                AtAGlanceCard(
                    id = "cal_next",
                    kind = AtAGlanceCardKind.CALENDAR,
                    headline = input.calendarTitle.trim(),
                    subtitle = listOf(input.calendarDetail, input.weatherTempLabel).filter { it.isNotBlank() }.joinToString(" · "),
                    priority = PRIORITY_CONTEXT + 5,
                    iconKey = "calendar",
                    actionKind = AtAGlanceActionKind.OPEN_CALENDAR,
                ),
            )
        }

        val shParts = buildList {
            if (input.lightsOnCount > 0) add(if (input.lightsOnCount == 1) "1 light on" else "${input.lightsOnCount} lights on")
            if (input.climateTempLabel.isNotBlank()) add(input.climateTempLabel)
            input.powerWatts?.takeIf { it > 0 }?.let { add("$it W") }
        }
        if (input.haConfigured && shParts.isNotEmpty()) {
            addUnique(
                AtAGlanceCard(
                    id = "smart_home_summary",
                    kind = AtAGlanceCardKind.SMART_HOME,
                    headline = shParts.joinToString(" · "),
                    subtitle = listOf(input.weatherTempLabel, input.dateLabel).filter { it.isNotBlank() }.joinToString(" · "),
                    priority = PRIORITY_CONTEXT,
                    iconKey = "home",
                    actionKind = AtAGlanceActionKind.OPEN_SMART_HOME,
                ),
            )
        }

        if (input.hermesActiveTasks > 0) {
            val n = input.hermesActiveTasks
            addUnique(
                AtAGlanceCard(
                    id = "hermes_tasks",
                    kind = AtAGlanceCardKind.HERMES_AGY,
                    headline = if (n == 1) "1 active Hermes task" else "$n active Hermes tasks",
                    subtitle = input.aiStatusLabel.ifBlank { "Hermes" },
                    priority = PRIORITY_CONTEXT - 5,
                    iconKey = "hermes",
                    actionKind = AtAGlanceActionKind.OPEN_HERMES,
                ),
            )
        }

        val anchorSub = listOf(input.weatherTempLabel, input.weatherConditionLabel)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        addUnique(
            AtAGlanceCard(
                id = "anchor_date",
                kind = AtAGlanceCardKind.DATE_WEATHER,
                headline = input.dateLabel.ifBlank { input.timeLabel },
                subtitle = anchorSub,
                priority = PRIORITY_ANCHOR,
                iconKey = if (input.weatherTempLabel.isNotBlank()) "weather" else "date",
                actionKind = AtAGlanceActionKind.OPEN_AT_A_GLANCE,
            ),
        )

        return candidates.sortedByDescending { it.priority }.take(MAX_CARDS)
    }
}
