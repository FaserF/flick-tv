// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastServerAccess
import de.faserf.cast.model.CastServerKind
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import de.faserf.cinemaproto.vault.MediaServerVault
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.DiscordPresenceActivity
import de.faserf.desktop.DiscordPresenceKind
import de.faserf.desktop.MpvChapterInfo
import de.faserf.desktop.MpvTrackInfo
import de.faserf.desktop.windows.SmtcMetadata
import de.faserf.desktop.windows.SmtcPlaybackStatus
import kotlinx.coroutines.flow.update
import java.net.URLEncoder

private const val TAG = "DesktopAppController"

enum class DesktopRoute(val label: String) {
    CINEMA("Cinema"),
    MUSIC("Music"),
    VIDEO("Video"),
    PHONE_LINK("Phone Link"),
    STREAMING("Streaming"),
    MESSAGING("Messages"),
    GOOGLE_HOME("Google Home"),
    ROUTINES("Routines"),
    STORE("Store"),
    AGENTS("Agents"),
    HERMES_CHAT("Hermes Chat"),
    OMNIDESK("Lights & PC"),
    SWITCHCRAFT("SwitchCraft"),
    NEXSCORE("NexScore"),
    TV_REMOTE("TV Remote"),
    HUB("Hub"),
    SETTINGS("Settings"),
}

data class ActivePlaybackState(
    val title: String,
    val streamUrl: String,
    val paused: Boolean = false,
    val volume: Double = 100.0,
    val muted: Boolean = false,
    val positionSeconds: Double = 0.0,
    val durationSeconds: Double = 0.0,
    val speed: Double = 1.0,
    val isAudioOnly: Boolean = false,
    val pipMode: Boolean = false,
    val statsVisible: Boolean = false,
    val statsSummary: String = "",
    val shaderPreset: ShaderPreset = ShaderPreset.NONE,
    val passthroughActive: Boolean = false,
    val hdrActive: Boolean = false,
    val deinterlace: Boolean = false,
    val statusMessage: String = "",
    val audioDelaySec: Double = 0.0,
    val subDelaySec: Double = 0.0,
    val selectedAudioTrackId: Int? = null,
    val selectedSubTrackId: Int? = null,
    val secondarySubTrackId: Int? = null,
    val audioTracks: List<MpvTrackInfo> = emptyList(),
    val subtitleTracks: List<MpvTrackInfo> = emptyList(),
    val chapters: List<MpvChapterInfo> = emptyList(),
    val abLoopStartSec: Double? = null,
    val abLoopEndSec: Double? = null,
    val sleepTimerMinutes: Int = 0,
    val sleepTimerEndEpochMs: Long? = null,
    val qualityPreset: String = "original",
    val mediaItemId: String? = null,
    val videoId: String? = null,
    val audioStreamUrl: String? = null,
    val nextEpisodeTitle: String? = null,
    val nextEpisodeCountdownSec: Int? = null,
    val introSkipTargetSec: Double? = null,
    val trickplayPreviewUrl: String? = null,
    val mpvConfDraft: String = "",
    val videoSponsorSegments: List<DesktopSponsorSegment> = emptyList(),
)

data class DesktopUiState(
    val route: DesktopRoute = DesktopRoute.CINEMA,
    val preferences: DesktopPreferences = DesktopPreferences(),
    val vault: MediaServerVault = MediaServerVault(),
    val cinemaItems: List<MediaItem> = emptyList(),
    val musicTracks: List<DesktopMusicTrack> = emptyList(),
    val musicQueue: List<DesktopMusicTrack> = emptyList(),
    val activeTrack: DesktopMusicTrack? = null,
    val musicLyrics: List<DesktopLyricsLine> = emptyList(),
    val musicSkipSegments: List<DesktopSkipSegment> = emptyList(),
    val selectedMusicProvider: DesktopMusicProvider = DesktopMusicProvider.ALL,
    val searchQuery: String = "",
    val playback: ActivePlaybackState? = null,
    val showCastSheet: Boolean = false,
    val showQuickSearch: Boolean = false,
    val toast: String? = null,
    val isLoading: Boolean = false,
    val activeVirtualAppId: String? = null,
    val virtualAppStateJson: String? = null,
)

/**
 * Builds an authenticated Jellyfin/Emby video stream URL carrying `api_key` and `X-Emby-Token` compatibility query params.
 */
fun buildAuthenticatedStreamUrl(server: MediaServerConfig, itemId: String): String {
    val base = server.primaryBaseUrl.trim().trimEnd('/')
    val tok = server.token?.takeIf { it.isNotBlank() } ?: return "$base/Videos/$itemId/stream"
    val encoded = URLEncoder.encode(tok, Charsets.UTF_8)
    val device = URLEncoder.encode(server.deviceId, Charsets.UTF_8)
    return "$base/Videos/$itemId/stream?static=true&api_key=$encoded&X-Emby-Token=$encoded&DeviceId=$device"
}

internal fun DesktopAppController.startMpvPlayback(
    url: String,
    title: String,
    startSeconds: Double = 0.0,
    tokenHeader: String? = null,
    audioStreamIndex: Int? = null,
    subtitleStreamIndex: Int? = null,
    extraHeaders: Map<String, String> = emptyMap(),
    playbackSpeed: Double = 1.0,
    preservePitch: Boolean = true,
    audioLanguage: String? = null,
    statsForNerds: Boolean = false,
    audioStreamUrl: String? = null,
    audioOnly: Boolean = false,
) {
    try {
        val desiredHwnd = if (audioOnly) 0L else activeVideoHwnd
        if (mpvHost.isInitialized && (mpvHost.audioOnlyMode != audioOnly || (!audioOnly && desiredHwnd != 0L && mpvHost.attachedHwnd != desiredHwnd))) {
            mpvHost.close()
        }
        if (!mpvHost.isInitialized) {
            val fontsDir = java.nio.file.Paths.get(System.getProperty("user.home", "."), ".faserf", "fonts")
                .takeIf { java.nio.file.Files.isDirectory(it) }
            mpvHost.initialize(
                hwnd = desiredHwnd,
                subtitleFontsDir = fontsDir,
                extraOptions = mapOf("title" to title),
                audioOnly = audioOnly,
            )
        }
        mpvHost.setAudioPassthrough(_state.value.preferences.cinema.audioPassthroughEnabled)
        val headers = buildList {
            if (!tokenHeader.isNullOrBlank()) add("X-Emby-Token: $tokenHeader")
            extraHeaders.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) add("$k: $v") }
        }
        if (headers.isNotEmpty()) mpvHost.setProperty("http-header-fields", headers.joinToString(","))
        mpvHost.setSpeed(playbackSpeed)
        mpvHost.setProperty("audio-pitch-correction", if (preservePitch) "yes" else "no")
        if (!audioLanguage.isNullOrBlank()) mpvHost.setProperty("alang", audioLanguage)
        if (statsForNerds) mpvHost.setProperty("osd-level", "3")
        audioStreamIndex?.let { mpvHost.setAudioTrack(it) }
        subtitleStreamIndex?.let { mpvHost.setSubtitleTrack(if (it < 0) null else it) }
        mpvHost.loadMedia(url, startSeconds = startSeconds, audioUrl = audioStreamUrl)
    } catch (e: RuntimeException) {
        DesktopLog.w(TAG, e) { "libmpv unavailable; keeping overlay state only" }
        _state.update { state ->
            state.copy(playback = state.playback?.copy(statusMessage = "libmpv not loaded: ${e.message}"))
        }
    }
}

internal fun DesktopAppController.publishPresenceAndSmtc(playback: ActivePlaybackState?) {
    if (playback == null) {
        discordRpc.clearActivity()
        smtcBridge.clear()
        return
    }
    val kind = when {
        playback.isAudioOnly -> DiscordPresenceKind.MUSIC
        !playback.videoId.isNullOrBlank() -> DiscordPresenceKind.VIDEO
        else -> DiscordPresenceKind.CINEMA
    }
    val subtitle = when {
        playback.isAudioOnly -> _state.value.activeTrack?.artist.orEmpty()
        !playback.videoId.isNullOrBlank() -> videoController.state.value.activeVideo?.channelName.orEmpty()
        else -> _state.value.vault.activeServer?.name.orEmpty()
    }
    discordRpc.updateActivity(
        DiscordPresenceActivity(
            kind = kind,
            title = playback.title,
            subtitle = subtitle,
            paused = playback.paused,
            positionSeconds = playback.positionSeconds,
            durationSeconds = playback.durationSeconds,
        ),
    )
    smtcBridge.publish(
        SmtcMetadata(
            title = playback.title,
            artist = subtitle,
            status = if (playback.paused) SmtcPlaybackStatus.PAUSED else SmtcPlaybackStatus.PLAYING,
            positionMs = (playback.positionSeconds * 1000.0).toLong(),
            durationMs = (playback.durationSeconds * 1000.0).toLong(),
            mediaType = if (playback.isAudioOnly) "music" else "video",
        ),
    )
}

internal fun DesktopAppController.handleDeepLinkImpl(raw: String) {
    val trimmed = raw.trim()
    val storeTarget = parseStoreDeepLink(trimmed)
    if (storeTarget != null) {
        val (tab, slug) = storeTarget
        if (!slug.isNullOrBlank()) pluginHost.selectPlugin(slug)
        else if (!tab.isNullOrBlank()) pluginHost.selectTab(tab)
        navigate(DesktopRoute.STORE)
        return
    }
    val parsed = de.faserf.cinemaproto.settings.FaserfDeepLinks.parse(trimmed)
    if (parsed != null) {
        when (parsed) {
            is de.faserf.cinemaproto.settings.FaserfDeepLink.CinemaOpen,
            is de.faserf.cinemaproto.settings.FaserfDeepLink.CinemaPlay,
            is de.faserf.cinemaproto.settings.FaserfDeepLink.CinemaLive,
            -> navigate(DesktopRoute.CINEMA)
            is de.faserf.cinemaproto.settings.FaserfDeepLink.MusicOpen,
            is de.faserf.cinemaproto.settings.FaserfDeepLink.MusicPlay,
            -> navigate(DesktopRoute.MUSIC)
            is de.faserf.cinemaproto.settings.FaserfDeepLink.Store -> {
                parsed.tab?.takeIf { it.isNotBlank() }?.let(pluginHost::selectTab)
                navigate(DesktopRoute.STORE)
            }
            is de.faserf.cinemaproto.settings.FaserfDeepLink.VideoPlay -> {
                navigate(DesktopRoute.VIDEO)
                videoController.playItem(
                    DesktopVideoItem(parsed.videoId, parsed.videoId, "YouTube ${parsed.videoId}"),
                    startSeconds = parsed.startMs / 1000.0,
                )
            }
        }
        return
    }
    val lower = trimmed.lowercase()
    when {
        lower.startsWith("faserf-app://tv_remote") || lower.startsWith("faserf-app://remote") -> navigate(DesktopRoute.TV_REMOTE)
        lower.startsWith("faserf-app://nexscore") -> navigate(DesktopRoute.NEXSCORE)
        lower.startsWith("faserf-app://routines") || lower.startsWith("faserf-app://routine_studio") -> navigate(DesktopRoute.ROUTINES)
        lower.startsWith("faserf-app://video") -> navigate(DesktopRoute.VIDEO)
        lower.startsWith("faserf-app://settings") -> navigate(DesktopRoute.SETTINGS)
        else -> navigate(DesktopRoute.HUB)
    }
}

internal fun parseStoreDeepLink(raw: String): Pair<String?, String?>? {
    val uri = runCatching { java.net.URI(raw) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase().orEmpty()
    if (scheme != "faserf-app" && scheme != "smarthome-launcher") return null
    val host = uri.host?.lowercase().orEmpty()
    if (host !in setOf("store", "plugins", "plugin_store")) return null
    val segs = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
    val params = uri.rawQuery.orEmpty().split('&').mapNotNull { part ->
        val eq = part.indexOf('=')
        if (eq <= 0) null
        else part.substring(0, eq).lowercase() to java.net.URLDecoder.decode(part.substring(eq + 1), "UTF-8")
    }.toMap()
    val slug = params["plugin"]?.takeIf { it.isNotBlank() }
        ?: params["slug"]?.takeIf { it.isNotBlank() }
        ?: when {
            segs.firstOrNull()?.lowercase() in setOf("plugin", "plugins") -> segs.getOrNull(1)
            host == "plugins" && segs.isNotEmpty() && segs[0].lowercase() !in setOf("official", "audio", "github", "studio") -> segs[0]
            else -> null
        }
    val tab = when {
        slug != null -> "official"
        segs.firstOrNull()?.lowercase() in setOf("audio", "audio_extensions") -> "audio"
        else -> params["tab"] ?: segs.firstOrNull()
    }
    return tab to slug
}

internal fun DesktopAppController.createVideoController(
    http: okhttp3.OkHttpClient,
    scope: kotlinx.coroutines.CoroutineScope,
): DesktopVideoController = DesktopVideoController(
    http = http,
    scope = scope,
    baseUrlProvider = { _state.value.preferences.launcherAccountBaseUrl.ifBlank { _state.value.preferences.mediaHubBaseUrl } },
    tokenProvider = { getSecret("launcher_bearer_token") },
    onPlayResolved = { title, url, startSec, headers, speed, pitch, lang, stats, segs, audioUrl, videoId, audioOnly ->
        playVideo(
            title = title,
            streamUrl = url,
            startSeconds = startSec,
            extraHeaders = headers,
            playbackSpeed = speed,
            preservePitch = pitch,
            audioLanguage = lang,
            statsForNerds = stats,
            sponsorSegments = segs,
            audioStreamUrl = audioUrl,
            videoId = videoId,
            audioOnly = audioOnly,
        )
    },
    onSeekSeconds = { target ->
        mpvHost.seekAbsolute(target)
        _state.update { s -> s.copy(playback = s.playback?.copy(positionSeconds = target)) }
    },
    onToast = { msg -> _state.update { it.copy(toast = msg) } },
)

internal fun DesktopAppController.stepPlaybackSponsorCheck(current: ActivePlaybackState, pos: Double) {
    val posMs = (pos * 1000.0).toLong()
    val seg = DesktopMusicApi.findSkipTarget(posMs, _state.value.musicSkipSegments)
    val sbEval = if (current.videoSponsorSegments.isNotEmpty()) {
        evaluateSponsorAction(current.videoSponsorSegments, pos, videoController.state.value.settings.sponsorPolicy)
    } else {
        null
    }
    if (sbEval != null && sbEval.action == DesktopSponsorBlockDefaults.ACTION_AUTO_SKIP) {
        val targetSec = sbEval.segment.endSec
        mpvHost.seekAbsolute(targetSec)
        videoController.setSponsorNotice("Auto-skipped ${sbEval.segment.category}")
        _state.update { it.copy(playback = current.copy(positionSeconds = targetSec, introSkipTargetSec = null), toast = "Skipped ${sbEval.segment.category} segment") }
    } else if (seg != null) {
        val targetSec = seg.endMs / 1000.0
        mpvHost.seekAbsolute(targetSec)
        _state.update { it.copy(playback = current.copy(positionSeconds = targetSec, introSkipTargetSec = null), toast = "Skipped ${seg.category} segment") }
    } else {
        val skipTarget = sbEval?.segment?.endSec
        if (sbEval != null) videoController.setSponsorNotice("${sbEval.segment.category} (${sbEval.action})")
        else if (videoController.state.value.activeSponsorNotice.isNotEmpty()) videoController.setSponsorNotice("")
        _state.update { it.copy(playback = current.copy(positionSeconds = pos, introSkipTargetSec = skipTarget)) }
    }
}

internal suspend fun DesktopAppController.handleIncomingCastCommand(command: CastCommand) {
    handleIncomingCastCommandFull(command)
}

internal fun MediaServerConfig.toCastServerAccess(): CastServerAccess? {
    val tok = token ?: return null
    return CastServerAccess(
        kind = if (kind == MediaServerKind.EMBY) CastServerKind.EMBY else CastServerKind.JELLYFIN,
        serverId = id,
        name = name,
        baseUrls = normalizedBaseUrls,
        token = tok,
        userId = userId.orEmpty(),
        userName = userName.orEmpty(),
        deviceId = deviceId,
    )
}
