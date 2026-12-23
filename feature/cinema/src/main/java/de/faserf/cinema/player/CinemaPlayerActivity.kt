package de.faserf.cinema.player

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import de.faserf.cinema.engine.AmbientLightingController
import de.faserf.cinema.engine.CinemaMpvEngine
import de.faserf.cinema.engine.CinemaPlaybackDiagnostics
import de.faserf.cinema.engine.CinemaPlaybackOutput
import de.faserf.cinema.engine.ShaderPresetManager
import de.faserf.cinema.engine.mpv.AudioChannels
import de.faserf.cinema.engine.mpv.Downmix
import de.faserf.cinema.engine.mpv.EngineState
import de.faserf.cinema.engine.mpv.LoadRequest
import de.faserf.cinema.engine.mpv.MpvVideoView
import de.faserf.cinema.engine.mpv.ShaderPreset as EngineShaderPreset
import de.faserf.cinema.engine.mpv.ShaderRenderer
import de.faserf.cinema.engine.mpv.SubtitleStyle
import de.faserf.cinema.engine.mpv.VideoLayout
import de.faserf.cinema.state.CinemaOfflineStore
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinema.state.CinemaSettingsStore
import de.faserf.cinema.state.CinemaVaultManager
import de.faserf.cast.model.CastItem
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.api.TrickplayManifest
import de.faserf.cinemaproto.settings.AudioChannelLimit
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.cinemaproto.settings.TrackMemoryEntry
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Isolated `:player` process video entrypoint powering Cinema playback, Live TV,
 * offline files, and `faserf-app://cinema/play` deep links.
 */
class CinemaPlayerActivity : ComponentActivity() {
    private lateinit var vaultManager: CinemaVaultManager
    private lateinit var settingsStore: CinemaSettingsStore
    private lateinit var offlineStore: CinemaOfflineStore
    private lateinit var coordinator: CinemaSessionCoordinator
    private lateinit var engine: CinemaMpvEngine
    private lateinit var mpvView: MpvVideoView
    private lateinit var playbackOutput: CinemaPlaybackOutput
    private lateinit var shaderManager: ShaderPresetManager
    private lateinit var ambientLighting: AmbientLightingController

    private val uiState = MutableStateFlow(CinemaPlayerUiState())
    private val dismissedSkipIds = mutableSetOf<String>()
    private var activeRequest: CinemaPlayerLaunchRequest? = null
    private var activeClient: MediaServerApiClient? = null
    private var activeMediaSourceId: String? = null
    private var activePlaySessionId: String? = null
    private var activeSeriesId: String? = null
    private var activeTrickplay: TrickplayManifest? = null
    private var isTvMode: Boolean = false
    private var progressJob: Job? = null
    private var sleepJob: Job? = null
    private var lastReportedPaused: Boolean = false

    private val externalPlayerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val posMs = result.data?.getIntExtra("position", -1)?.takeIf { it >= 0 }?.toLong()
            ?: result.data?.getLongExtra("position", -1L)?.takeIf { it >= 0L }
        if (posMs != null) {
            uiState.update { it.copy(positionMs = posMs) }
            reportPlayState(stopped = true)
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        vaultManager = CinemaVaultManager(this)
        settingsStore = CinemaSettingsStore(this)
        offlineStore = CinemaOfflineStore(this)
        coordinator = CinemaSessionCoordinator(this, vaultManager, settingsStore)
        isTvMode = DeviceModeHelper.isTvHardware(this)

        applyCutoutAndOrientation()
        initEngine()
        setContent {
            val state by uiState.collectAsState()
            Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                AndroidView(factory = { FrameLayout(it).apply { addView(mpvView) } }, modifier = Modifier.fillMaxSize())
                CinemaPlayerOverlayHost(
                    isTvMode = isTvMode,
                    state = state,
                    window = window,
                    callbacks = CinemaPlayerCallbacks(
                        onTogglePlayPause = ::togglePlayPause,
                        onSeekByMs = ::seekByMs,
                        onSeekToMs = ::seekToMs,
                        onScrubPreviewMs = ::updateScrubPreview,
                        onDismissSkip = ::dismissActiveSkip,
                        onExecuteSkip = ::executeActiveSkip,
                        onSelectAudio = { id -> engine.selectAudioTrack(id); persistTrackChoice(audioIdx = id.toInt()) },
                        onSelectSubtitle = { id -> engine.selectSubtitleTrack(id); persistTrackChoice(subIdx = id?.toInt()) },
                        onSelectSpeed = ::setSpeed,
                        onSelectShader = ::applyShader,
                        onToggleAmbientGlow = { ambientLighting.toggle().let { on -> uiState.update { it.copy(ambientGlowEnabled = on) } } },
                        onAdjustAudioOffset = ::adjustAudioOffset,
                        onSelectZoom = ::applyZoom,
                        onSetSleepTimer = ::startSleepTimer,
                        onEnterPip = ::tryEnterPip,
                        onToggleOsd = { uiState.update { it.copy(isOsdVisible = !it.isOsdVisible) } },
                        onCastCurrent = ::openCastHandoff,
                        onClose = ::exitPlayer,
                    ),
                )
            }
        }
        handleLaunchIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (settingsStore.current.autoPipOnLeave && !uiState.value.isPaused && uiState.value.error == null) {
            tryEnterPip()
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) ambientLighting.enterPictureInPicture() else ambientLighting.exitPictureInPicture()
        uiState.update { it.copy(isInPip = isInPictureInPictureMode, isOsdVisible = !isInPictureInPictureMode) }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isTvMode && event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { togglePlayPause(); return true }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seekByMs(settingsStore.current.seekForwardSeconds * 1000L); return true }
                KeyEvent.KEYCODE_MEDIA_REWIND -> { seekByMs(-settingsStore.current.seekBackwardSeconds * 1000L); return true }
                KeyEvent.KEYCODE_BACK -> {
                    if (uiState.value.isOsdVisible) uiState.update { it.copy(isOsdVisible = false) } else exitPlayer()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        progressJob?.cancel()
        sleepJob?.cancel()
        reportPlayState(stopped = true)
        playbackOutput.restore()
        engine.release()
        coordinator.close()
        super.onDestroy()
    }

    private fun initEngine() {
        val cfg = settingsStore.toEngineConfig()
        val s = settingsStore.current
        CinemaPlaybackDiagnostics.read(this)
        engine = CinemaMpvEngine(context = this, config = cfg, tv = isTvMode)
        mpvView = MpvVideoView(this)
        engine.attach(mpvView)
        playbackOutput = CinemaPlaybackOutput(
            context = this,
            engine = engine.mpv,
            window = { window },
            switching = { switching -> uiState.update { it.copy(isDisplaySwitching = switching) } },
        )
        shaderManager = ShaderPresetManager.forAndroid(this, ShaderRenderer.OPENGL_ES)
        ambientLighting = AmbientLightingController(
            engine = engine,
            shaderFiles = shaderManager.shaderFiles,
            persist = settingsStore::setAmbientLightingEnabled,
            scope = lifecycleScope,
        ).apply { saved = settingsStore.ambientLightingEnabled.value }

        val channels = when (s.audioChannelLimit) {
            AudioChannelLimit.AUTO -> AudioChannels.AUTO
            AudioChannelLimit.SURROUND_5_1 -> AudioChannels.SURROUND_51
            AudioChannelLimit.STEREO -> AudioChannels.STEREO
        }
        engine.setAudioChannels(channels, if (s.centerChannelBoostDb > 0.0) Downmix.CENTER_BOOST else Downmix.DEFAULT)
        engine.setAudioNormalization(s.downmixNormalize)
        engine.setSubtitleStyle(
            SubtitleStyle(
                fontSize = s.subtitleFontSize,
                textColor = s.subtitleTextColorHex,
                borderColor = s.subtitleBorderColorHex,
                backgroundColor = s.subtitleBackgroundColorHex,
                borderSize = s.subtitleBorderWidth,
                pos = s.subtitlePositionPercent,
                marginY = s.subtitleMarginVertical,
            ),
        )
        engine.setListener(::onEngineState)
    }

    private fun applyCutoutAndOrientation() {
        if (!isTvMode) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && settingsStore.current.extendIntoDisplayCutout) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun handleLaunchIntent(intent: Intent?) {
        val req = CinemaPlayerIntentBuilder.fromIntent(intent) ?: run {
            uiState.update { it.copy(isLoading = false, error = "Invalid playback request") }
            return
        }
        activeRequest = req
        dismissedSkipIds.clear()
        uiState.update {
            it.copy(title = req.title.orEmpty(), isLive = req.isLive, isLoading = true, error = null)
        }
        lifecycleScope.launch {
            try {
                if (!req.localFilePath.isNullOrBlank()) {
                    playLocalFile(req)
                } else {
                    playRemote(req)
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                FaserfLogger.e(TAG, "Failed to start Cinema playback", ex)
                uiState.update { it.copy(isLoading = false, error = ex.message ?: "Playback failed") }
            }
        }
    }

    private fun playLocalFile(req: CinemaPlayerLaunchRequest) {
        val path = req.localFilePath ?: return
        engine.load(LoadRequest(url = path, title = req.title, startSeconds = req.startMs / 1000.0))
        uiState.update { it.copy(isLoading = false, fileInfoSummary = "Offline file: $path") }
    }

    private suspend fun playRemote(req: CinemaPlayerLaunchRequest) {
        when (val outcome = CinemaPlayerMediaLoader.resolveRemote(req, vaultManager, settingsStore, playbackOutput, isTvMode)) {
            is RemoteLoadOutcome.LaunchExternal -> launchExternal(outcome.url, outcome.title, outcome.packageName)
            is RemoteLoadOutcome.LiveReady -> {
                activeClient = outcome.client
                engine.load(outcome.loadRequest)
                uiState.update { it.copy(isLoading = false, isLive = true, fileInfoSummary = "Live TV HLS") }
            }
            is RemoteLoadOutcome.ItemReady -> {
                activeClient = outcome.client
                activeMediaSourceId = outcome.mediaSourceId
                activePlaySessionId = outcome.playSessionId
                activeSeriesId = outcome.seriesId
                engine.load(outcome.loadRequest)
                uiState.update {
                    it.copy(
                        title = outcome.title,
                        subtitle = outcome.subtitle,
                        isLoading = false,
                        chapters = outcome.chapters,
                        segments = outcome.segments,
                        fileInfoSummary = outcome.fileInfoSummary,
                        activeShader = settingsStore.current.shaderPreset,
                    )
                }
                val itemId = req.itemId
                if (itemId != null) {
                    applyRememberedTracks(outcome.client.serverId, itemId, outcome.seriesId)
                    outcome.client.playback.reportPlaying(itemId, outcome.mediaSourceId, outcome.playSessionId, req.startMs, isPaused = false)
                }
                startProgressLoop()
            }
        }
    }

    private fun launchExternal(url: String, title: String, pkg: String) {
        val intent = CinemaPlayerIntentBuilder.openExternalPlayer(url, title, pkg.takeIf { it.isNotBlank() })
        externalPlayerLauncher.launch(intent)
    }

    private fun onEngineState(state: EngineState) {
        val posMs = (state.positionSeconds * 1000.0).toLong().coerceAtLeast(0L)
        val durMs = (state.durationSeconds * 1000.0).toLong().coerceAtLeast(0L)
        if (state.loaded) ambientLighting.onFirstFrame()
        val s = settingsStore.current
        val skip = CinemaPlayerStateLogic.activeSkipPrompt(
            positionMs = posMs,
            segments = uiState.value.segments,
            dismissedIds = dismissedSkipIds,
            introMode = s.skipIntroMode,
            creditsMode = s.skipCreditsMode,
        )
        if (CinemaPlayerStateLogic.shouldAutoSkipNow(skip) && skip != null) {
            dismissedSkipIds.add(skip.segment.id)
            seekToMs(skip.segment.endPositionMs)
        }
        if (state.paused != lastReportedPaused) {
            lastReportedPaused = state.paused
            reportPlayState(stopped = false)
        }
        uiState.update {
            it.copy(
                isPaused = state.paused,
                isBuffering = state.buffering,
                positionMs = posMs,
                durationMs = durMs,
                speed = state.speed,
                tracks = state.tracks,
                activeSkip = skip,
                error = state.error ?: it.error,
            )
        }
    }

    private fun togglePlayPause() = engine.setPaused(!uiState.value.isPaused)
    private fun seekByMs(deltaMs: Long) = seekToMs((uiState.value.positionMs + deltaMs).coerceAtLeast(0L))
    private fun seekToMs(positionMs: Long) = engine.seek(positionMs / 1000.0, exact = false)
    private fun dismissActiveSkip() { uiState.value.activeSkip?.let { dismissedSkipIds.add(it.segment.id) }; uiState.update { it.copy(activeSkip = null) } }
    private fun executeActiveSkip() { uiState.value.activeSkip?.let { dismissedSkipIds.add(it.segment.id); seekToMs(it.segment.endPositionMs) } }

    private fun updateScrubPreview(previewMs: Long?) {
        val base = activeClient?.config?.primaryBaseUrl
        val url = previewMs?.let { CinemaPlayerIntentBuilder.buildTrickplayUrl(base, activeTrickplay, it) }
        uiState.update { it.copy(scrubPreviewMs = previewMs, trickplayUrl = url) }
    }

    private fun setSpeed(speed: Double) {
        val clamped = CinemaPlayerStateLogic.clampSpeed(speed)
        engine.setSpeed(clamped)
        uiState.update { it.copy(speed = clamped) }
        persistTrackChoice(speed = clamped)
    }

    private fun applyShader(preset: ShaderPreset) {
        lifecycleScope.launch {
            val enginePreset = CinemaPlayerMediaLoader.toEngineShaderPreset(preset)
            if (enginePreset != EngineShaderPreset.Off) ambientLighting.offForShader()
            shaderManager.applyPreset(engine, enginePreset)
            uiState.update { it.copy(activeShader = preset) }
        }
    }

    private fun adjustAudioOffset(deltaMs: Int) {
        val next = uiState.value.audioOffsetMs + deltaMs
        engine.setAudioDelay(next / 1000.0)
        uiState.update { it.copy(audioOffsetMs = next) }
    }

    private fun applyZoom(percent: Int, preset: CinemaZoomPreset) {
        val clamped = CinemaPlayerStateLogic.clampZoomPercent(percent)
        engine.setVideoLayout(VideoLayout(mode = preset.layoutMode, zoom = CinemaPlayerStateLogic.zoomPercentToMpvZoom(clamped)))
        uiState.update { it.copy(zoomPercent = clamped, zoomPreset = preset) }
    }

    private fun startSleepTimer(minutes: Int?) {
        sleepJob?.cancel()
        if (minutes == null || minutes <= 0) { uiState.update { it.copy(sleepTimerRemainingMin = null) }; return }
        sleepJob = lifecycleScope.launch {
            var remaining = minutes
            while (remaining > 0) {
                uiState.update { it.copy(sleepTimerRemainingMin = remaining) }
                delay(60_000L)
                remaining--
            }
            engine.setPaused(true)
            uiState.update { it.copy(sleepTimerRemainingMin = null) }
        }
    }

    private fun openCastHandoff() {
        val peer = coordinator.castPeerRegistry.peers.value.firstOrNull() ?: return
        val server = activeClient?.config ?: return
        val req = activeRequest ?: return
        val castItem = if (req.isLive && !req.channelId.isNullOrBlank()) {
            CastItem.LiveTv(req.channelId, req.channelNumber)
        } else if (!req.itemId.isNullOrBlank()) {
            CastItem.Video(req.itemId, uiState.value.positionMs, mediaSourceId = activeMediaSourceId)
        } else {
            return
        }
        coordinator.castItemToPeer(peer, server, castItem).onSuccess { engine.setPaused(true) }
    }

    private fun applyRememberedTracks(serverId: String, itemId: String, seriesId: String?) {
        val remembered = settingsStore.resolveTrackSelection(serverId, itemId, seriesId) ?: return
        remembered.audioStreamIndex?.let { engine.selectAudioTrack(it.toLong()) }
        remembered.subtitleStreamIndex?.let { engine.selectSubtitleTrack(it.toLong()) }
        remembered.playbackSpeed?.let(::setSpeed)
    }

    private fun persistTrackChoice(audioIdx: Int? = null, subIdx: Int? = null, speed: Double? = null) {
        val serverId = activeClient?.serverId ?: return
        val itemId = activeRequest?.itemId ?: return
        val prev = settingsStore.resolveTrackSelection(serverId, itemId, activeSeriesId) ?: TrackMemoryEntry()
        settingsStore.rememberTrackSelection(
            serverId = serverId,
            itemId = itemId,
            seriesId = activeSeriesId,
            entry = prev.copy(
                audioStreamIndex = audioIdx ?: prev.audioStreamIndex,
                subtitleStreamIndex = subIdx ?: prev.subtitleStreamIndex,
                playbackSpeed = speed ?: prev.playbackSpeed,
                updatedAtEpochMs = System.currentTimeMillis(),
            ),
        )
    }

    private fun startProgressLoop() {
        progressJob?.cancel()
        progressJob = lifecycleScope.launch {
            while (true) {
                delay(10_000L)
                reportPlayState(stopped = false)
            }
        }
    }

    private fun reportPlayState(stopped: Boolean) {
        val client = activeClient ?: return
        val itemId = activeRequest?.itemId ?: return
        val mediaSourceId = activeMediaSourceId ?: itemId
        val posMs = uiState.value.positionMs
        val paused = uiState.value.isPaused
        lifecycleScope.launch {
            try {
                if (stopped) {
                    client.playback.reportStopped(itemId, mediaSourceId, activePlaySessionId, posMs)
                } else {
                    client.playback.reportProgress(itemId, mediaSourceId, activePlaySessionId, posMs, paused)
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                FaserfLogger.w(TAG, "Queued offline progress fallback for $itemId", ex)
                offlineStore.enqueueWatchedMutation(client.serverId, itemId, played = null, positionMs = posMs)
            }
        }
    }

    private fun tryEnterPip() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
            }.onFailure { FaserfLogger.w(TAG, "Unable to enter Picture-in-Picture", it) }
        }
    }

    private fun exitPlayer() {
        lifecycleScope.launch {
            reportPlayState(stopped = true)
            playbackOutput.restoreBeforeExit()
            finish()
        }
    }

    companion object {
        private const val TAG = "CinemaPlayerActivity"
    }
}
