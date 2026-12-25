// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.UnifiedMediaCredentials
import de.faserf.designsystem.tv.TvDisplayQualityBridge
import de.faserf.mediacore.engine.TvSpatialAudioBridge
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsTone
import de.faserf.videoengine.SponsorAction
import de.faserf.videoengine.SponsorCategory
import de.faserf.videoengine.VideoSettingsConfig
import de.faserf.videoengine.config.RuntimeExtractorConfigStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject

internal fun buildVideoQualityAndAudioGroups(
    video: VideoSettingsConfig,
    updateVideo: ((VideoSettingsConfig) -> VideoSettingsConfig) -> Unit,
    onEditVideoFilter: (VideoFilterField) -> Unit,
    mediaQualityEnabled: Boolean = true,
    onToggleMediaQuality: (Boolean) -> Unit = {},
    spatialAudioEnabled: Boolean = true,
    onToggleSpatialAudio: (Boolean) -> Unit = {},
): List<SettingsCardGroup> {
    val qualityGroup = SettingsCardGroup(
        id = "video_quality_codec",
        title = "Quality, Codec & Display",
        entries = listOf(
            SettingsEntry.SingleChoice(
                id = "video_max_resolution",
                title = "Maximum Resolution",
                selectedId = video.maxResolution,
                options = listOf(
                    SettingsChoiceOption("auto", "Auto"),
                    SettingsChoiceOption("2160p", "2160p (4K)"),
                    SettingsChoiceOption("1440p", "1440p (2K)"),
                    SettingsChoiceOption("1080p", "1080p (Full HD)"),
                    SettingsChoiceOption("720p", "720p (HD)"),
                    SettingsChoiceOption("480p", "480p (SD)"),
                ),
                onSelect = { v -> updateVideo { it.copy(maxResolution = v) } },
            ),
            SettingsEntry.SingleChoice(
                id = "video_preferred_codec",
                title = "Preferred Codec",
                selectedId = video.preferredCodec,
                options = listOf(
                    SettingsChoiceOption("auto", "Auto"),
                    SettingsChoiceOption("av1", "AV1"),
                    SettingsChoiceOption("vp9", "VP9"),
                    SettingsChoiceOption("h264", "H.264 / AVC"),
                ),
                onSelect = { v -> updateVideo { it.copy(preferredCodec = v) } },
            ),
            SettingsEntry.Toggle(id = "video_force_4k", title = "Force 4K Streams", summary = "Prefer 2160p streams even on smaller displays", checked = video.force4k) { v -> updateVideo { it.copy(force4k = v) } },
            SettingsEntry.Toggle(id = "video_force_hdr", title = "Force HDR Output", summary = "Prefer HDR10/HLG streams when supported by hardware", checked = video.forceHdr) { v -> updateVideo { it.copy(forceHdr = v) } },
            SettingsEntry.Toggle(id = "video_afr_enabled", title = "Video: Auto Frame Rate Matching", summary = "Seamless 23.976–60 Hz TV 11+ AFR via TvDisplayQualityBridge", checked = video.afrEnabled) { v -> updateVideo { it.copy(afrEnabled = v) } },
            SettingsEntry.Toggle(id = "video_mq_profile", title = "Video: TV 16 MediaQualityManager Profile", summary = "Auto-apply HDR/Cinema picture profile when supported", checked = mediaQualityEnabled, onCheckedChange = onToggleMediaQuality),
            SettingsEntry.Toggle(id = "video_ambient_glow", title = "Ambient Glow Backdrop", summary = "Soft color aura around the player frame", checked = video.ambientGlow) { v -> updateVideo { it.copy(ambientGlow = v) } },
            SettingsEntry.Toggle(id = "video_stats_for_nerds", title = "Stats for Nerds Overlay", summary = "Show codec, resolution, bitrate & dropped frames", checked = video.statsForNerds) { v -> updateVideo { it.copy(statsForNerds = v) } },
        ),
    )

    val audioGroup = SettingsCardGroup(
        id = "video_audio_playback",
        title = "Audio & Playback",
        entries = listOf(
            SettingsEntry.Toggle(id = "video_force_original_audio", title = "Force Original Audio Track", summary = "Avoid auto-dubbed tracks when original audio is available", checked = video.forceOriginalAudio) { v -> updateVideo { it.copy(forceOriginalAudio = v) } },
            SettingsEntry.Toggle(id = "video_spatial_iamf", title = "IAMF / Eclipsa & Spatial Audio", summary = "Prefer IAMF/Eclipsa, Spatializer, or HDMI Atmos tracks", checked = spatialAudioEnabled, onCheckedChange = onToggleSpatialAudio),
            SettingsEntry.Action(
                id = "video_preferred_audio_lang",
                title = "Video: Preferred Audio Language",
                summary = video.preferredAudioLanguage.ifBlank { "Auto / original" },
                iconKey = "language",
                onClick = { onEditVideoFilter(VideoFilterField.AUDIO_LANGUAGE) },
            ),
            SettingsEntry.SliderStep(
                id = "video_default_speed",
                title = "Default Playback Speed",
                value = video.defaultSpeed,
                valueRange = 0.25f..4.0f,
                steps = 14,
                valueFormatter = { "%.2fx".format(it) },
                onValueChange = { v -> updateVideo { it.copy(defaultSpeed = v) } },
            ),
            SettingsEntry.Toggle(id = "video_pitch_lock", title = "Lock Audio Pitch", summary = "Preserve natural voice pitch when changing speed", checked = video.pitchLock) { v -> updateVideo { it.copy(pitchLock = v) } },
            SettingsEntry.Toggle(id = "video_background_audio", title = "Background Audio Playback", summary = "Continue audio playback when leaving the video screen", checked = video.backgroundAudioEnabled) { v -> updateVideo { it.copy(backgroundAudioEnabled = v) } },
            SettingsEntry.Toggle(id = "video_pip_auto_enter", title = "Video: Auto Picture-in-Picture", summary = "Enter PiP automatically when minimizing during playback", checked = video.pipAutoEnter) { v -> updateVideo { it.copy(pipAutoEnter = v) } },
        ),
    )

    return listOf(qualityGroup, audioGroup)
}

internal fun buildSponsorBlockGroup(
    video: VideoSettingsConfig,
    updateVideo: ((VideoSettingsConfig) -> VideoSettingsConfig) -> Unit,
): SettingsCardGroup {
    val actionOptions = listOf(
        SettingsChoiceOption(SponsorAction.AUTO_SKIP.key, "Auto-skip"),
        SettingsChoiceOption(SponsorAction.TOAST.key, "Toast prompt"),
        SettingsChoiceOption(SponsorAction.MARKER.key, "Seekbar marker"),
        SettingsChoiceOption(SponsorAction.OFF.key, "Off"),
    )
    val categoryLabels = mapOf(
        SponsorCategory.SPONSOR to "Sponsor",
        SponsorCategory.SELFPROMO to "Self-Promotion",
        SponsorCategory.INTERACTION to "Interaction Reminder",
        SponsorCategory.INTRO to "Intro / Intermission",
        SponsorCategory.OUTRO to "Outro / Endcards",
        SponsorCategory.PREVIEW to "Preview / Recap",
        SponsorCategory.MUSIC_OFFTOPIC to "Non-Music Section",
        SponsorCategory.FILLER to "Filler / Tangent",
        SponsorCategory.POI_HIGHLIGHT to "Highlight (POI)",
    )
    return SettingsCardGroup(
        id = "video_sponsorblock",
        title = "SponsorBlock (9 Categories)",
        entries = buildList {
            add(
                SettingsEntry.Toggle(
                    id = "video_sb_enabled",
                    title = "Enable SponsorBlock",
                    summary = "Automatically handle sponsored and non-content segments",
                    checked = video.sponsorBlockEnabled,
                    onCheckedChange = { v -> updateVideo { it.copy(sponsorBlockEnabled = v) } },
                ),
            )
            SponsorCategory.entries.forEach { cat ->
                add(
                    SettingsEntry.SingleChoice(
                        id = "video_sb_${cat.slug}",
                        title = categoryLabels[cat] ?: cat.slug,
                        selectedId = (video.sponsorPolicy[cat] ?: cat.defaultAction).key,
                        options = actionOptions,
                        onSelect = { raw ->
                            val action = SponsorAction.fromKey(raw)
                            updateVideo { cur -> cur.copy(sponsorPolicy = cur.sponsorPolicy + (cat to action)) }
                        },
                    ),
                )
            }
        },
    )
}

internal fun buildEnhancementsAndAccountGroups(
    context: Context,
    configStore: EcosystemConfigStore,
    video: VideoSettingsConfig,
    coroutineScope: CoroutineScope,
    updateVideo: ((VideoSettingsConfig) -> VideoSettingsConfig) -> Unit,
    onOpenVideo: () -> Unit,
    onEditVideoFilter: (VideoFilterField) -> Unit,
    onMessage: (String) -> Unit,
): List<SettingsCardGroup> {
    val cfg = configStore.current
    val displayCaps = runCatching { TvDisplayQualityBridge.probe(context) }.getOrNull()
    val spatialProbe = runCatching { TvSpatialAudioBridge.probe(context) }.getOrNull()
    val authSummary = parseAuthStatusLabel(cfg.youtubeOAuthJson)
    val signedIn = authSummary != null

    val enhancementsGroup = SettingsCardGroup(
        id = "video_enhancements_filters",
        title = "Enhancements & Feed Filters",
        entries = listOf(
            SettingsEntry.Toggle(id = "video_dearrow", title = "DeArrow", summary = "Replace clickbait titles & thumbnails via community data", checked = video.deArrowEnabled) { v -> updateVideo { it.copy(deArrowEnabled = v) } },
            SettingsEntry.Toggle(id = "video_dearrow_titles", title = "DeArrow Titles", checked = video.deArrowTitles) { v -> updateVideo { it.copy(deArrowTitles = v) } },
            SettingsEntry.Toggle(id = "video_dearrow_thumbs", title = "DeArrow Thumbnails", checked = video.deArrowThumbnails) { v -> updateVideo { it.copy(deArrowThumbnails = v) } },
            SettingsEntry.Toggle(id = "video_ryd", title = "Return YouTube Dislike", summary = "Display community-estimated dislike counts", checked = video.rydEnabled) { v -> updateVideo { it.copy(rydEnabled = v) } },
            SettingsEntry.Toggle(id = "video_hide_shorts", title = "Hide Shorts", checked = video.hideShorts) { v -> updateVideo { it.copy(hideShorts = v) } },
            SettingsEntry.Toggle(id = "video_redirect_shorts_app", title = "Open Shorts in dedicated Shorts app", summary = "Routes YouTube Shorts taps into the phone-only Shorts app with Focus limits", checked = video.redirectShortsToShortsApp) { v -> updateVideo { it.copy(redirectShortsToShortsApp = v) } },
            SettingsEntry.Toggle(id = "video_hide_live", title = "Hide Live Streams", checked = video.hideLive) { v -> updateVideo { it.copy(hideLive = v) } },
            SettingsEntry.Toggle(id = "video_disable_auto_refresh", title = "Disable Auto Feed Refresh", checked = video.disableAutoFeedRefresh) { v -> updateVideo { it.copy(disableAutoFeedRefresh = v) } },
            SettingsEntry.Toggle(id = "video_liquid_glass", title = "Liquid Glass Player UI", checked = video.liquidGlassEnabled) { v -> updateVideo { it.copy(liquidGlassEnabled = v) } },
            SettingsEntry.StatusPill(
                id = "video_tv_av_caps",
                title = "TV Pro A/V Capabilities",
                summary = if (displayCaps?.mediaQualityServiceAvailable == true) "MediaQualityManager active · ${displayCaps.supportedHdrFormats.joinToString("/").ifBlank { "SDR" }}" else "TV 11+ AFR · ${displayCaps?.supportedHdrFormats?.joinToString("/").orEmpty().ifBlank { "SDR" }}",
                statusLabel = spatialProbe?.tier?.name?.replace('_', ' ') ?: "AUTO",
                tone = SettingsTone.INFO,
            ),
            SettingsEntry.Toggle(id = "video_touch_gestures", title = "Touch Brightness & Volume Gestures", checked = video.touchGesturesEnabled) { v -> updateVideo { it.copy(touchGesturesEnabled = v) } },
            SettingsEntry.Action(
                id = "video_keyword_filters",
                title = "Keyword Filters",
                summary = video.keywordFilters.joinToString(", ").ifBlank { "None" },
                iconKey = "filter",
                onClick = { onEditVideoFilter(VideoFilterField.KEYWORDS) },
            ),
            SettingsEntry.Action(
                id = "video_channel_filters",
                title = "Channel Filters",
                summary = video.channelFilters.joinToString(", ").ifBlank { "None" },
                iconKey = "filter",
                onClick = { onEditVideoFilter(VideoFilterField.CHANNELS) },
            ),
        ),
    )

    val accountGroup = SettingsCardGroup(
        id = "video_account_sync",
        title = "YouTube Account & Cross-Device Sync",
        entries = listOf(
            SettingsEntry.StatusPill(
                id = "video_auth_status",
                title = "YouTube Account Status",
                summary = authSummary ?: "Anonymous mode — local history & subscriptions only",
                statusLabel = if (signedIn) "Signed In" else "Anonymous",
                tone = if (signedIn) SettingsTone.SUCCESS else SettingsTone.INFO,
            ),
            SettingsEntry.Toggle(id = "video_sync_auth", title = "Sync Account Across Devices", summary = "Sync YouTube OAuth via your paired Media Hub", checked = video.syncAuthAcrossDevices) { v -> updateVideo { it.copy(syncAuthAcrossDevices = v) } },
            SettingsEntry.Toggle(id = "video_incognito", title = "Incognito Mode", summary = "Pause watch history and search logging", checked = video.incognitoMode) { v -> updateVideo { it.copy(incognitoMode = v) } },
            SettingsEntry.Action(id = "video_open_signin", title = "Open YouTube Sign-In", summary = "Launch Video Hub to sign in with TV device code", iconKey = "video", onClick = onOpenVideo),
            SettingsEntry.Action(
                id = "video_sync_auth_now",
                title = "Sync Auth from Media Hub Now",
                summary = "Pull the latest YouTube credentials from Media Hub",
                iconKey = "sync",
                onClick = {
                    coroutineScope.launch {
                        val res = UnifiedMediaCredentials.syncFromMediaHub(configStore, overwriteExisting = true)
                        onMessage(res.message.ifBlank { if (res.youtubeHydrated) "YouTube auth synced" else "Sync complete" })
                    }
                },
            ),
            SettingsEntry.Action(
                id = "video_sign_out_all",
                title = "Sign Out Everywhere",
                summary = "Clear local YouTube credentials and remove synced copy from Media Hub",
                iconKey = "logout",
                destructive = true,
                onClick = {
                    configStore.update { it.copy(youtubeOAuthJson = "") }
                    coroutineScope.launch {
                        val remoteDeleted = UnifiedMediaCredentials.deleteYouTubeAuthFromMediaHub(configStore)
                        onMessage(if (remoteDeleted) "Signed out locally and on Media Hub" else "Signed out locally")
                    }
                },
            ),
        ),
    )

    val diagnosticsGroup = SettingsCardGroup(
        id = "video_updates_diagnostics",
        title = "Auto-Updates & Diagnostics",
        entries = listOf(
            SettingsEntry.Toggle(id = "video_runtime_auto_update", title = "Auto-Update Extractor Rules", summary = "Keep InnerTube client rules updated automatically", checked = video.runtimeConfigAutoUpdate) { v -> updateVideo { it.copy(runtimeConfigAutoUpdate = v) } },
            SettingsEntry.Toggle(id = "video_sidecar_fallback", title = "Server Sidecar Fallback", summary = "Fall back to Media Hub extractor if native fails", checked = video.serverSidecarFallback) { v -> updateVideo { it.copy(serverSidecarFallback = v) } },
            SettingsEntry.Action(
                id = "video_refresh_extractor",
                title = "Refresh Extractor Rules",
                summary = "Download latest extractor configuration from Media Hub",
                iconKey = "update",
                onClick = {
                    coroutineScope.launch {
                        val store = RuntimeExtractorConfigStore(File(context.applicationContext.filesDir, "video_extractor_config.json"))
                        val cur = configStore.current
                        val refreshed = store.refresh(
                            configUrl = video.runtimeConfigUrl,
                            mediaHubBaseUrl = cur.mediaHubUrl,
                            mediaHubToken = cur.mediaHubToken,
                        )
                        onMessage("Extractor rules ready (v${refreshed.version})")
                    }
                },
            ),
        ),
    )

    return listOf(enhancementsGroup, accountGroup, diagnosticsGroup)
}

private fun parseAuthStatusLabel(rawJson: String): String? {
    if (rawJson.isBlank()) return null
    return runCatching {
        val obj = JSONObject(rawJson)
        val hasToken = obj.optString("access_token").isNotBlank() || obj.optString("refresh_token").isNotBlank()
        if (!hasToken) return null
        val name = obj.optString("account_name").trim()
        val email = obj.optString("account_email").trim()
        when {
            name.isNotBlank() && email.isNotBlank() -> "$name ($email)"
            email.isNotBlank() -> email
            name.isNotBlank() -> name
            else -> "Signed in (OAuth token stored)"
        }
    }.getOrNull()
}
