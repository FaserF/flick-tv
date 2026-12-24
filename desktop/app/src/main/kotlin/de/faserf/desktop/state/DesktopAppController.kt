package de.faserf.desktop.state

import de.faserf.cast.handoff.UniversalHandoffPayload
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
import de.faserf.desktop.phonelink.DesktopPhoneLinkClient
import de.faserf.desktop.relay.DesktopMqttConfig
import de.faserf.desktop.relay.DesktopRelayClient
import de.faserf.desktop.secrets.desktopSecretStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import de.faserf.cinemaproto.settings.ShaderPreset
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
    val downloadQueue = DesktopDownloadQueue(downloads, http)
    val mpvHost = DesktopMpvHost.fromBundledLibrary()
    val trackMemory = settingsStore.loadTrackMemory()
    val pluginHost = DesktopPluginHost()
    val relayClient = DesktopRelayClient(http = http)
    internal val secretStore = desktopSecretStore()
    val okHttpClient: OkHttpClient get() = http
    @Volatile var onTrayNotification: ((String, String) -> Unit)? = null
    val phoneLink = DesktopPhoneLinkClient(
        http = http,
        hubUrlProvider = { _state.value.preferences.launcherAccountBaseUrl.ifBlank { _state.value.preferences.mediaHubBaseUrl } },
        hubTokenProvider = { getSecret("launcher_bearer_token") },
        secretGetter = { key -> getSecret(key) },
        secretSetter = { key, value ->
            scope.launch { runCatching { secretStore.put(key, value.toByteArray(Charsets.UTF_8)) } }
        },
        onToastNotify = { title, body -> onTrayNotification?.invoke(title, body) },
    )
    val hubApi = DesktopHubApiClient(
        http = http,
        baseUrlProvider = { _state.value.preferences.launcherAccountBaseUrl.ifBlank { _state.value.preferences.mediaHubBaseUrl } },
        tokenProvider = { getSecret("launcher_bearer_token") },
    )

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

    val cast: DesktopCastCoordinator = DesktopCastCoordinator(
        receiverName = initialPrefs.receiverName,
        onRemoteCommand = { handleIncomingCastCommandFull(it) },
    )
    val clipboardSync = createDesktopClipboardSync(scope, initialPrefs.receiverName, http)
    val universalHandoff = createDesktopUniversalHandoff(initialPrefs.receiverName, http)

    fun openHandoff(payload: UniversalHandoffPayload? = null) = universalHandoff.openModal(payload)

    fun start(initialDeepLink: String? = null) {
        pluginHost.initialize(initialPrefs, ::updatePreferences)
        cast.start()
        universalHandoff.start()
        clipboardSync.setEnabled(true)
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
        scope.launch { reconnectRelay() }
        scope.launch { pollPlaybackLoop() }
        if (initialPrefs.companionEnabled) startCompanionServer(initialPrefs)
        if (!initialDeepLink.isNullOrBlank()) handleDeepLink(initialDeepLink)
        refreshActiveServer()
    }

    suspend fun reconnectRelay() {
        val prefs = _state.value.preferences
        val mqttPw = getSecret("mqtt_password")
        val hubTok = getSecret("launcher_bearer_token")
        relayClient.connect(
            mqttConfig = DesktopMqttConfig(
                host = prefs.mqttHost,
                port = prefs.mqttPort,
                username = prefs.mqttUsername,
                password = mqttPw,
                useTls = prefs.mqttUseTls,
                topicPrefix = prefs.mqttTopicPrefix,
            ),
            hubUrl = prefs.launcherAccountBaseUrl.ifBlank { prefs.mediaHubBaseUrl },
            hubToken = hubTok,
        )
    }

    fun getSecret(key: String): String =
        runCatching { runBlocking { secretStore.get(key)?.toString(Charsets.UTF_8) } }.getOrNull().orEmpty()

    fun saveSecret(key: String, value: String) {
        scope.launch {
            runCatching {
                if (value.isBlank()) secretStore.delete(key) else secretStore.put(key, value.trim().toByteArray(Charsets.UTF_8))
            }.onFailure { err -> DesktopLog.w(TAG, err) { "Failed to persist secret '$key'" } }
        }
    }

    fun saveHaToken(token: String) = saveSecret("ha_access_token", token)

    fun refreshOmniDeskStatus() {
        scope.launch { _omnideskStatus.value = omnideskClient.fetchFullStatus() }
    }

    private suspend fun pollPlaybackLoop() {
        while (scope.isActive) {
            delay(1_000L)
            val current = _state.value.playback ?: continue
            if (current.paused) continue
            val pos = mpvHost.getProperty("time-pos")?.toDoubleOrNull()
                ?: (current.positionSeconds + 1.0)
            val posMs = (pos * 1000.0).toLong()
            val seg = DesktopMusicApi.findSkipTarget(posMs, _state.value.musicSkipSegments)
            if (seg != null) {
                val targetSec = seg.endMs / 1000.0
                mpvHost.seekAbsolute(targetSec)
                _state.update { it.copy(playback = current.copy(positionSeconds = targetSec), toast = "Skipped ${seg.category} segment") }
            } else {
                _state.update { it.copy(playback = current.copy(positionSeconds = pos)) }
            }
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

    fun toggleQuickSearch(visible: Boolean) {
        _state.update { it.copy(showQuickSearch = visible) }
    }

    fun removeFromQueue(track: DesktopMusicTrack) {
        _state.update { it.copy(musicQueue = it.musicQueue.filterNot { q -> q.id == track.id && q.provider == track.provider }) }
    }

    fun clearQueue() {
        _state.update { it.copy(musicQueue = emptyList()) }
    }

    fun cycleShaderPreset() {
        val all = ShaderPreset.entries
        val cur = _state.value.preferences.cinema.shaderPreset
        val next = all[(all.indexOf(cur) + 1) % all.size]
        updateCinemaSettings { it.copy(shaderPreset = next) }
        _state.update { s -> s.copy(playback = s.playback?.copy(shaderPreset = next)) }
    }

    fun toggleHdrOutput() {
        val cur = _state.value.preferences.cinema
        val nextEnabled = !(!cur.hdrToSdrToneMapping && cur.dolbyVisionEnabled)
        updateCinemaSettings { it.copy(dolbyVisionEnabled = nextEnabled, hdrToSdrToneMapping = !nextEnabled) }
        mpvHost.setHdrOutput(nextEnabled) {}
        _state.update { s -> s.copy(playback = s.playback?.copy(hdrActive = nextEnabled)) }
    }

    fun toggleAudioPassthrough() {
        val next = !_state.value.preferences.cinema.audioPassthroughEnabled
        updateCinemaSettings { it.copy(audioPassthroughEnabled = next) }
        mpvHost.setAudioPassthrough(next)
        _state.update { s -> s.copy(playback = s.playback?.copy(passthroughActive = next)) }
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

    fun playMusicTrack(track: DesktopMusicTrack, startSeconds: Double = 0.0) {
        val baseUrl = _state.value.preferences.mediaHubBaseUrl
        val url = musicApi.resolveStreamUrl(baseUrl, track)
        val queue = if (track in _state.value.musicQueue) _state.value.musicQueue else _state.value.musicQueue + track
        _state.update {
            it.copy(
                activeTrack = track,
                musicQueue = queue,
                playback = ActivePlaybackState(title = "${track.title} — ${track.artist}", streamUrl = url, positionSeconds = startSeconds),
            )
        }
        startMpvPlayback(url, "${track.title} — ${track.artist}", startSeconds = startSeconds)
        scope.launch {
            val lyrics = musicApi.fetchLyrics(baseUrl, track.title, track.artist, track.durationMs)
            val skips = musicApi.fetchSkipSegments(baseUrl, track.id, track.provider)
            _state.update { it.copy(musicLyrics = lyrics, musicSkipSegments = skips) }
        }
    }

    fun playVideo(
        title: String,
        streamUrl: String,
        startSeconds: Double = 0.0,
        tokenHeader: String? = null,
        audioStreamIndex: Int? = null,
        subtitleStreamIndex: Int? = null,
    ) {
        val cinema = _state.value.preferences.cinema
        _state.update {
            it.copy(
                musicSkipSegments = emptyList(),
                playback = ActivePlaybackState(
                    title = title,
                    streamUrl = streamUrl,
                    positionSeconds = startSeconds,
                    shaderPreset = cinema.shaderPreset,
                    passthroughActive = cinema.audioPassthroughEnabled,
                    hdrActive = !cinema.hdrToSdrToneMapping && cinema.dolbyVisionEnabled,
                ),
            )
        }
        startMpvPlayback(streamUrl, title, startSeconds, tokenHeader, audioStreamIndex, subtitleStreamIndex)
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
        phoneLink.close()
        relayClient.close()
        downloadQueue.close()
        roomAmbilight.close()
        omnideskSidecar.close()
        haLightClient.close()
        universalHandoff.close()
        clipboardSync.close()
        cast.close()
        mpvHost.close()
        scope.cancel()
    }

    private companion object {
        const val TAG = "DesktopAppController"
    }
}
