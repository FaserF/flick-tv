package de.faserf.hermesjarvis

enum class AmbientPriorityLevel { CRITICAL, WARNING, ACTIVE, INFO }

data class AmbientPriorityPill(
    val id: String,
    val icon: String,
    val label: String,
    val detail: String = "",
    val level: AmbientPriorityLevel,
    val accentHex: String,
)

data class ChargingAmbientInput(
    val batteryPct: Int = 0,
    val isCharging: Boolean = false,
    val chargeSourceLabel: String = "",
    val chargeEtaLabel: String = "",
    val nextAlarmLabel: String = "",
    val nextCalendarTitle: String = "",
    val nextCalendarDetail: String = "",
    val smartHomeAlertText: String = "",
    val smartHomeAlertDetail: String = "",
    val weatherWarningText: String = "",
    val breakingNewsHeadline: String = "",
    val german: Boolean = false,
    val hermesActiveTasks: Int = 0,
    val hermesAlertText: String = "",
    val agyActiveSessions: Int = 0,
    val agyPendingApprovals: Int = 0,
    val agyQuotaWarning: String = "",
    val haWarningText: String = "",
    val haCriticalCount: Int = 0,
    val powerWatts: Int? = null,
    val weatherSummary: String = "",
    val mediaTitle: String = "",
    val mediaArtist: String = "",
    val activeLiveUpdateTitle: String = "",
    val activeLiveUpdateDetail: String = "",
    val activeLiveUpdateChip: String = "",
)

data class ChargingAmbientDisplay(
    val batteryLine: String,
    val isMinimalIdle: Boolean,
    val priorityItems: List<AmbientPriorityPill>,
    val mediaLine: String?,
)

/**
 * Pure priority model for the true-black OLED Charging Ambient DreamService and
 * Glanceable Hub widget. Capped at 4 pills for calm, burn-in-safe glanceability.
 */
object ChargingAmbientPriorityBuilder {
    private const val MAX_PILLS = 4

    fun build(input: ChargingAmbientInput): ChargingAmbientDisplay {
        val pills = mutableListOf<AmbientPriorityPill>()
        val de = input.german

        // 1. Critical HA, Smart Home security/window & weather alerts
        if (input.haCriticalCount > 0) {
            val label = if (de) "HA: ${input.haCriticalCount} Alarm${if (input.haCriticalCount == 1) "" else "e"}"
            else "HA: ${input.haCriticalCount} ${if (input.haCriticalCount == 1) "alert" else "alerts"}"
            pills += AmbientPriorityPill("ha_critical", "🚨", label, input.haWarningText.trim().take(48), AmbientPriorityLevel.CRITICAL, "#EF4444")
        } else if (input.weatherWarningText.isNotBlank()) {
            pills += AmbientPriorityPill("weather_warn", "⛈️", if (de) "Wetterwarnung" else "Weather alert", input.weatherWarningText.trim().take(48), AmbientPriorityLevel.CRITICAL, "#F87171")
        } else if (input.smartHomeAlertText.isNotBlank()) {
            pills += AmbientPriorityPill(
                "sh_alert",
                "⚠️",
                input.smartHomeAlertText.trim().take(42),
                input.smartHomeAlertDetail.trim().take(64).ifBlank { if (de) "Smart Home" else "Smart Home" },
                AmbientPriorityLevel.WARNING,
                "#F59E0B",
            )
        } else if (input.haWarningText.isNotBlank()) {
            pills += AmbientPriorityPill("ha_warning", "⚠️", if (de) "HA Hinweis" else "HA Warning", input.haWarningText.trim().take(48), AmbientPriorityLevel.WARNING, "#F59E0B")
        }

        // 2. AGY approvals
        if (input.agyPendingApprovals > 0) {
            val label = if (de) "AGY: ${input.agyPendingApprovals} Freigabe${if (input.agyPendingApprovals == 1) "" else "n"}"
            else "AGY: ${input.agyPendingApprovals} ${if (input.agyPendingApprovals == 1) "approval" else "approvals"}"
            pills += AmbientPriorityPill("agy_approvals", "✋", label, if (de) "Aktion nötig" else "Action required", AmbientPriorityLevel.CRITICAL, "#F97316")
        }

        // 3. Active promoted Live Update
        val liveTitle = input.activeLiveUpdateTitle.trim()
        if (liveTitle.isNotBlank()) {
            val combinedDetail = listOf(input.activeLiveUpdateChip.trim().take(16), input.activeLiveUpdateDetail.trim().take(48)).filter(String::isNotBlank).joinToString(" · ")
            pills += AmbientPriorityPill("live_update", "◉", liveTitle.take(36), combinedDetail, AmbientPriorityLevel.ACTIVE, "#38BDF8")
        }

        // 4. Next alarm & calendar
        if (input.nextAlarmLabel.isNotBlank()) {
            pills += AmbientPriorityPill("next_alarm", "⏰", if (de) "Wecker ${input.nextAlarmLabel}" else "Alarm ${input.nextAlarmLabel}", "", AmbientPriorityLevel.INFO, "#94A3B8")
        }
        if (input.nextCalendarTitle.isNotBlank()) {
            pills += AmbientPriorityPill("next_cal", "📅", input.nextCalendarTitle.trim().take(36), input.nextCalendarDetail.trim().take(30), AmbientPriorityLevel.ACTIVE, "#818CF8")
        }

        // 5. AGY quota / active sessions & Hermes
        if (input.agyQuotaWarning.isNotBlank()) {
            pills += AmbientPriorityPill("agy_quota", "⏳", "AGY Quota", input.agyQuotaWarning.trim().take(42), AmbientPriorityLevel.WARNING, "#F59E0B")
        }
        if (input.agyActiveSessions > 0) {
            pills += AmbientPriorityPill("agy_active", "⚡", "AGY: ${input.agyActiveSessions} ${if (input.agyActiveSessions == 1) "session" else "sessions"}", "", AmbientPriorityLevel.ACTIVE, "#38BDF8")
        }
        if (input.hermesAlertText.isNotBlank()) {
            pills += AmbientPriorityPill("hermes_alert", "🔔", "Hermes Alert", input.hermesAlertText.trim().take(48), AmbientPriorityLevel.WARNING, "#FB923C")
        }
        if (input.hermesActiveTasks > 0) {
            pills += AmbientPriorityPill("hermes_tasks", "🤖", "Hermes: ${input.hermesActiveTasks} ${if (input.hermesActiveTasks == 1) "task" else "tasks"}", "", AmbientPriorityLevel.ACTIVE, "#22D3EE")
        }

        // 6. Energy / Weather / Breaking news
        input.powerWatts?.takeIf { it > 0 }?.let { watts ->
            pills += AmbientPriorityPill("energy", "⚡", "$watts W", "", AmbientPriorityLevel.INFO, "#34D399")
        }
        if (input.weatherSummary.isNotBlank()) {
            pills += AmbientPriorityPill("weather", "🌤", input.weatherSummary.trim().take(36), "", AmbientPriorityLevel.INFO, "#94A3B8")
        }
        if (input.breakingNewsHeadline.isNotBlank()) {
            pills += AmbientPriorityPill("news", "📰", input.breakingNewsHeadline.trim().take(44), if (de) "Eilmeldung" else "Breaking", AmbientPriorityLevel.INFO, "#60A5FA")
        }

        val urgentOrActive = pills.any { it.level != AmbientPriorityLevel.INFO } || input.nextAlarmLabel.isNotBlank()
        val pct = input.batteryPct.coerceIn(0, 100)
        val batteryLine = buildString {
            append(if (input.isCharging) "⚡ " else "🔋 ")
            append(pct)
            append("%")
            val source = input.chargeSourceLabel.trim()
            if (input.isCharging && source.isNotEmpty()) append(" · ").append(source)
            val eta = input.chargeEtaLabel.trim()
            if (input.isCharging && eta.isNotEmpty()) append(" · ").append(eta)
        }
        val title = input.mediaTitle.trim()
        val artist = input.mediaArtist.trim()
        val mediaLine = when {
            title.isEmpty() -> null
            artist.isEmpty() -> "♪ $title"
            else -> "♪ $title · $artist"
        }
        return ChargingAmbientDisplay(batteryLine, isMinimalIdle = !urgentOrActive, priorityItems = pills.take(MAX_PILLS), mediaLine = mediaLine)
    }
}
