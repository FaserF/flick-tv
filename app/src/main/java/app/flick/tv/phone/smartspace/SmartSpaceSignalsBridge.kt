// SPDX-License-Identifier: MIT
package app.flick.tv.phone.smartspace

import android.content.Context
import app.flick.tv.phone.AtAGlanceInput
import app.flick.tv.phone.SmartSpaceProviderId
import de.faserf.hamqtt.PhoneNotificationBadge

enum class SmartSpaceChipAction {
    OPEN_SMART_HOME,
    OPEN_NOTIFICATIONS,
    OPEN_BATTERY,
    OPEN_AIRPLANE,
    OPEN_ALARM,
    OPEN_CALENDAR,
    OPEN_WEATHER,
    OPEN_HERMES,
}

data class SmartSpaceTelemetryChip(
    val id: String,
    val label: String,
    val iconKey: String,
    val action: SmartSpaceChipAction,
    val isWarning: Boolean = false,
)

data class UnreadSummary(
    val totalCount: Int,
    val topApps: List<String>,
)

/**
 * Pure & permission-safe signal bridge for SmartSpace Pro (At a Glance):
 * summarizes unread notifications, builds compact inline telemetry chips,
 * picks context-aware anchor icons, and computes time-of-day greetings.
 */
object SmartSpaceSignalsBridge {
    const val LOW_BATTERY_CHIP_THRESHOLD = 30
    const val CRITICAL_BATTERY_THRESHOLD = 15

    fun summarizeUnread(
        badges: Collection<PhoneNotificationBadge>,
        labelResolver: ((String) -> String)? = null,
    ): UnreadSummary {
        val grouped = linkedMapOf<String, Int>()
        for (badge in badges) {
            val pkg = badge.packageName.trim()
            if (pkg.isBlank() || badge.count <= 0) continue
            grouped[pkg] = (grouped[pkg] ?: 0) + badge.count
        }
        if (grouped.isEmpty()) return UnreadSummary(totalCount = 0, topApps = emptyList())
        val total = grouped.values.sum()
        val topApps = grouped.entries
            .sortedByDescending { it.value }
            .take(2)
            .map { (pkg, _) ->
                labelResolver?.invoke(pkg)?.takeIf { it.isNotBlank() } ?: shortPackageLabel(pkg)
            }
        return UnreadSummary(totalCount = total, topApps = topApps)
    }

    fun resolveAppLabels(context: Context, badges: Collection<PhoneNotificationBadge>): UnreadSummary {
        val pm = context.packageManager
        return summarizeUnread(badges) { pkg ->
            runCatching {
                val info = pm.getApplicationInfo(pkg, 0)
                pm.getApplicationLabel(info).toString()
            }.getOrNull().orEmpty()
        }
    }

    fun shortPackageLabel(packageName: String): String {
        val parts = packageName.split('.').filter { it.isNotBlank() }
        val raw = parts.lastOrNull() ?: packageName
        return raw.replaceFirstChar { it.uppercase() }
    }

    fun timeOfDayGreeting(hourOfDay: Int, german: Boolean): String = when (hourOfDay) {
        in 5..10 -> if (german) "Guten Morgen" else "Good morning"
        in 11..16 -> if (german) "Schönen Tag" else "Good afternoon"
        in 17..21 -> if (german) "Guten Abend" else "Good evening"
        else -> if (german) "Gute Nacht" else "Good night"
    }

    fun smartAnchorIconKey(
        hasWeather: Boolean,
        hourOfDay: Int,
        airplaneMode: Boolean,
        lightsOnCount: Int,
    ): String = when {
        hasWeather -> "weather"
        hourOfDay in 5..10 -> "morning"
        hourOfDay in 21..23 || hourOfDay in 0..4 -> "night"
        lightsOnCount > 0 -> "home"
        else -> "calendar"
    }

    fun buildInlineChips(
        input: AtAGlanceInput,
        german: Boolean,
        maxChips: Int = 3,
    ): List<SmartSpaceTelemetryChip> {
        val cap = maxChips.coerceIn(0, 6)
        if (cap == 0) return emptyList()
        val chips = ArrayList<SmartSpaceTelemetryChip>(6)
        val deviceEnabled = SmartSpaceProviderId.DEVICE_SYSTEM in input.enabledProviders
        val haEnabled = SmartSpaceProviderId.SMART_HOME in input.enabledProviders

        if (deviceEnabled && input.airplaneMode) {
            chips += SmartSpaceTelemetryChip(
                id = "chip_airplane",
                label = SmartSpaceCopy.airplaneMode(german),
                iconKey = "airplane",
                action = SmartSpaceChipAction.OPEN_AIRPLANE,
                isWarning = false,
            )
        }
        if (deviceEnabled && input.dndActive) {
            chips += SmartSpaceTelemetryChip(
                id = "chip_dnd",
                label = if (german) "Ruhe" else "DND",
                iconKey = "night",
                action = SmartSpaceChipAction.OPEN_NOTIFICATIONS,
                isWarning = false,
            )
        }
        if (deviceEnabled && input.batteryPct in 1..LOW_BATTERY_CHIP_THRESHOLD && !input.isCharging) {
            chips += SmartSpaceTelemetryChip(
                id = "chip_battery",
                label = SmartSpaceCopy.batteryPct(input.batteryPct),
                iconKey = "battery",
                action = SmartSpaceChipAction.OPEN_BATTERY,
                isWarning = input.batteryPct <= LOW_BATTERY_CHIP_THRESHOLD,
            )
        } else if (deviceEnabled && input.isCharging && input.batteryPct in 1..99) {
            chips += SmartSpaceTelemetryChip(
                id = "chip_charging",
                label = "${input.batteryPct}%",
                iconKey = "battery_charging",
                action = SmartSpaceChipAction.OPEN_BATTERY,
                isWarning = false,
            )
        }
        if (input.unreadNotificationCount > 0) {
            chips += SmartSpaceTelemetryChip(
                id = "chip_unread",
                label = SmartSpaceCopy.unreadChip(input.unreadNotificationCount, german),
                iconKey = "notifications",
                action = SmartSpaceChipAction.OPEN_NOTIFICATIONS,
                isWarning = false,
            )
        }
        val activeUrgent = de.faserf.common.notify.LauncherNotificationHub.inbox.snapshot().firstOrNull { it.isUrgentOrCritical || it.liveCard != null }
        if (activeUrgent != null) {
            val eta = activeUrgent.liveCard?.etaText?.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()
            chips += SmartSpaceTelemetryChip(
                id = "chip_inbox_urgent",
                label = "${activeUrgent.title.ifBlank { activeUrgent.badge }.take(18)}$eta",
                iconKey = if (activeUrgent.isUrgentOrCritical) "warning" else "notifications",
                action = SmartSpaceChipAction.OPEN_NOTIFICATIONS,
                isWarning = activeUrgent.isUrgentOrCritical,
            )
        }
        if (haEnabled && input.haConfigured && input.showSmartHomeInlineChip) {
            if (input.lightsOnCount > 0) {
                chips += SmartSpaceTelemetryChip(
                    id = "chip_lights",
                    label = SmartSpaceCopy.lightsOn(input.lightsOnCount, german),
                    iconKey = "home",
                    action = SmartSpaceChipAction.OPEN_SMART_HOME,
                )
            }
            if (input.climateTempLabel.isNotBlank()) {
                chips += SmartSpaceTelemetryChip(
                    id = "chip_climate",
                    label = input.climateTempLabel,
                    iconKey = "thermostat",
                    action = SmartSpaceChipAction.OPEN_SMART_HOME,
                )
            }
            input.pvWatts?.takeIf { it > 50 }?.let { watts ->
                chips += SmartSpaceTelemetryChip(
                    id = "chip_pv",
                    label = "☀ ${watts}W",
                    iconKey = "bolt",
                    action = SmartSpaceChipAction.OPEN_SMART_HOME,
                )
            }
        }
        if (SmartSpaceProviderId.CALENDAR_ALARM in input.enabledProviders && input.nextAlarmLabel.isNotBlank()) {
            chips += SmartSpaceTelemetryChip(
                id = "chip_alarm",
                label = input.nextAlarmLabel,
                iconKey = "alarm",
                action = SmartSpaceChipAction.OPEN_ALARM,
            )
        }
        if (input.hermesActiveTasks > 0 && SmartSpaceProviderId.MEDIA_CONTINUITY_AI in input.enabledProviders) {
            chips += SmartSpaceTelemetryChip(
                id = "chip_hermes",
                label = "${input.hermesActiveTasks} AI",
                iconKey = "hermes",
                action = SmartSpaceChipAction.OPEN_HERMES,
            )
        }
        return chips.take(cap)
    }
}
