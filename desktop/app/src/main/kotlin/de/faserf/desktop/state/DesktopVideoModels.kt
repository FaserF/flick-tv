// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import org.json.JSONArray
import org.json.JSONObject

/** All 9 SponsorBlock categories with smart defaults. */
object DesktopSponsorBlockDefaults {
    const val ACTION_AUTO_SKIP = "auto_skip"
    const val ACTION_TOAST = "toast"
    const val ACTION_MARKER = "marker"
    const val ACTION_OFF = "off"

    val VALID_ACTIONS = listOf(ACTION_AUTO_SKIP, ACTION_TOAST, ACTION_MARKER, ACTION_OFF)

    val CATEGORY_LABELS: List<Pair<String, String>> = listOf(
        "sponsor" to "Sponsor",
        "selfpromo" to "Self-Promotion",
        "interaction" to "Interaction Reminder",
        "intro" to "Intro",
        "outro" to "Outro",
        "preview" to "Preview / Recap",
        "hook" to "Hook / Teaser",
        "filler" to "Filler / Tangent",
        "music_offtopic" to "Non-Music Section",
    )

    val ALL_CATEGORIES: List<String> = CATEGORY_LABELS.map { it.first }

    val DEFAULT_POLICY: Map<String, String> = mapOf(
        "sponsor" to ACTION_AUTO_SKIP,
        "music_offtopic" to ACTION_AUTO_SKIP,
        "selfpromo" to ACTION_TOAST,
        "interaction" to ACTION_TOAST,
        "intro" to ACTION_MARKER,
        "outro" to ACTION_MARKER,
        "preview" to ACTION_MARKER,
        "hook" to ACTION_MARKER,
        "filler" to ACTION_MARKER,
    )

    fun normalizeAction(raw: String?): String {
        val clean = raw?.trim()?.lowercase().orEmpty()
        return if (clean in VALID_ACTIONS) clean else ACTION_MARKER
    }

    fun normalizePolicy(raw: Map<String, String>): Map<String, String> = buildMap {
        for (cat in ALL_CATEGORIES) {
            put(cat, raw[cat]?.let(::normalizeAction) ?: DEFAULT_POLICY.getValue(cat))
        }
    }
}

/** Desktop Video Hub settings mirroring Media Hub `/api/v1/video/settings`. */
data class DesktopVideoSettings(
    val sponsorPolicy: Map<String, String> = DesktopSponsorBlockDefaults.DEFAULT_POLICY,
    val deArrowEnabled: Boolean = true,
    val rydEnabled: Boolean = true,
    val hideShorts: Boolean = false,
    val hideLive: Boolean = false,
    val disableAutoRefresh: Boolean = false,
    val forceOriginalAudio: Boolean = true,
    val liquidGlassEnabled: Boolean = true,
    val syncAuthAcrossDevices: Boolean = true,
    val blockedKeywords: List<String> = emptyList(),
    val blockedChannels: List<String> = emptyList(),
    val preferredQuality: String = "auto",
    val preferredCodec: String = "auto",
    val prefer4k: Boolean = true,
    val preferHdr: Boolean = true,
    val playbackSpeed: Double = 1.0,
    val preservePitch: Boolean = true,
    val incognito: Boolean = false,
    val statsForNerds: Boolean = false,
) {
    fun normalized(): DesktopVideoSettings = copy(
        sponsorPolicy = DesktopSponsorBlockDefaults.normalizePolicy(sponsorPolicy),
        preferredQuality = preferredQuality.trim().lowercase().ifBlank { "auto" },
        preferredCodec = preferredCodec.trim().lowercase().ifBlank { "auto" },
        playbackSpeed = playbackSpeed.coerceIn(0.25, 3.0),
        blockedKeywords = blockedKeywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        blockedChannels = blockedChannels.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
    )

    fun toJson(): JSONObject = JSONObject().apply {
        val sbObj = JSONObject()
        DesktopSponsorBlockDefaults.normalizePolicy(sponsorPolicy).forEach { (k, v) -> sbObj.put(k, v) }
        put("sponsorPolicy", sbObj)
        put("deArrowEnabled", deArrowEnabled)
        put("rydEnabled", rydEnabled)
        put("hideShorts", hideShorts)
        put("hideLive", hideLive)
        put("disableAutoRefresh", disableAutoRefresh)
        put("forceOriginalAudio", forceOriginalAudio)
        put("liquidGlassEnabled", liquidGlassEnabled)
        put("syncAuthAcrossDevices", syncAuthAcrossDevices)
        put("blockedKeywords", JSONArray(blockedKeywords))
        put("blockedChannels", JSONArray(blockedChannels))
        put("preferredQuality", preferredQuality)
        put("preferredCodec", preferredCodec)
        put("prefer4k", prefer4k)
        put("preferHdr", preferHdr)
        put("playbackSpeed", playbackSpeed)
        put("preservePitch", preservePitch)
        put("incognito", incognito)
        put("statsForNerds", statsForNerds)
    }

    companion object {
        val QUALITY_OPTIONS = listOf("auto", "2160p", "1440p", "1080p", "720p", "480p")
        val CODEC_OPTIONS = listOf("auto", "av1", "vp9", "h264")
        val SPEED_PRESETS = listOf(0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0)

        fun fromJson(obj: JSONObject): DesktopVideoSettings {
            val sbObj = obj.optJSONObject("sponsorPolicy") ?: obj.optJSONObject("sponsor_policy")
            val policy = buildMap {
                putAll(DesktopSponsorBlockDefaults.DEFAULT_POLICY)
                if (sbObj != null) {
                    for (cat in DesktopSponsorBlockDefaults.ALL_CATEGORIES) {
                        if (sbObj.has(cat)) put(cat, sbObj.optString(cat, getValue(cat)))
                    }
                }
            }
            return DesktopVideoSettings(
                sponsorPolicy = policy,
                deArrowEnabled = obj.optBoolean("deArrowEnabled", obj.optBoolean("de_arrow_enabled", true)),
                rydEnabled = obj.optBoolean("rydEnabled", obj.optBoolean("ryd_enabled", true)),
                hideShorts = obj.optBoolean("hideShorts", obj.optBoolean("hide_shorts", false)),
                hideLive = obj.optBoolean("hideLive", obj.optBoolean("hide_live", false)),
                disableAutoRefresh = obj.optBoolean("disableAutoRefresh", obj.optBoolean("disable_auto_refresh", false)),
                forceOriginalAudio = obj.optBoolean("forceOriginalAudio", obj.optBoolean("force_original_audio", true)),
                liquidGlassEnabled = obj.optBoolean("liquidGlassEnabled", obj.optBoolean("liquid_glass_enabled", true)),
                syncAuthAcrossDevices = obj.optBoolean("syncAuthAcrossDevices", obj.optBoolean("sync_auth_across_devices", true)),
                blockedKeywords = readStringList(obj, "blockedKeywords", "blocked_keywords"),
                blockedChannels = readStringList(obj, "blockedChannels", "blocked_channels"),
                preferredQuality = obj.optString("preferredQuality", obj.optString("preferred_quality", "auto")),
                preferredCodec = obj.optString("preferredCodec", obj.optString("preferred_codec", "auto")),
                prefer4k = obj.optBoolean("prefer4k", obj.optBoolean("prefer_4k", true)),
                preferHdr = obj.optBoolean("preferHdr", obj.optBoolean("prefer_hdr", true)),
                playbackSpeed = obj.optDouble("playbackSpeed", obj.optDouble("playback_speed", 1.0)),
                preservePitch = obj.optBoolean("preservePitch", obj.optBoolean("preserve_pitch", true)),
                incognito = obj.optBoolean("incognito", false),
                statsForNerds = obj.optBoolean("statsForNerds", obj.optBoolean("stats_for_nerds", false)),
            ).normalized()
        }

        private fun readStringList(obj: JSONObject, camel: String, snake: String): List<String> {
            val arr = obj.optJSONArray(camel) ?: obj.optJSONArray(snake) ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) add(v)
                }
            }
        }
    }
}

data class DesktopVideoItem(
    val id: String,
    val videoId: String,
    val title: String,
    val deArrowTitle: String = "",
    val channelName: String = "",
    val channelId: String = "",
    val thumbnailUrl: String = "",
    val deArrowThumbnailUrl: String = "",
    val durationMs: Long = 0L,
    val isShort: Boolean = false,
    val isLive: Boolean = false,
    val watchUrl: String = "",
    val kind: String = "trending",
    val likeCount: Long? = null,
    val dislikeCount: Long? = null,
    val rydRatio: Double? = null,
) {
    fun displayTitle(useDeArrow: Boolean): String =
        if (useDeArrow && deArrowTitle.isNotBlank()) deArrowTitle else title

    fun displayThumbnail(useDeArrow: Boolean): String =
        if (useDeArrow && deArrowThumbnailUrl.isNotBlank()) deArrowThumbnailUrl else thumbnailUrl
}

data class DesktopSponsorSegment(
    val category: String,
    val startSec: Double,
    val endSec: Double,
    val uuid: String = "",
    val actionType: String = "skip",
)

data class DesktopSponsorEvaluation(
    val segment: DesktopSponsorSegment,
    val action: String,
)

data class DesktopVideoChapter(
    val title: String,
    val startSec: Double,
    val endSec: Double = 0.0,
)

data class DesktopVideoComment(
    val id: String,
    val author: String,
    val text: String,
    val published: String = "",
    val likeCount: Long = 0L,
    val pinned: Boolean = false,
)

data class DesktopVideoBookmark(
    val id: String,
    val videoId: String,
    val title: String,
    val positionSec: Double,
    val note: String = "",
    val createdAt: String = "",
)

data class DesktopVideoAuthStatus(
    val signedIn: Boolean = false,
    val accountName: String = "",
    val email: String = "",
    val avatarUrl: String = "",
    val userCode: String = "",
    val verificationUrl: String = "",
    val deviceCodeExpiresInSec: Int = 0,
    val syncedDevices: Int = 0,
    val lastSyncedAt: String = "",
    val statusMessage: String = "",
)

data class DesktopVideoLibrary(
    val watchLater: List<DesktopVideoItem> = emptyList(),
    val history: List<DesktopVideoItem> = emptyList(),
    val subscriptions: List<DesktopVideoItem> = emptyList(),
    val bookmarks: List<DesktopVideoBookmark> = emptyList(),
)

data class DesktopVideoStreamOption(
    val url: String,
    val height: Int = 0,
    val codec: String = "",
    val mimeType: String = "",
    val bitrateKbps: Int = 0,
    val label: String = "",
)

data class DesktopVideoAudioTrack(
    val url: String,
    val language: String = "",
    val label: String = "",
    val bitrateKbps: Int = 0,
    val isOriginal: Boolean = false,
)

data class DesktopVideoResolveResult(
    val resolved: Boolean = false,
    val videoId: String = "",
    val streamUrl: String = "",
    val audioStreamUrl: String = "",
    val proxyStreamUrl: String = "",
    val dashManifestUrl: String = "",
    val mimeType: String = "",
    val headers: Map<String, String> = emptyMap(),
    val title: String = "",
    val deArrowTitle: String = "",
    val channelName: String = "",
    val thumbnailUrl: String = "",
    val deArrowThumbnailUrl: String = "",
    val durationMs: Long = 0L,
    val isLive: Boolean = false,
    val watchUrl: String = "",
    val audioLanguage: String = "",
    val videoStreams: List<DesktopVideoStreamOption> = emptyList(),
    val audioTracks: List<DesktopVideoAudioTrack> = emptyList(),
    val storyboardFrames: List<String> = emptyList(),
    val sponsorSegments: List<DesktopSponsorSegment> = emptyList(),
    val chapters: List<DesktopVideoChapter> = emptyList(),
    val rydLikeCount: Long? = null,
    val rydDislikeCount: Long? = null,
    val rydRatio: Double? = null,
)

enum class DesktopVideoTab(val label: String) {
    FOR_YOU("For You"),
    SUBSCRIPTIONS("Subscriptions"),
    WATCH_LATER("Watch Later"),
    HISTORY("History"),
    BOOKMARKS("Bookmarks"),
    SEARCH("Search"),
    QUEUE("Queue"),
}

data class DesktopVideoHealth(
    val ok: Boolean = false,
    val engine: String = "",
    val version: String = "",
    val message: String = "",
)

data class DesktopVideoUiState(
    val activeTab: DesktopVideoTab = DesktopVideoTab.FOR_YOU,
    val feedItems: List<DesktopVideoItem> = emptyList(),
    val searchQuery: String = "",
    val searchResults: List<DesktopVideoItem> = emptyList(),
    val queue: List<DesktopVideoItem> = emptyList(),
    val library: DesktopVideoLibrary = DesktopVideoLibrary(),
    val activeVideo: DesktopVideoResolveResult? = null,
    val activeSponsorNotice: String = "",
    val comments: List<DesktopVideoComment> = emptyList(),
    val commentsExpanded: Boolean = false,
    val chaptersExpanded: Boolean = false,
    val settings: DesktopVideoSettings = DesktopVideoSettings(),
    val settingsDialogOpen: Boolean = false,
    val authStatus: DesktopVideoAuthStatus = DesktopVideoAuthStatus(),
    val health: DesktopVideoHealth? = null,
    val runtimeConfigSummary: String = "",
    val isLoading: Boolean = false,
    val statusMessage: String = "",
)

/** Evaluates the highest-priority SponsorBlock action at [positionSec] using [policy]. */
fun evaluateSponsorAction(
    segments: List<DesktopSponsorSegment>,
    positionSec: Double,
    policy: Map<String, String> = DesktopSponsorBlockDefaults.DEFAULT_POLICY,
): DesktopSponsorEvaluation? {
    for (seg in segments) {
        if (seg.endSec <= seg.startSec || positionSec < seg.startSec || positionSec >= seg.endSec - 0.5) continue
        val action = DesktopSponsorBlockDefaults.normalizeAction(policy[seg.category] ?: DesktopSponsorBlockDefaults.DEFAULT_POLICY[seg.category])
        if (action == DesktopSponsorBlockDefaults.ACTION_OFF) continue
        return DesktopSponsorEvaluation(segment = seg, action = action)
    }
    return null
}

/** Filters video lists by Shorts, Live, keyword, and channel rules from [settings]. */
fun filterVideos(items: List<DesktopVideoItem>, settings: DesktopVideoSettings): List<DesktopVideoItem> {
    val keywords = settings.blockedKeywords.map { it.lowercase() }.filter { it.isNotEmpty() }
    val channels = settings.blockedChannels.map { it.lowercase() }.filter { it.isNotEmpty() }
    return items.filter { item ->
        if (settings.hideShorts && item.isShort) return@filter false
        if (settings.hideLive && item.isLive) return@filter false
        if (channels.isNotEmpty()) {
            val ch = item.channelName.lowercase()
            val cid = item.channelId.lowercase()
            if (channels.any { ch.contains(it) || (cid.isNotEmpty() && cid == it) }) return@filter false
        }
        if (keywords.isNotEmpty()) {
            val hay = "${item.title} ${item.deArrowTitle} ${item.channelName}".lowercase()
            if (keywords.any { hay.contains(it) }) return@filter false
        }
        true
    }
}
