// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine

import de.faserf.common.FaserfLogger
import org.json.JSONArray
import org.json.JSONObject

/** Persistent user preferences for the native Video Engine, serialized into `EcosystemConfig`. */
data class VideoSettingsConfig(
    val backendMode: VideoBackendMode = VideoBackendMode.NATIVE_AUTO,
    val playerEngine: VideoPlayerEngineMode = VideoPlayerEngineMode.MEDIA3,
    val maxResolution: String = "auto",
    val preferredCodec: String = "auto",
    val force4k: Boolean = false,
    val forceHdr: Boolean = false,
    val afrEnabled: Boolean = true,
    val ambientGlow: Boolean = true,
    val forceOriginalAudio: Boolean = true,
    val preferredAudioLanguage: String = "",
    val defaultSpeed: Float = 1.0f,
    val pitchLock: Boolean = true,
    val sponsorBlockEnabled: Boolean = true,
    val sponsorPolicy: Map<SponsorCategory, SponsorAction> = SponsorCategory.defaultPolicy(),
    val deArrowEnabled: Boolean = true,
    val deArrowTitles: Boolean = true,
    val deArrowThumbnails: Boolean = true,
    val rydEnabled: Boolean = true,
    val hideShorts: Boolean = false,
    val redirectShortsToShortsApp: Boolean = false,
    val hideLive: Boolean = false,
    val disableAutoFeedRefresh: Boolean = false,
    val keywordFilters: List<String> = emptyList(),
    val channelFilters: List<String> = emptyList(),
    val liquidGlassEnabled: Boolean = true,
    val pipAutoEnter: Boolean = true,
    val backgroundAudioEnabled: Boolean = true,
    val touchGesturesEnabled: Boolean = true,
    val statsForNerds: Boolean = false,
    val incognitoMode: Boolean = false,
    val runtimeConfigAutoUpdate: Boolean = true,
    val runtimeConfigUrl: String = "",
    val serverSidecarFallback: Boolean = true,
    val syncAuthAcrossDevices: Boolean = true,
) {
    fun sponsorActionFor(category: SponsorCategory): SponsorAction =
        if (!sponsorBlockEnabled) SponsorAction.OFF else sponsorPolicy[category] ?: category.defaultAction

    fun toJson(): String = JSONObject().apply {
        put("backendMode", backendMode.key)
        put("playerEngine", playerEngine.key)
        put("maxResolution", maxResolution)
        put("preferredCodec", preferredCodec)
        put("force4k", force4k)
        put("forceHdr", forceHdr)
        put("afrEnabled", afrEnabled)
        put("ambientGlow", ambientGlow)
        put("forceOriginalAudio", forceOriginalAudio)
        put("preferredAudioLanguage", preferredAudioLanguage)
        put("defaultSpeed", defaultSpeed.toDouble())
        put("pitchLock", pitchLock)
        put("sponsorBlockEnabled", sponsorBlockEnabled)
        put("sponsorPolicy", JSONObject().apply {
            SponsorCategory.entries.forEach { cat ->
                put(cat.slug, (sponsorPolicy[cat] ?: cat.defaultAction).key)
            }
        })
        put("deArrowEnabled", deArrowEnabled)
        put("deArrowTitles", deArrowTitles)
        put("deArrowThumbnails", deArrowThumbnails)
        put("rydEnabled", rydEnabled)
        put("hideShorts", hideShorts)
        put("redirectShortsToShortsApp", redirectShortsToShortsApp)
        put("hideLive", hideLive)
        put("disableAutoFeedRefresh", disableAutoFeedRefresh)
        put("keywordFilters", JSONArray(keywordFilters))
        put("channelFilters", JSONArray(channelFilters))
        put("liquidGlassEnabled", liquidGlassEnabled)
        put("pipAutoEnter", pipAutoEnter)
        put("backgroundAudioEnabled", backgroundAudioEnabled)
        put("touchGesturesEnabled", touchGesturesEnabled)
        put("statsForNerds", statsForNerds)
        put("incognitoMode", incognitoMode)
        put("runtimeConfigAutoUpdate", runtimeConfigAutoUpdate)
        put("runtimeConfigUrl", runtimeConfigUrl)
        put("serverSidecarFallback", serverSidecarFallback)
        put("syncAuthAcrossDevices", syncAuthAcrossDevices)
    }.toString()

    companion object {
        private const val TAG = "VideoSettingsConfig"
        val DEFAULT: VideoSettingsConfig = VideoSettingsConfig()

        fun fromJson(raw: String?): VideoSettingsConfig {
            if (raw.isNullOrBlank() || raw.trim() == "{}") return DEFAULT
            return runCatching {
                val obj = JSONObject(raw)
                val policyObj = obj.optJSONObject("sponsorPolicy")
                val parsedPolicy = SponsorCategory.defaultPolicy().toMutableMap()
                if (policyObj != null) {
                    SponsorCategory.entries.forEach { cat ->
                        if (policyObj.has(cat.slug)) {
                            parsedPolicy[cat] = SponsorAction.fromKey(policyObj.optString(cat.slug))
                        }
                    }
                }
                VideoSettingsConfig(
                    backendMode = VideoBackendMode.fromKey(obj.optString("backendMode", DEFAULT.backendMode.key)),
                    playerEngine = VideoPlayerEngineMode.fromKey(obj.optString("playerEngine", DEFAULT.playerEngine.key)),
                    maxResolution = obj.optString("maxResolution", DEFAULT.maxResolution).ifBlank { "auto" },
                    preferredCodec = obj.optString("preferredCodec", DEFAULT.preferredCodec).ifBlank { "auto" },
                    force4k = obj.optBoolean("force4k", DEFAULT.force4k),
                    forceHdr = obj.optBoolean("forceHdr", DEFAULT.forceHdr),
                    afrEnabled = obj.optBoolean("afrEnabled", DEFAULT.afrEnabled),
                    ambientGlow = obj.optBoolean("ambientGlow", DEFAULT.ambientGlow),
                    forceOriginalAudio = obj.optBoolean("forceOriginalAudio", DEFAULT.forceOriginalAudio),
                    preferredAudioLanguage = obj.optString("preferredAudioLanguage", DEFAULT.preferredAudioLanguage),
                    defaultSpeed = obj.optDouble("defaultSpeed", DEFAULT.defaultSpeed.toDouble()).toFloat().coerceIn(0.25f, 4.0f),
                    pitchLock = obj.optBoolean("pitchLock", DEFAULT.pitchLock),
                    sponsorBlockEnabled = obj.optBoolean("sponsorBlockEnabled", DEFAULT.sponsorBlockEnabled),
                    sponsorPolicy = parsedPolicy,
                    deArrowEnabled = obj.optBoolean("deArrowEnabled", DEFAULT.deArrowEnabled),
                    deArrowTitles = obj.optBoolean("deArrowTitles", DEFAULT.deArrowTitles),
                    deArrowThumbnails = obj.optBoolean("deArrowThumbnails", DEFAULT.deArrowThumbnails),
                    rydEnabled = obj.optBoolean("rydEnabled", DEFAULT.rydEnabled),
                    hideShorts = obj.optBoolean("hideShorts", DEFAULT.hideShorts),
                    redirectShortsToShortsApp = obj.optBoolean("redirectShortsToShortsApp", DEFAULT.redirectShortsToShortsApp),
                    hideLive = obj.optBoolean("hideLive", DEFAULT.hideLive),
                    disableAutoFeedRefresh = obj.optBoolean("disableAutoFeedRefresh", DEFAULT.disableAutoFeedRefresh),
                    keywordFilters = obj.optJSONArray("keywordFilters").toStringList(),
                    channelFilters = obj.optJSONArray("channelFilters").toStringList(),
                    liquidGlassEnabled = obj.optBoolean("liquidGlassEnabled", DEFAULT.liquidGlassEnabled),
                    pipAutoEnter = obj.optBoolean("pipAutoEnter", DEFAULT.pipAutoEnter),
                    backgroundAudioEnabled = obj.optBoolean("backgroundAudioEnabled", DEFAULT.backgroundAudioEnabled),
                    touchGesturesEnabled = obj.optBoolean("touchGesturesEnabled", DEFAULT.touchGesturesEnabled),
                    statsForNerds = obj.optBoolean("statsForNerds", DEFAULT.statsForNerds),
                    incognitoMode = obj.optBoolean("incognitoMode", DEFAULT.incognitoMode),
                    runtimeConfigAutoUpdate = obj.optBoolean("runtimeConfigAutoUpdate", DEFAULT.runtimeConfigAutoUpdate),
                    runtimeConfigUrl = obj.optString("runtimeConfigUrl", DEFAULT.runtimeConfigUrl),
                    serverSidecarFallback = obj.optBoolean("serverSidecarFallback", DEFAULT.serverSidecarFallback),
                    syncAuthAcrossDevices = obj.optBoolean("syncAuthAcrossDevices", DEFAULT.syncAuthAcrossDevices),
                )
            }.onFailure { err ->
                FaserfLogger.w(TAG, "Failed parsing VideoSettingsConfig JSON; using defaults: ${err.message}", err)
            }.getOrDefault(DEFAULT)
        }

        private fun JSONArray?.toStringList(): List<String> {
            if (this == null) return emptyList()
            val out = ArrayList<String>(length())
            for (i in 0 until length()) {
                val item = optString(i).trim()
                if (item.isNotEmpty()) out.add(item)
            }
            return out
        }
    }
}
