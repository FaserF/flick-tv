package de.faserf.desktop.state

import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.cast.model.CastItem
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.settings.CinemaSettings
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.ambilight.SpatialHaLightClient
import de.faserf.desktop.DesktopDownloads
import de.faserf.desktop.DesktopDiscordRpc
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.DesktopMpvHost
import de.faserf.desktop.windows.WindowsSmtcBridge
import de.faserf.desktop.ambilight.DesktopAmbilightConfig
import de.faserf.desktop.ambilight.DesktopAmbilightController
import de.faserf.desktop.ambilight.DesktopCaptureMode
import de.faserf.desktop.companion.DesktopCompanionServer
import de.faserf.desktop.companion.DesktopHaSyncClient
import de.faserf.desktop.omnidesk.OmniDeskClient
import de.faserf.desktop.omnidesk.OmniDeskSidecarManager
import de.faserf.desktop.omnidesk.OmniDeskStatus
import de.faserf.desktop.phonelink.DesktopPhoneLinkClient
import de.faserf.desktop.relay.DesktopMqttConfig
import de.faserf.desktop.relay.DesktopRelayClient
import de.faserf.desktop.secrets.launcherSecretStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.desktop.windows.DisplayRecovery
import de.faserf.desktop.windows.LauncherWindowsSupport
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
    internal val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scope get() = controllerScope
    val musicApi = DesktopMusicApi(http)
    val musicProApi = DesktopMusicProApi(http)
    val tvRemote = DesktopTvCompanionClient(http)
    val downloads = DesktopDownloads()
    val downloadQueue = DesktopDownloadQueue(downloads, http)
    val mpvHost = DesktopMpvHost.fromBundledLibrary()
    val discordRpc = DesktopDiscordRpc()
    @Volatile internal var activeVideoHwnd: Long = 0L
    val smtcBridge = WindowsSmtcBridge(
        onPlayPause = { togglePause() },
        onNext = { musicController.next() },
        onPrevious = { musicController.previous() },
        onStop = { stopPlayback() },
        onSeekMs = { ms -> seekAbsolute(ms / 1000.0) },
    )
    val musicController: DesktopMusicController by lazy { createSharedMusicController() }
    val trackMemory = settingsStore.loadTrackMemory()
    val pluginHost = DesktopPluginHost()
    val pwaLauncher = DesktopPwaLauncher()
    val switchCraft = DesktopSwitchCraftController(
        http = http,
        hubBaseUrlProvider = { _state.value.preferences.launcherAccountBaseUrl.ifBlank { _state.value.preferences.mediaHubBaseUrl } },
        hubTokenProvider = { getSecret("launcher_bearer_token") },
    )
    val nexScore = DesktopNexScoreController(
        http = http,
        hubBaseUrlProvider = { _state.value.preferences.launcherAccountBaseUrl.ifBlank { _state.value.preferences.mediaHubBaseUrl } },
        hubTokenProvider = { getSecret("launcher_bearer_token") },
    )
    val relayClient = DesktopRelayClient(
        http = http,
        onSwitchCraftRelay = { action, payload -> switchCraft.handleRelayAction(action, payload) },
    )
    internal val secretStore = launcherSecretStore()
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
    val updateManager: de.faserf.desktop.updates.DesktopUpdateManager by lazy {
        de.faserf.desktop.updates.DesktopUpdateManager(
            scope = scope,
            http = http,
            preferencesProvider = { _state.value.preferences },
            onUpdatePreferences = { block -> updatePreferences(block) },
            isPlaybackActive = { _state.value.playback != null || musicController.state.value.isPlaying },
            onNotifyToast = { title, body -> onTrayNotification?.invoke(title, body) },
        )
    }
    val videoController: DesktopVideoController by lazy { createVideoController(http, scope) }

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
    val haSyncClient = DesktopHaSyncClient(
        http = http,
        onConnectedChanged = { connected -> companionServer?.nativeHaConnected = connected },
        onNotifyCommand = { payload ->
            val title = payload.optString("title").ifBlank { "Home Assistant" }
            val body = payload.optString("message").ifBlank { payload.optString("body") }
            if (title.isNotBlank() || body.isNotBlank()) {
                onTrayNotification?.invoke(title, body)
            }
        },
    )

    internal val _state = MutableStateFlow(DesktopUiState(preferences = initialPrefs, vault = initialVault))
    val state: StateFlow<DesktopUiState> = _state.asStateFlow()

    val cast: DesktopCastCoordinator = DesktopCastCoordinator(
        receiverName = initialPrefs.receiverName,
        onRemoteCommand = { handleIncomingCastCommandFull(it) },
    )
    val clipboardSync = createDesktopClipboardSync(scope, initialPrefs.receiverName, http)
    val universalHandoff = createDesktopUniversalHandoff(initialPrefs.receiverName, http)
    val sharedSessionHost: DesktopSharedSessionHost by lazy {
        DesktopSharedSessionHost(
            hostDeviceId = initialPrefs.receiverName.lowercase().replace(Regex("[^a-z0-9]+"), "-"),
            hostName = initialPrefs.receiverName,
            baseUrlProvider = { _state.value.preferences.mediaHubBaseUrl },
            tokenProvider = { getSecret("launcher_bearer_token") },
        )
    }
    val deviceMeshBridge: DesktopDeviceMeshBridge by lazy {
        DesktopDeviceMeshBridge(
            localDeviceId = initialPrefs.receiverName.lowercase().replace(Regex("[^a-z0-9]+"), "-"),
            musicController = musicController,
            onNavigateRoute = { navigate(it) },
            onPlayVideo = { title, url, startSec -> playVideo(title, url, startSec) },
            onApplyClipboard = { text, src -> clipboardSync.applyRemoteText(text, src) },
            onJoinTogether = { roomId, kind, itemId, startMs ->
                universalHandoff.handleIncomingTogetherJoin(roomId, kind, itemId, startMs)
            },
            onToast = { msg -> _state.update { it.copy(toast = msg) } },
        )
    }
    val deviceMeshManager: de.faserf.mesh.DeviceMeshSessionManager by lazy {
        val localId = initialPrefs.receiverName.lowercase().replace(Regex("[^a-z0-9]+"), "-")
        val hybrid = de.faserf.mesh.HybridDeviceMeshTransport(
            primaryWs = haSyncClient,
            companionUrlLookup = { targetId -> deviceMeshManager.companionUrlFor(targetId) },
            companionTokenLookup = { getSecret("ha_access_token") },
        )
        de.faserf.mesh.DeviceMeshSessionManager(
            localDeviceId = localId,
            localDeviceName = initialPrefs.receiverName,
            localPlatform = de.faserf.mesh.MeshPlatform.WINDOWS_DESKTOP,
            transport = hybrid,
            scope = scope,
        )
    }

    fun openHandoff(payload: UniversalHandoffPayload? = null) = universalHandoff.openModal(payload)

    fun start(initialDeepLink: String? = null) {
        pluginHost.initialize(initialPrefs, ::updatePreferences)
        cast.start()
        universalHandoff.start()
        haSyncClient.onIncomingConnectCommand = { cmd -> deviceMeshBridge.executeConnectCommand(cmd) }
        haSyncClient.onIncomingHandoff = { env -> deviceMeshBridge.executeIncomingHandoff(env) }
        haSyncClient.onIncomingPullRequest = { requester -> deviceMeshBridge.buildPullEnvelope(requester) }
        scope.launch {
            musicController.state.collect { _ ->
                deviceMeshBridge.currentActivity()?.let { act ->
                    deviceMeshManager.reportLocalActivity(act)
                }
            }
        }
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
        if (initialPrefs.omnideskEnabled && pluginHost.isPluginActive("omnidesk-peripherals")) {
            scope.launch {
                omnideskSidecar.ensureStarted()
                refreshOmniDeskStatus()
            }
        }
        scope.launch { reconnectRelay() }
        scope.launch { pollPlaybackLoopImpl() }
        if (initialPrefs.companionEnabled) startCompanionServer(initialPrefs)
        val haSecret = getSecret("ha_device_secret")
        val haTok = getSecret("ha_access_token")
        if (initialPrefs.haUrl.isNotBlank() && haTok.isNotBlank() && haSecret.isNotBlank()) {
            val devId = "windows-${initialPrefs.receiverName.lowercase().replace(Regex("[^a-z0-9]+"), "-")}"
            haSyncClient.connect(initialPrefs.haUrl, haTok, devId, haSecret)
        }
        if (!initialDeepLink.isNullOrBlank()) handleDeepLink(initialDeepLink)
        refreshActiveServer()
        updateManager.start()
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

    fun dispatchOmniDeskCommand(action: String, params: JSONObject): JSONObject =
        executeOmniDeskCommand(action, params)

    private fun startCompanionServer(prefs: DesktopPreferences) {
        companionServer = createCompanionServer(prefs).apply {
            onMeshActivity = { deviceMeshBridge.currentActivity()?.toJson() }
            onMeshConnectCommand = { json ->
                deviceMeshBridge.executeConnectCommand(de.faserf.mesh.MeshConnectCommand.fromJson(json)).toJson()
            }
            onMeshHandoff = { json ->
                deviceMeshBridge.executeIncomingHandoff(de.faserf.mesh.MeshHandoffEnvelope.fromJson(json)).toJson()
            }
            onMeshFileDrop = { json ->
                val env = de.faserf.mesh.MeshHandoffEnvelope.fromJson(json).copy(
                    kind = de.faserf.mesh.MeshHandoffKind.SHARED_FILE,
                )
                deviceMeshBridge.executeIncomingHandoff(env).toJson()
            }
        }.startSafely()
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

    fun playMusicTrack(track: DesktopMusicTrack, startSeconds: Double = 0.0) =
        playMusicTrackImpl(track, startSeconds)

    fun playVideo(
        title: String,
        streamUrl: String,
        startSeconds: Double = 0.0,
        tokenHeader: String? = null,
        audioStreamIndex: Int? = null,
        subtitleStreamIndex: Int? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        playbackSpeed: Double = 1.0,
        preservePitch: Boolean = true,
        audioLanguage: String? = null,
        statsForNerds: Boolean = false,
        sponsorSegments: List<DesktopSponsorSegment> = emptyList(),
        audioStreamUrl: String? = null,
        mediaItemId: String? = null,
        videoId: String? = null,
        qualityPreset: String = "original",
        audioOnly: Boolean = false,
    ) = playVideoImpl(
        title, streamUrl, startSeconds, tokenHeader, audioStreamIndex, subtitleStreamIndex, extraHeaders,
        playbackSpeed, preservePitch, audioLanguage, statsForNerds, sponsorSegments, audioStreamUrl,
        mediaItemId, videoId, qualityPreset, audioOnly,
    )

    fun castCurrentMusicQueue() = castCurrentMusicQueueImpl()

    fun castVideoItem(itemId: String, startMs: Long = 0L) = castVideoItemImpl(itemId, startMs)

    fun togglePause() {
        val current = _state.value.playback ?: return
        val next = !current.paused
        mpvHost.setPaused(next)
        val updated = current.copy(paused = next)
        _state.update { it.copy(playback = updated) }
        musicController.syncExternalPlayback(null, next, updated.positionSeconds, updated.durationSeconds)
        publishPresenceAndSmtc(updated)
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
        publishPresenceAndSmtc(null)
        if (System.getProperty("os.name").startsWith("Windows")) {
            DisplayRecovery.recover(LauncherWindowsSupport.RecoveryBackend)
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

    fun handleDeepLink(raw: String) = handleDeepLinkImpl(raw)

    fun clearToast() = _state.update { it.copy(toast = null) }

    override fun close() {
        updateManager.applyStagedUpdateOnExitIfPending()
        updateManager.close()
        discordRpc.close()
        smtcBridge.clear()
        haSyncClient.disconnect()
        companionServer?.stop()
        phoneLink.close()
        nexScore.close()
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
