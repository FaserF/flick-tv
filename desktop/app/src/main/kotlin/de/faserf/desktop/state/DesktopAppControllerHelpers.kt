package de.faserf.desktop.state

import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastItem
import de.faserf.cast.model.CastServerAccess
import de.faserf.cast.model.CastServerKind
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import de.faserf.cinemaproto.vault.MediaServerVault
import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.flow.update
import java.net.URLEncoder

private const val TAG = "DesktopAppController"

enum class DesktopRoute(val label: String) {
    CINEMA("Cinema"),
    MUSIC("Music"),
    PHONE_LINK("Phone Link"),
    STREAMING("Streaming"),
    MESSAGING("Messages"),
    GOOGLE_HOME("Google Home"),
    STORE("Store"),
    AGENTS("Agents"),
    HERMES_CHAT("Hermes Chat"),
    OMNIDESK("Lights & PC"),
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
    val shaderPreset: ShaderPreset = ShaderPreset.NONE,
    val passthroughActive: Boolean = false,
    val hdrActive: Boolean = false,
    val statusMessage: String = "",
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

internal fun DesktopAppController.startMpvPlayback(url: String, title: String, startSeconds: Double = 0.0, tokenHeader: String? = null) {
    try {
        if (!mpvHost.isInitialized) {
            mpvHost.initialize(extraOptions = mapOf("title" to title))
        }
        mpvHost.setAudioPassthrough(_state.value.preferences.cinema.audioPassthroughEnabled)
        if (!tokenHeader.isNullOrBlank()) {
            mpvHost.setProperty("http-header-fields", "X-Emby-Token: $tokenHeader")
        }
        mpvHost.loadMedia(url, startSeconds = startSeconds)
    } catch (e: RuntimeException) {
        DesktopLog.w(TAG, e) { "libmpv unavailable; keeping overlay state only" }
        _state.update { state ->
            state.copy(playback = state.playback?.copy(statusMessage = "libmpv not loaded: ${e.message}"))
        }
    }
}

internal suspend fun DesktopAppController.handleIncomingCastCommand(command: CastCommand) {
    when (command) {
        CastCommand.Play -> _state.value.playback?.let { if (it.paused) togglePause() }
        CastCommand.Pause -> _state.value.playback?.let { if (!it.paused) togglePause() }
        CastCommand.Stop -> stopPlayback()
        is CastCommand.Seek -> mpvHost.seekAbsolute(command.positionMs / 1000.0)
        is CastCommand.SetVolume -> mpvHost.setVolume((command.volume * 100.0).coerceIn(0.0, 200.0))
        is CastCommand.Load -> when (val item = command.item) {
            is CastItem.Video -> {
                val base = command.access.baseUrls.firstOrNull().orEmpty().trimEnd('/')
                val tok = command.access.token
                playVideo("Cast Video ${item.itemId}", "$base/Videos/${item.itemId}/stream?static=true&api_key=$tok", item.startMs / 1000.0)
            }
            is CastItem.LiveTv -> {
                val base = command.access.baseUrls.firstOrNull().orEmpty().trimEnd('/')
                val tok = command.access.token
                playVideo("Live TV ${item.channelId}", "$base/Videos/${item.channelId}/master.m3u8?api_key=$tok")
            }
            is CastItem.MusicQueue -> _state.update { it.copy(route = DesktopRoute.MUSIC, toast = "Received cast queue (${item.trackIds.size} tracks)") }
            is CastItem.YouTubeVideo -> playVideo(item.title ?: "YouTube ${item.videoId}", "https://www.youtube.com/watch?v=${item.videoId}", item.startMs / 1000.0)
        }
        else -> Unit
    }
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
