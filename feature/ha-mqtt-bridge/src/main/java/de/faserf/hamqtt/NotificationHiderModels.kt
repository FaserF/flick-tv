// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import org.json.JSONObject

/** How a rule's text/title/channel patterns are matched against a notification. */
enum class NotificationMatchMode {
    CONTAINS,
    EXACT,
    REGEX,
    ;

    companion object {
        fun fromName(raw: String?): NotificationMatchMode =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: CONTAINS
    }
}

/** How matched notifications are suppressed by the listener service. */
enum class NotificationHideStrategy {
    AUTO,
    CANCEL_ONLY,
    SNOOZE_ONLY,
    ;

    companion object {
        fun fromName(raw: String?): NotificationHideStrategy =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}

/** Persistent rule describing notifications to suppress automatically. */
data class NotificationHideRule(
    val id: String,
    val label: String,
    val packageName: String = "",
    val titlePattern: String = "",
    val textPattern: String = "",
    val channelId: String = "",
    val matchMode: NotificationMatchMode = NotificationMatchMode.CONTAINS,
    val ignoreCase: Boolean = true,
    val strategy: NotificationHideStrategy = NotificationHideStrategy.AUTO,
    val enabled: Boolean = true,
    val blockedCount: Long = 0L,
    val lastBlockedAtMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("label", label)
        .put("packageName", packageName)
        .put("titlePattern", titlePattern)
        .put("textPattern", textPattern)
        .put("channelId", channelId)
        .put("matchMode", matchMode.name)
        .put("ignoreCase", ignoreCase)
        .put("strategy", strategy.name)
        .put("enabled", enabled)
        .put("blockedCount", blockedCount)
        .put("lastBlockedAtMs", lastBlockedAtMs)

    companion object {
        fun fromJson(obj: JSONObject): NotificationHideRule? {
            val id = obj.optString("id").trim()
            if (id.isBlank()) return null
            return NotificationHideRule(
                id = id,
                label = obj.optString("label").trim().ifBlank { id },
                packageName = obj.optString("packageName").trim(),
                titlePattern = obj.optString("titlePattern").trim(),
                textPattern = obj.optString("textPattern").trim(),
                channelId = obj.optString("channelId").trim(),
                matchMode = NotificationMatchMode.fromName(obj.optString("matchMode")),
                ignoreCase = obj.optBoolean("ignoreCase", true),
                strategy = NotificationHideStrategy.fromName(obj.optString("strategy")),
                enabled = obj.optBoolean("enabled", true),
                blockedCount = obj.optLong("blockedCount", 0L).coerceAtLeast(0L),
                lastBlockedAtMs = obj.optLong("lastBlockedAtMs", 0L).coerceAtLeast(0L),
            )
        }
    }
}

/** Pure JVM snapshot extracted from a StatusBarNotification for matching and testing. */
data class NotificationMatchSnapshot(
    val packageName: String,
    val channelId: String = "",
    val title: String = "",
    val text: String = "",
    val bigText: String = "",
    val subText: String = "",
    val isOngoing: Boolean = false,
    val isClearable: Boolean = true,
)

/** Ring-buffer history entry recorded whenever a rule suppresses a notification. */
data class BlockedNotificationEvent(
    val timestampMs: Long,
    val ruleId: String,
    val ruleLabel: String,
    val packageName: String,
    val title: String,
    val text: String,
    val action: String,
)

/** Active notification summary exposed to UI pickers for one-tap rule creation. */
data class ActiveNotificationCandidate(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val channelId: String,
    val title: String,
    val text: String,
    val bigText: String,
    val isOngoing: Boolean,
    val isClearable: Boolean,
)

/** Opt-in generic presets for common persistent Android system/app warnings. */
object BuiltInHidePresets {
    val homeAssistantLocationWarning: NotificationHideRule = NotificationHideRule(
        id = "preset_ha_location_disabled",
        label = "Home Assistant Location Warning",
        packageName = "io.homeassistant.companion.android",
        titlePattern = "Location is disabled",
        channelId = "Location disabled",
        matchMode = NotificationMatchMode.CONTAINS,
        ignoreCase = true,
        strategy = NotificationHideStrategy.AUTO,
        enabled = true,
    )

    val personalSafetyCarCrash: NotificationHideRule = NotificationHideRule(
        id = "preset_safetyhub_car_crash",
        label = "Personal Safety Car Crash Warning",
        packageName = "com.google.android.apps.safetyhub",
        titlePattern = "Can't detect car crashes",
        channelId = "CarCrashFeatureStateUpdatesChannel",
        matchMode = NotificationMatchMode.CONTAINS,
        ignoreCase = true,
        strategy = NotificationHideStrategy.AUTO,
        enabled = true,
    )

    val androidSystemBackground: NotificationHideRule = NotificationHideRule(
        id = "preset_android_running_background",
        label = "Android System Background Notice",
        packageName = "android",
        titlePattern = "is running in the background",
        matchMode = NotificationMatchMode.CONTAINS,
        ignoreCase = true,
        strategy = NotificationHideStrategy.SNOOZE_ONLY,
        enabled = true,
    )

    val all: List<NotificationHideRule> = listOf(
        homeAssistantLocationWarning,
        personalSafetyCarCrash,
        androidSystemBackground,
    )
}
