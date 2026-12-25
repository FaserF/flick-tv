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
 * Android 17 Glanceable Hub lockscreen/home widget.
 *
 * Ordering (capped at 4 pills):
 * 1. Critical HA / alerts
 * 2. AGY pending approvals
 * 3. Active promoted Live Update
 * 4. AGY quota warnings / active sessions & Hermes alerts / active tasks
 * 5. Energy / weather telemetry
 */
object ChargingAmbientPriorityBuilder {
    private const val MAX_PILLS = 4

    fun build(input: ChargingAmbientInput): ChargingAmbientDisplay {
        val pills = mutableListOf<AmbientPriorityPill>()

        // 1. Critical HA & alerts
        if (input.haCriticalCount > 0) {
            val plural = if (input.haCriticalCount == 1) "alert" else "alerts"
            pills += AmbientPriorityPill(
                id = "ha_critical",
                icon = "🚨",
                label = "HA: ${input.haCriticalCount} $plural",
                detail = input.haWarningText.trim().take(48),
                level = AmbientPriorityLevel.CRITICAL,
                accentHex = "#EF4444",
            )
        } else if (input.haWarningText.isNotBlank()) {
            pills += AmbientPriorityPill(
                id = "ha_warning",
                icon = "⚠️",
                label = "HA Warning",
                detail = input.haWarningText.trim().take(48),
                level = AmbientPriorityLevel.WARNING,
                accentHex = "#F59E0B",
            )
        }

        // 2. AGY approvals
        if (input.agyPendingApprovals > 0) {
            val plural = if (input.agyPendingApprovals == 1) "approval" else "approvals"
            pills += AmbientPriorityPill(
                id = "agy_approvals",
                icon = "✋",
                label = "AGY: ${input.agyPendingApprovals} $plural",
                detail = "Action required",
                level = AmbientPriorityLevel.CRITICAL,
                accentHex = "#F97316",
            )
        }

        // 3. Active promoted Live Update
        val liveTitle = input.activeLiveUpdateTitle.trim()
        if (liveTitle.isNotBlank()) {
            val chip = input.activeLiveUpdateChip.trim().take(16)
            val detail = input.activeLiveUpdateDetail.trim().take(48)
            val combinedDetail = listOf(chip, detail).filter { it.isNotBlank() }.joinToString(" · ")
            pills += AmbientPriorityPill(
                id = "live_update",
                icon = "◉",
                label = liveTitle.take(36),
                detail = combinedDetail,
                level = AmbientPriorityLevel.ACTIVE,
                accentHex = "#38BDF8",
            )
        }

        // 4. AGY quota / active sessions
        if (input.agyQuotaWarning.isNotBlank()) {
            pills += AmbientPriorityPill(
                id = "agy_quota",
                icon = "⏳",
                label = "AGY Quota",
                detail = input.agyQuotaWarning.trim().take(42),
                level = AmbientPriorityLevel.WARNING,
                accentHex = "#F59E0B",
            )
        }
        if (input.agyActiveSessions > 0) {
            val plural = if (input.agyActiveSessions == 1) "session" else "sessions"
            pills += AmbientPriorityPill(
                id = "agy_active",
                icon = "⚡",
                label = "AGY: ${input.agyActiveSessions} $plural",
                level = AmbientPriorityLevel.ACTIVE,
                accentHex = "#38BDF8",
            )
        }

        // 3. Hermes alerts / active tasks
        if (input.hermesAlertText.isNotBlank()) {
            pills += AmbientPriorityPill(
                id = "hermes_alert",
                icon = "🔔",
                label = "Hermes Alert",
                detail = input.hermesAlertText.trim().take(48),
                level = AmbientPriorityLevel.WARNING,
                accentHex = "#FB923C",
            )
        }
        if (input.hermesActiveTasks > 0) {
            val plural = if (input.hermesActiveTasks == 1) "task" else "tasks"
            pills += AmbientPriorityPill(
                id = "hermes_tasks",
                icon = "🤖",
                label = "Hermes: ${input.hermesActiveTasks} $plural",
                level = AmbientPriorityLevel.ACTIVE,
                accentHex = "#22D3EE",
            )
        }

        // 4. Energy / weather telemetry
        input.powerWatts?.takeIf { it > 0 }?.let { watts ->
            pills += AmbientPriorityPill(
                id = "energy",
                icon = "⚡",
                label = "${watts} W",
                level = AmbientPriorityLevel.INFO,
                accentHex = "#34D399",
            )
        }
        if (input.weatherSummary.isNotBlank()) {
            pills += AmbientPriorityPill(
                id = "weather",
                icon = "🌤",
                label = input.weatherSummary.trim().take(36),
                level = AmbientPriorityLevel.INFO,
                accentHex = "#94A3B8",
            )
        }

        val urgentOrActive = pills.any { it.level != AmbientPriorityLevel.INFO }
        val pct = input.batteryPct.coerceIn(0, 100)
        val batteryLine = buildString {
            append(if (input.isCharging) "⚡ " else "🔋 ")
            append(pct)
            append("%")
            val source = input.chargeSourceLabel.trim()
            if (input.isCharging && source.isNotEmpty()) {
                append(" · ")
                append(source)
            }
        }
        val title = input.mediaTitle.trim()
        val artist = input.mediaArtist.trim()
        val mediaLine = when {
            title.isEmpty() -> null
            artist.isEmpty() -> "♪ $title"
            else -> "♪ $title · $artist"
        }

        return ChargingAmbientDisplay(
            batteryLine = batteryLine,
            isMinimalIdle = !urgentOrActive,
            priorityItems = pills.take(MAX_PILLS),
            mediaLine = mediaLine,
        )
    }
}
