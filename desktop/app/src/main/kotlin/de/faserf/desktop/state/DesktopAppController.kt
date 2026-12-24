package de.faserf.desktop.state

import de.faserf.cast.model.CastItem
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.settings.CinemaSettings
import de.faserf.cinemaproto.settings.FaserfDeepLink
import de.faserf.cinemaproto.settings.FaserfDeepLinks
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.ambilight.SpatialHaLightClient
import de.faserf.desktop.DesktopDownloads
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.DesktopMpvHost
import de.faserf.desktop.ambilight.DesktopAmbilightConfig
import de.faserf.desktop.ambilight.DesktopAmbilightController
import de.faserf.desktop.ambilight.DesktopCaptureMode
import de.faserf.desktop.companion.DesktopCompanionServer
import de.faserf.desktop.omnidesk.OmniDeskClient
import de.faserf.desktop.omnidesk.OmniDeskSidecarManager
import de.faserf.desktop.omnidesk.OmniDeskStatus
import de.faserf.desktop.secrets.desktopSecretStore
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import de.faserf.desktop.windows.DisplayRecovery
import de.faserf.desktop.windows.RegistryRecoveryBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.Closeable

/** Unified state coordinator for the Smart Home Launcher Compose Desktop Super-App. */
class DesktopAppController(
    private val settingsStore: DesktopSettingsStore = DesktopSettingsStore(),
    private val http: OkHttpClient = OkHttpClient(),
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val musicApi = DesktopMusicApi(http)
    val tvRemote = DesktopTvCompanionClient(http)
    val downloads = DesktopDownloads()
    val mpvHost = DesktopMpvHost.fromBundledLibrary()
    val trackMemory = settingsStore.loadTrackMemory()
    val pluginHost = DesktopPluginHost()
    private val secretStore = desktopSecretStore()

    private val initialPrefs = settingsStore.loadPreferences()
    private val initialVault = settingsStore.loadVault()

    val haLightClient = SpatialHaLightClient(
        authProvider = {
            val url = _state.value.preferences.haUrl
            val tok = runCatching { runBlocking { secretStore.get("ha_access_token")?.toString(Charsets.UTF_8) } }.getOrNull().orEmpty()
            if (url.isNotBlank() && tok.isNotBlank()) url to tok else null
        },
        http = http,
        onWarn = { msg -> DesktopLog.w(TAG) { msg } },
    )
    val omnideskSidecar = OmniDeskSidecarManager(port = initialPrefs.omnideskPort)
    val omnideskClient = OmniDeskClient(
        baseUrlProvider = { "http://127.0.0.1:${_state.value.preferences.omnideskPort}" },
        tokenProvider = { runCatching { runBlocking { secretStore.get("omnidesk_api_token")?.toString(Charsets.UTF_8) } }.getOrNull().orEmpty() },
        http = http,
    )
    val roomAmbilight = DesktopAmbilightController(
        haClient = haLightClient,
        isMediaPlaying = { _state.value.playback?.paused == false },
    )
    private val _omnideskStatus = MutableStateFlow(OmniDeskStatus())
    val omnideskStatus: StateFlow<OmniDeskStatus> = _omnideskStatus.asStateFlow()
    private var companionServer: DesktopCompanionServer? = null

    internal val _state = MutableStateFlow(DesktopUiState(preferences = initialPrefs, vault = initialVault))
    val state: StateFlow<DesktopUiState> = _state.asStateFlow()

    val cast = DesktopCastCoordinator(
        receiverName = initialPrefs.receiverName,
        onRemoteCommand = { handleIncomingCastCommand(it) },
    )

    fun start(initialDeepLink: String? = null) {
        pluginHost.initialize(initialPrefs, ::updatePreferences)
        cast.start()
        roomAmbilight.updateConfig(
            DesktopAmbilightConfig(
                enabled = false,
                roomProfile = initialPrefs.lightingRoomProfile,
                lampsJson = initialPrefs.lightingLampsJson,
                monitorIndex = initialPrefs.lightingMonitorIndex,
                captureMode = DesktopCaptureMode.fromId(initialPrefs.lightingCaptureMode),
                dynamicBrightness = initialPrefs.lightingDynamicBrightness,
                nightMaxBrightness = initialPrefs.lightingNightMaxBrightness,
                autoTurnOnDark = initialPrefs.lightingAutoTurnOnDark,
            ),
        )
        scope.launch {
            omnideskSidecar.ensureStarted()
            refreshOmniDeskStatus()
        }
        if (initialPrefs.companionEnabled) startCompanionServer(initialPrefs)
        if (!initialDeepLink.isNullOrBlank()) handleDeepLink(initialDeepLink)
        refreshActiveServer()
    }

    fun refreshOmniDeskStatus() {
        scope.launch { _omnideskStatus.value = omnideskClient.fetchFullStatus() }
    }

    fun saveHaToken(token: String) {
        scope.launch {
            runCatching { secretStore.put("ha_access_token", token.trim().toByteArray(Charsets.UTF_8)) }
                .onFailure { err -> DesktopLog.w(TAG, err) { "Failed to persist HA token" } }
        }
    }

    fun dispatchOmniDeskCommand(action: String, params: JSONObject): JSONObject =
        executeOmniDeskCommand(action, params)

    private fun startCompanionServer(prefs: DesktopPreferences) {
        companionServer = createCompanionServer(prefs).startSafely()
    }

    fun navigate(route: DesktopRoute) {
        _state.update { it.copy(route = route) }
    }

    fun toggleCastSheet(visible: Boolean) {
        _state.update { it.copy(showCastSheet = visible) }
    }

    fun toggleForceTvMode() {
        updatePreferences { it.copy(forceTvMode = !it.forceTvMode) }
    }

    fun updateCinemaSettings(transform: (CinemaSettings) -> CinemaSettings) {
        updatePreferences { prefs -> prefs.copy(cinema = transform(prefs.cinema).normalized()) }
    }

    fun updatePreferences(transform: (DesktopPreferences) -> DesktopPreferences) {
        val next = transform(_state.value.preferences)
        settingsStore.savePreferences(next)
        _state.update { it.copy(preferences = next) }
    }

    fun addOrUpdateServer(config: MediaServerConfig, setActive: Boolean = true) {
        val nextVault = _state.value.vault.upsert(config, setActive = setActive)
        settingsStore.saveVault(nextVault)
        _state.update { it.copy(vault = nextVault, toast = "Saved server '${config.name}'") }
        if (setActive) refreshActiveServer()
    }

    fun selectActiveServer(serverId: String) {
        val nextVault = _state.value.vault.withActiveServer(serverId)
        settingsStore.saveVault(nextVault)
        _state.update { it.copy(vault = nextVault) }
        refreshActiveServer()
    }

    fun refreshActiveServer() {
        val server = _state.value.vault.activeServer ?: return
        if (!server.isAuthenticated) return
        scope.launch {
            _state.update { it.copy(isLoading = true) }
            try {
                val client = MediaServerApiClient(server, http)
                val items = client.browse.getContinueWatching(limit = 24)
                _state.update { it.copy(cinemaItems = items, isLoading = false) }
            } catch (e: Exception) {
                DesktopLog.w(TAG, e) { "Could not refresh server '${server.name}'" }
                _state.update { it.copy(isLoading = false, toast = "Server refresh failed: ${e.message}") }
            }
        }
    }

    fun searchMusic(query: String, provider: DesktopMusicProvider = _state.value.selectedMusicProvider) {
        _state.update { it.copy(searchQuery = query, selectedMusicProvider = provider) }
        val baseUrl = _state.value.preferences.mediaHubBaseUrl
        if (baseUrl.isBlank()) return
        scope.launch {
            try {
                val tracks = musicApi.search(baseUrl, query, provider)
                _state.update { it.copy(musicTracks = tracks) }
            } catch (e: Exception) {
                DesktopLog.w(TAG, e) { "Native music search failed" }
                _state.update { it.copy(toast = "Music search failed: ${e.message}") }
            }
        }
    }

    fun selectMusicProvider(provider: DesktopMusicProvider) {
        _state.update { it.copy(selectedMusicProvider = provider) }
        val query = _state.value.searchQuery
        if (query.isNotBlank()) searchMusic(query, provider)
    }

    fun playMusicTrack(track: DesktopMusicTrack) {
        val baseUrl = _state.value.preferences.mediaHubBaseUrl
        val url = musicApi.resolveStreamUrl(baseUrl, track)
        val queue = if (track in _state.value.musicQueue) _state.value.musicQueue else _state.value.musicQueue + track
        _state.update {
            it.copy(
                activeTrack = track,
                musicQueue = queue,
                playback = ActivePlaybackState(title = "${track.title} — ${track.artist}", streamUrl = url),
            )
        }
        startMpvPlayback(url, "${track.title} — ${track.artist}")
        scope.launch {
            val lyrics = musicApi.fetchLyrics(baseUrl, track.title, track.artist, track.durationMs)
            _state.update { it.copy(musicLyrics = lyrics) }
        }
    }

    fun playVideo(title: String, streamUrl: String, startSeconds: Double = 0.0) {
        val cinema = _state.value.preferences.cinema
        _state.update {
            it.copy(
                playback = ActivePlaybackState(
                    title = title,
                    streamUrl = streamUrl,
                    shaderPreset = cinema.shaderPreset,
                    passthroughActive = cinema.audioPassthroughEnabled,
                    hdrActive = !cinema.hdrToSdrToneMapping && cinema.dolbyVisionEnabled,
                ),
            )
        }
        startMpvPlayback(streamUrl, title, startSeconds)
    }

    fun castCurrentMusicQueue() {
        val server = _state.value.vault.activeServer ?: run {
            _state.update { it.copy(toast = "Configure a media server before casting") }
            return
        }
        val queue = _state.value.musicQueue.ifEmpty { listOfNotNull(_state.value.activeTrack) }
        if (queue.isEmpty()) {
            _state.update { it.copy(toast = "Music queue is empty") }
            return
        }
        val access = server.toCastServerAccess() ?: return
        cast.castItem(
            item = CastItem.MusicQueue(trackIds = queue.map { it.id }, startIndex = 0, title = "Desktop Queue"),
            serverAccess = access,
        )
        _state.update { it.copy(toast = "Cast music queue (${queue.size} tracks)") }
    }

    fun castVideoItem(itemId: String, startMs: Long = 0L) {
        val server = _state.value.vault.activeServer ?: return
        val access = server.toCastServerAccess() ?: return
        cast.castItem(CastItem.Video(itemId = itemId, startMs = startMs), access)
        _state.update { it.copy(toast = "Casting video $itemId") }
    }

    fun togglePause() {
        val current = _state.value.playback ?: return
        val next = !current.paused
        mpvHost.setPaused(next)
        _state.update { it.copy(playback = current.copy(paused = next)) }
        cast.publishLocalSnapshot(current.title, (current.positionSeconds * 1000).toLong(), 0L, next)
    }

    fun seekBy(deltaSeconds: Double) {
        val current = _state.value.playback ?: return
        val target = (current.positionSeconds + deltaSeconds).coerceAtLeast(0.0)
        mpvHost.seekAbsolute(target)
        _state.update { it.copy(playback = current.copy(positionSeconds = target)) }
    }

    fun adjustVolume(delta: Double) {
        val current = _state.value.playback ?: return
        val maxVol = _state.value.preferences.cinema.maxVolumePercent.toDouble()
        val next = (current.volume + delta).coerceIn(0.0, maxVol)
        mpvHost.setVolume(next)
        _state.update { it.copy(playback = current.copy(volume = next)) }
    }

    fun toggleMute() {
        val current = _state.value.playback ?: return
        val next = !current.muted
        mpvHost.setProperty("mute", if (next) "yes" else "no")
        _state.update { it.copy(playback = current.copy(muted = next)) }
    }

    fun stopPlayback() {
        mpvHost.close()
        _state.update { it.copy(playback = null) }
        if (System.getProperty("os.name").startsWith("Windows")) {
            DisplayRecovery.recover(RegistryRecoveryBackend)
        }
    }

    fun sendRemoteKey(keyCode: String) {
        val prefs = _state.value.preferences
        if (prefs.tvCompanionHost.isBlank()) {
            _state.update { it.copy(toast = "Set TV host in Settings or TV Remote") }
            return
        }
        scope.launch {
            val ok = tvRemote.sendKey(prefs.tvCompanionHost, prefs.tvCompanionPort, keyCode)
            if (!ok) _state.update { it.copy(toast = "TV unreachable at ${prefs.tvCompanionHost}:${prefs.tvCompanionPort}") }
        }
    }

    fun sendRemoteText(text: String) {
        val prefs = _state.value.preferences
        if (prefs.tvCompanionHost.isBlank()) {
            _state.update { it.copy(toast = "Set TV host in Settings or TV Remote") }
            return
        }
        scope.launch {
            val ok = tvRemote.sendText(prefs.tvCompanionHost, prefs.tvCompanionPort, text)
            if (!ok) _state.update { it.copy(toast = "TV unreachable at ${prefs.tvCompanionHost}:${prefs.tvCompanionPort}") }
        }
    }

    fun handleDeepLink(raw: String) {
        val parsed = FaserfDeepLinks.parse(raw)
        if (parsed != null) {
            when (parsed) {
                is FaserfDeepLink.CinemaOpen,
                is FaserfDeepLink.CinemaPlay,
                is FaserfDeepLink.CinemaLive,
                -> navigate(DesktopRoute.CINEMA)
                is FaserfDeepLink.MusicOpen,
                is FaserfDeepLink.MusicPlay,
                -> navigate(DesktopRoute.MUSIC)
                is FaserfDeepLink.Store -> {
                    parsed.tab?.takeIf { it.isNotBlank() }?.let(pluginHost::selectTab)
                    navigate(DesktopRoute.SETTINGS)
                }
                is FaserfDeepLink.VideoPlay -> playVideo(
                    title = "YouTube ${parsed.videoId}",
                    streamUrl = "https://www.youtube.com/watch?v=${parsed.videoId}",
                    startSeconds = parsed.startMs / 1000.0,
                )
            }
            return
        }
        val lower = raw.trim().lowercase()
        when {
            lower.startsWith("faserf-app://tv_remote") || lower.startsWith("faserf-app://remote") -> navigate(DesktopRoute.TV_REMOTE)
            lower.startsWith("faserf-app://settings") -> navigate(DesktopRoute.SETTINGS)
            else -> navigate(DesktopRoute.HUB)
        }
    }

    fun clearToast() = _state.update { it.copy(toast = null) }

    override fun close() {
        companionServer?.stop()
        roomAmbilight.close()
        omnideskSidecar.close()
        haLightClient.close()
        cast.close()
        mpvHost.close()
        scope.cancel()
    }

    private companion object {
        const val TAG = "DesktopAppController"
    }
}
