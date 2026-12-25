// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.digest

import org.json.JSONArray
import org.json.JSONObject

/** High-level semantic category assigned on-device to every captured notification. */
enum class NotificationDigestCategory(val sortOrder: Int) {
    PRIORITY_VIP(0),
    MESSAGING(1),
    SOCIAL_NOISE(2),
    PROMO_SHOPPING_NEWS(3),
    SYSTEM_OTHER(4),
    ;

    companion object {
        fun fromName(raw: String?): NotificationDigestCategory =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: SYSTEM_OTHER
    }
}

/** Per-app behavior controlling how the launcher interacts with the OS notification shade. */
enum class AppShadeMode {
    /** Leave original OS notifications untouched and only mirror into the AI Hub. */
    PASSIVE_MIRROR,

    /** Cancel noisy raw OS notifications and replace with 1 silent grouped digest notification. */
    REPLACE_WITH_DIGEST,

    /** Cancel raw OS notifications and keep them exclusively inside the AI Hub. */
    SILENT_HUB_ONLY,
    ;

    companion object {
        fun fromName(raw: String?): AppShadeMode =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: PASSIVE_MIRROR
    }
}

/** Fine-grained event classification for Snapchat notifications (`com.snapchat.android`). */
enum class SnapchatEventType {
    TYPING,
    SNAP,
    CHAT,
    STORY,
    MEMORY,
    STREAK,
    FRIEND_SUGGESTION,
    PROMO,
    OTHER,
    ;

    val isLowValueNoise: Boolean
        get() = this == STORY || this == MEMORY || this == STREAK || this == FRIEND_SUGGESTION || this == PROMO

    val isDirectMessage: Boolean
        get() = this == SNAP || this == CHAT

    companion object {
        fun fromName(raw: String?): SnapchatEventType? =
            raw?.trim()?.takeIf { it.isNotEmpty() }?.let { token ->
                entries.firstOrNull { it.name.equals(token, ignoreCase = true) }
            }
    }
}

/** Action decision produced by [SnapchatNotificationClassifier]. */
enum class SnapchatAntiSpamAction {
    DROP_IMMEDIATELY,
    SILENT_DIGEST_ONLY,
    GROUP_BY_CONTACT_SILENT_UPDATE,
}

/** Single normalized notification entry retained in the 24h encrypted ring buffer. */
data class CapturedNotificationItem(
    val id: String,
    val key: String,
    val packageName: String,
    val appLabel: String,
    val sender: String,
    val title: String,
    val text: String,
    val channelId: String = "",
    val timestampMs: Long,
    val category: NotificationDigestCategory,
    val snapchatType: SnapchatEventType? = null,
    val count: Int = 1,
    val isSilenced: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("key", key)
        .put("packageName", packageName)
        .put("appLabel", appLabel)
        .put("sender", sender)
        .put("title", title)
        .put("text", text)
        .put("channelId", channelId)
        .put("timestampMs", timestampMs)
        .put("category", category.name)
        .put("snapchatType", snapchatType?.name.orEmpty())
        .put("count", count.coerceAtLeast(1))
        .put("isSilenced", isSilenced)

    companion object {
        fun fromJson(obj: JSONObject): CapturedNotificationItem? {
            val id = obj.optString("id").trim()
            val pkg = obj.optString("packageName").trim()
            if (id.isBlank() || pkg.isBlank()) return null
            return CapturedNotificationItem(
                id = id,
                key = obj.optString("key"),
                packageName = pkg,
                appLabel = obj.optString("appLabel").ifBlank { pkg.substringAfterLast('.') },
                sender = obj.optString("sender"),
                title = obj.optString("title"),
                text = obj.optString("text"),
                channelId = obj.optString("channelId"),
                timestampMs = obj.optLong("timestampMs", 0L),
                category = NotificationDigestCategory.fromName(obj.optString("category")),
                snapchatType = SnapchatEventType.fromName(obj.optString("snapchatType")),
                count = obj.optInt("count", 1).coerceAtLeast(1),
                isSilenced = obj.optBoolean("isSilenced", false),
            )
        }
    }
}

/** Aggregated summary card for a package/category or Snapchat contact group. */
data class DigestClusterSummary(
    val clusterKey: String,
    val packageName: String,
    val appLabel: String,
    val category: NotificationDigestCategory,
    val headline: String,
    val summaryText: String,
    val itemCount: Int,
    val noiseCount: Int = 0,
    val senderBreakdown: Map<String, Int> = emptyMap(),
    val previewLines: List<String> = emptyList(),
    val latestTimestampMs: Long,
    val latestKey: String = "",
    val isSilenced: Boolean = false,
    val usedAiEngine: String = ENGINE_HEURISTIC,
) {
    companion object {
        const val ENGINE_HEURISTIC = "heuristic"
        const val ENGINE_GEMINI_NANO = "gemini_nano"
    }
}

/** User-configurable settings for the on-device AI Notification Hub. */
data class NotificationDigestConfig(
    val masterEnabled: Boolean = true,
    val snapchatSmartModeEnabled: Boolean = true,
    val aiEnabled: Boolean = true,
    val retentionHours: Int = DEFAULT_RETENTION_HOURS,
    val perAppModes: Map<String, AppShadeMode> = DEFAULT_PER_APP_MODES,
    val vipPackages: Set<String> = emptySet(),
    val vipKeywords: Set<String> = emptySet(),
) {
    fun modeFor(packageName: String): AppShadeMode {
        val normalized = packageName.trim().lowercase()
        perAppModes.entries.firstOrNull { it.key.equals(normalized, ignoreCase = true) }?.let {
            return it.value
        }
        return if (normalized == SNAPCHAT_PACKAGE && snapchatSmartModeEnabled) {
            AppShadeMode.REPLACE_WITH_DIGEST
        } else {
            AppShadeMode.PASSIVE_MIRROR
        }
    }

    fun toJson(): JSONObject {
        val modes = JSONObject()
        perAppModes.forEach { (k, v) -> modes.put(k, v.name) }
        val vipPkgs = JSONArray().apply { vipPackages.forEach(::put) }
        val vipKws = JSONArray().apply { vipKeywords.forEach(::put) }
        return JSONObject()
            .put("masterEnabled", masterEnabled)
            .put("snapchatSmartModeEnabled", snapchatSmartModeEnabled)
            .put("aiEnabled", aiEnabled)
            .put("retentionHours", retentionHours.coerceIn(1, 168))
            .put("perAppModes", modes)
            .put("vipPackages", vipPkgs)
            .put("vipKeywords", vipKws)
    }

    companion object {
        const val SNAPCHAT_PACKAGE = "com.snapchat.android"
        const val DEFAULT_RETENTION_HOURS = 24
        val DEFAULT_PER_APP_MODES: Map<String, AppShadeMode> = mapOf(
            SNAPCHAT_PACKAGE to AppShadeMode.REPLACE_WITH_DIGEST,
        )

        fun fromJson(obj: JSONObject): NotificationDigestConfig {
            val modesObj = obj.optJSONObject("perAppModes")
            val modes = LinkedHashMap<String, AppShadeMode>()
            if (modesObj != null) {
                val iter = modesObj.keys()
                while (iter.hasNext()) {
                    val key = iter.next().trim()
                    if (key.isNotEmpty()) {
                        modes[key] = AppShadeMode.fromName(modesObj.optString(key))
                    }
                }
            } else {
                modes.putAll(DEFAULT_PER_APP_MODES)
            }
            val vipPkgs = buildSet {
                val arr = obj.optJSONArray("vipPackages") ?: return@buildSet
                for (i in 0 until arr.length()) {
                    arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let(::add)
                }
            }
            val vipKws = buildSet {
                val arr = obj.optJSONArray("vipKeywords") ?: return@buildSet
                for (i in 0 until arr.length()) {
                    arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let(::add)
                }
            }
            return NotificationDigestConfig(
                masterEnabled = obj.optBoolean("masterEnabled", true),
                snapchatSmartModeEnabled = obj.optBoolean("snapchatSmartModeEnabled", true),
                aiEnabled = obj.optBoolean("aiEnabled", true),
                retentionHours = obj.optInt("retentionHours", DEFAULT_RETENTION_HOURS).coerceIn(1, 168),
                perAppModes = modes,
                vipPackages = vipPkgs,
                vipKeywords = vipKws,
            )
        }
    }
}
