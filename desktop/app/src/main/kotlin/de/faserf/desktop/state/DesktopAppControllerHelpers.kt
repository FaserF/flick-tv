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
) {
    try {
        if (!mpvHost.isInitialized) {
            mpvHost.initialize(extraOptions = mapOf("title" to title))
        }
        mpvHost.setAudioPassthrough(_state.value.preferences.cinema.audioPassthroughEnabled)
        if (!tokenHeader.isNullOrBlank()) {
            mpvHost.setProperty("http-header-fields", "X-Emby-Token: $tokenHeader")
        }
        audioStreamIndex?.let { mpvHost.setProperty("aid", it.toString()) }
        subtitleStreamIndex?.let { mpvHost.setProperty("sid", if (it < 0) "no" else it.toString()) }
        mpvHost.loadMedia(url, startSeconds = startSeconds)
    } catch (e: RuntimeException) {
        DesktopLog.w(TAG, e) { "libmpv unavailable; keeping overlay state only" }
        _state.update { state ->
            state.copy(playback = state.playback?.copy(statusMessage = "libmpv not loaded: ${e.message}"))
        }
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
