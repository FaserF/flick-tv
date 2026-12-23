package de.faserf.mediahub.controller

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import de.faserf.common.EcosystemConfigStore
import de.faserf.designsystem.lyrics.LyricLine
import de.faserf.designsystem.motion.DrawInvalidationSignal
import de.faserf.designsystem.motion.PlaybackProgressClock
import de.faserf.designsystem.palette.FaserfArtworkPalette
import de.faserf.mediacore.cache.LibraryMutationOutbox
import de.faserf.mediacore.cache.MutationKind
import de.faserf.mediacore.cache.OutboxMutation
import de.faserf.mediacore.cache.PredictiveCachePlanner
import de.faserf.mediacore.engine.BiquadFilterMath
import de.faserf.mediacore.engine.DualDeckStateMachine
import de.faserf.mediacore.engine.EqBand
import de.faserf.mediacore.engine.EqPreset
import de.faserf.mediacore.engine.TransitionEngine
import de.faserf.mediacore.engine.TransitionStyle
import de.faserf.mediacore.queue.QueueDragMath
import de.faserf.mediacore.resolvers.SponsorBlockSegment
import de.faserf.mediacore.resolvers.WaterfallStreamResolver
import de.faserf.mediacore.sync.DriftCorrection
import de.faserf.mediacore.sync.MediaHubApi
import de.faserf.mediacore.sync.PlaybackSocket
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediacore.sync.TogetherAndPassSync
import de.faserf.mediahub.service.FaserfMediaLibraryService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class PlayerVisualMode { AUDIO, VIDEO, CANVAS }

data class NativePlayerUiState(
    val track: PlaybackTrack? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val queue: List<PlaybackTrack> = emptyList(),
    val lyrics: List<LyricLine> = emptyList(),
    val palette: FaserfArtworkPalette = FaserfArtworkPalette.Default,
    val visualMode: PlayerVisualMode = PlayerVisualMode.AUDIO,
    val outputMode: PlaybackOutputMode = PlaybackOutputMode.LOCAL_MEDIA3,
    val transitionStyle: TransitionStyle = TransitionStyle.SMART,
    val eqPreset: EqPreset = BiquadFilterMath.flat10Band(),
    val playbackSpeed: Float = 1.0f,
    val playbackPitch: Float = 1.0f,
    val skipSilence: Boolean = false,
    val sleepTimerMinutes: Int = 0,
    val shuffle: Boolean = false,
    val repeatMode: String = "off",
    val codecBadge: String = "FLAC 24-bit",
    val togetherRoomCode: String = "",
    val sponsorSegments: List<SponsorBlockSegment> = emptyList(),
    val homeShelves: List<MediaShelf> = emptyList(),
    val libraryTracks: List<PlaybackTrack> = emptyList(),
    val searchResults: List<PlaybackTrack> = emptyList(),
    val extensions: List<MediaExtensionInfo> = emptyList(),
    val togetherRooms: List<TogetherRoomInfo> = emptyList(),
    val castDevices: List<CastDeviceInfo> = emptyList(),
    val isLoadingCatalog: Boolean = false,
    val catalogError: String = "",
    val statusMessage: String = "",
)

/**
 * App-scoped unified playback orchestrator binding Media3 `MediaController`
 * (`FaserfMediaLibraryService`), `/api/ws/playback`, `MediaHubApi`, and persisted settings.
 */
class FaserfPlaybackController(
    context: Context,
    private val configStore: EcosystemConfigStore,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val progressClock = PlaybackProgressClock()
    val drawSignal = DrawInvalidationSignal()
    val deckStateMachine = DualDeckStateMachine()
    val cachePlanner = PredictiveCachePlanner()
    val outbox = LibraryMutationOutbox()

    val api = MediaHubApi(
        baseUrlProvider = { configStore.current.mediaHubUrl },
        tokenProvider = { configStore.current.mediaHubToken },
    )
    val socket = PlaybackSocket(
        baseUrlProvider = { configStore.current.mediaHubUrl },
        tokenProvider = { configStore.current.mediaHubToken },
    )

    private val _uiState = MutableStateFlow(NativePlayerUiState())
    val uiState: StateFlow<NativePlayerUiState> = _uiState.asStateFlow()
    private var mediaController: MediaController? = null
    private var pendingMove: QueueDragMath.PendingMove? = null

    init {
        val cfg = configStore.current
        val style = runCatching { TransitionStyle.valueOf(cfg.audioTransitionStyle) }.getOrDefault(TransitionStyle.SMART)
        val output = PlaybackOutputMode.fromKey(cfg.playbackOutputMode)
        val preset = EQ_PRESETS.firstOrNull { it.name.equals(cfg.eqPresetName, ignoreCase = true) } ?: BiquadFilterMath.flat10Band()
        deckStateMachine.config = deckStateMachine.config.copy(
            transitionStyle = style,
            crossfadeSeconds = cfg.crossfadeSeconds,
            gaplessEnabled = cfg.gaplessPreload,
            normalizeLufs = cfg.normalizeVolume,
            playbackSpeed = cfg.playbackSpeed,
            playbackPitch = cfg.playbackPitch,
            skipSilenceEnabled = cfg.skipSilence,
        )
        _uiState.value = _uiState.value.copy(
            transitionStyle = style,
            eqPreset = preset,
            outputMode = output,
            playbackSpeed = cfg.playbackSpeed,
            playbackPitch = cfg.playbackPitch,
            skipSilence = cfg.skipSilence,
            shuffle = cfg.shuffleEnabled,
            repeatMode = cfg.repeatMode,
        )
        bindMediaControllerAsync()
        scope.launch {
            socket.state.collect { snap ->
                val track = snap.track ?: _uiState.value.track
                progressClock.update(snap.positionMs, snap.durationMs, snap.isPlaying, _uiState.value.playbackSpeed)
                val (reconciledIds, nextPending) = QueueDragMath.reconcile(
                    snap.queue.map { it.id },
                    pendingMove,
                    System.currentTimeMillis(),
                )
                pendingMove = nextPending
                val byId = (snap.queue + _uiState.value.queue).associateBy { it.id }
                _uiState.value = _uiState.value.copy(
                    track = track,
                    isPlaying = snap.isPlaying,
                    positionMs = snap.positionMs,
                    durationMs = snap.durationMs,
                    queue = reconciledIds.mapNotNull { byId[it] }.ifEmpty { snap.queue },
                    shuffle = snap.shuffle,
                    repeatMode = snap.repeat,
                )
                drawSignal.invalidate()
            }
        }
    }

    private fun bindMediaControllerAsync() = runCatching {
        val token = SessionToken(appContext, ComponentName(appContext, FaserfMediaLibraryService::class.java))
        val future = MediaController.Builder(appContext, token).buildAsync()
        future.addListener({
            runCatching {
                val ctrl = future.get()
                mediaController = ctrl
                ctrl.playbackParameters = PlaybackParameters(_uiState.value.playbackSpeed, _uiState.value.playbackPitch)
                ctrl.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (_uiState.value.outputMode == PlaybackOutputMode.LOCAL_MEDIA3) {
                            val pos = ctrl.currentPosition.coerceAtLeast(0L)
                            val dur = ctrl.duration.takeIf { it > 0L } ?: _uiState.value.durationMs
                            progressClock.update(pos, dur, isPlaying, _uiState.value.playbackSpeed)
                            _uiState.value = _uiState.value.copy(isPlaying = isPlaying, positionMs = pos, durationMs = dur)
                            drawSignal.invalidate()
                        }
                    }
                })
            }
        }, ContextCompat.getMainExecutor(appContext))
    }

    fun playTrack(track: PlaybackTrack, queue: List<PlaybackTrack> = _uiState.value.queue) {
        progressClock.update(0L, track.durationMs, true, _uiState.value.playbackSpeed)
        _uiState.value = _uiState.value.copy(
            track = track,
            isPlaying = true,
            positionMs = 0L,
            durationMs = track.durationMs,
            queue = queue.ifEmpty { listOf(track) },
        )
        drawSignal.invalidate()
        scope.launch {
            if (_uiState.value.outputMode == PlaybackOutputMode.LOCAL_MEDIA3 && configStore.current.mediaHubConfigured) {
                val resolved = api.resolveStream(JSONObject().put("track_id", track.id).put("title", track.title).put("artist", track.artist))
                val url = runCatching { JSONObject(resolved.body).optString("stream_url") }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: api.audioStreamUrl(track.id)
                mediaController?.let { mc ->
                    mc.setMediaItem(
                        MediaItem.Builder()
                            .setMediaId(track.id)
                            .setUri(url)
                            .setMediaMetadata(
                                MediaMetadata.Builder()
                                    .setTitle(track.title)
                                    .setArtist(track.artist)
                                    .setArtworkUri(track.artworkUrl.takeIf { it.isNotBlank() }?.let(Uri::parse))
                                    .build(),
                            ).build(),
                    )
                    mc.playbackParameters = PlaybackParameters(_uiState.value.playbackSpeed, _uiState.value.playbackPitch)
                    mc.prepare()
                    mc.play()
                }
            }
            socket.sendCommand(JSONObject().put("action", "play").put("track_id", track.id))
        }
    }

    fun togglePlayPause() {
        val next = !_uiState.value.isPlaying
        val pos = mediaController?.currentPosition?.takeIf { _uiState.value.outputMode == PlaybackOutputMode.LOCAL_MEDIA3 }
            ?: progressClock.currentPositionMs()
        progressClock.update(pos, _uiState.value.durationMs, next, _uiState.value.playbackSpeed)
        _uiState.value = _uiState.value.copy(isPlaying = next, positionMs = pos)
        drawSignal.invalidate()
        if (_uiState.value.outputMode == PlaybackOutputMode.LOCAL_MEDIA3) {
            if (next) mediaController?.play() else mediaController?.pause()
        }
        scope.launch { socket.sendCommand(JSONObject().put("action", if (next) "play" else "pause")) }
    }

    fun seekToFraction(fraction: Float) = seekToMs((fraction.coerceIn(0f, 1f) * _uiState.value.durationMs.coerceAtLeast(1L)).toLong())

    fun seekToMs(positionMs: Long) {
        val clamped = positionMs.coerceIn(0L, _uiState.value.durationMs.coerceAtLeast(0L))
        val target = if (configStore.current.sponsorBlockEnabled) {
            WaterfallStreamResolver.findSkipTargetMs(clamped, _uiState.value.sponsorSegments) ?: clamped
        } else clamped
        progressClock.update(target, _uiState.value.durationMs, _uiState.value.isPlaying, _uiState.value.playbackSpeed)
        _uiState.value = _uiState.value.copy(positionMs = target)
        drawSignal.invalidate()
        if (_uiState.value.outputMode == PlaybackOutputMode.LOCAL_MEDIA3) mediaController?.seekTo(target)
        scope.launch { socket.sendCommand(JSONObject().put("action", "seek").put("position_ms", target)) }
    }

    fun skipNext() = skipBy(1)
    fun skipPrevious() = skipBy(-1)

    private fun skipBy(delta: Int) {
        val list = _uiState.value.queue
        if (list.isEmpty()) return
        val idx = list.indexOfFirst { it.id == _uiState.value.track?.id }.takeIf { it >= 0 } ?: 0
        val nextIdx = ((idx + delta) % list.size + list.size) % list.size
        playTrack(list[nextIdx], list)
    }

    fun toggleShuffle() {
        val next = !_uiState.value.shuffle
        configStore.update { it.copy(shuffleEnabled = next) }
        _uiState.value = _uiState.value.copy(shuffle = next)
        mediaController?.shuffleModeEnabled = next
        scope.launch { socket.sendCommand(JSONObject().put("action", "shuffle").put("enabled", next)) }
    }

    fun cycleRepeatMode() {
        val next = MediaHubCatalogParser.nextRepeatMode(_uiState.value.repeatMode)
        configStore.update { it.copy(repeatMode = next) }
        _uiState.value = _uiState.value.copy(repeatMode = next)
        mediaController?.repeatMode = when (next) {
            "all" -> Player.REPEAT_MODE_ALL
            "one" -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        scope.launch { socket.sendCommand(JSONObject().put("action", "repeat").put("mode", next)) }
    }

    fun setOutputMode(mode: PlaybackOutputMode) {
        configStore.update { it.copy(playbackOutputMode = mode.key) }
        _uiState.value = _uiState.value.copy(outputMode = mode, statusMessage = "Output: ${mode.label}")
        if (mode == PlaybackOutputMode.SERVER_REMOTE) mediaController?.pause()
    }

    fun reorderQueue(fromIndex: Int, toIndex: Int) {
        val cur = _uiState.value.queue
        if (fromIndex !in cur.indices || toIndex !in cur.indices) return
        val ids = QueueDragMath.moveItem(cur.map { it.id }, fromIndex, toIndex)
        pendingMove = QueueDragMath.PendingMove(ids, createdAtMs = System.currentTimeMillis())
        val byId = cur.associateBy { it.id }
        _uiState.value = _uiState.value.copy(queue = ids.mapNotNull { byId[it] })
        outbox.enqueue(OutboxMutation(kind = MutationKind.QUEUE_SAVE, payloadJson = JSONObject().put("ids", ids).toString(), timestampMs = System.currentTimeMillis()))
        scope.launch { api.syncOutbox(outbox.toBatchRequestJson()) }
    }

    fun setVisualMode(mode: PlayerVisualMode) { _uiState.value = _uiState.value.copy(visualMode = mode) }

    fun setTransitionStyle(style: TransitionStyle) {
        deckStateMachine.config = deckStateMachine.config.copy(transitionStyle = style)
        configStore.update { it.copy(audioTransitionStyle = style.name) }
        _uiState.value = _uiState.value.copy(transitionStyle = style)
    }

    fun setEqPreset(preset: EqPreset) {
        configStore.update { it.copy(eqPresetName = preset.name) }
        _uiState.value = _uiState.value.copy(eqPreset = preset, statusMessage = "EQ: ${preset.name}")
    }

    fun setSpeedAndPitch(speed: Float, pitch: Float) {
        val s = speed.coerceIn(0.5f, 2.0f)
        val p = pitch.coerceIn(0.5f, 2.0f)
        deckStateMachine.config = deckStateMachine.config.copy(playbackSpeed = s, playbackPitch = p)
        configStore.update { it.copy(playbackSpeed = s, playbackPitch = p) }
        mediaController?.playbackParameters = PlaybackParameters(s, p)
        _uiState.value = _uiState.value.copy(playbackSpeed = s, playbackPitch = p)
    }

    fun setSleepTimerMinutes(minutes: Int) {
        val endMs = if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else null
        deckStateMachine.config = deckStateMachine.config.copy(sleepTimerEndEpochMs = endMs)
        _uiState.value = _uiState.value.copy(sleepTimerMinutes = minutes.coerceAtLeast(0))
    }

    fun setSkipSilence(enabled: Boolean) {
        deckStateMachine.config = deckStateMachine.config.copy(skipSilenceEnabled = enabled)
        configStore.update { it.copy(skipSilence = enabled) }
        _uiState.value = _uiState.value.copy(skipSilence = enabled)
    }

    fun refreshHomeAndLibrary() {
        if (!configStore.current.mediaHubConfigured) {
            _uiState.value = _uiState.value.copy(catalogError = "Media Hub URL not configured.")
            return
        }
        _uiState.value = _uiState.value.copy(isLoadingCatalog = true, catalogError = "")
        scope.launch {
            val homeRes = api.home()
            val libRes = api.library()
            val shelves = if (homeRes.ok) MediaHubCatalogParser.parseHomeShelves(homeRes.body) else emptyList()
            val lib = if (libRes.ok) MediaHubCatalogParser.parseLibraryTracks(libRes.body) else emptyList()
            val err = if (!homeRes.ok && !libRes.ok) "Could not reach Media Hub (HTTP ${homeRes.code})." else ""
            _uiState.value = _uiState.value.copy(
                homeShelves = shelves,
                libraryTracks = lib,
                isLoadingCatalog = false,
                catalogError = err,
            )
        }
    }

    fun searchCatalog(query: String) {
        if (query.isBlank()) {
            _uiState.value = _uiState.value.copy(searchResults = emptyList())
            return
        }
        scope.launch {
            _uiState.value = _uiState.value.copy(isLoadingCatalog = true, catalogError = "")
            val res = api.search(query)
            _uiState.value = _uiState.value.copy(
                searchResults = if (res.ok) MediaHubCatalogParser.parseSearchTracks(res.body) else emptyList(),
                isLoadingCatalog = false,
                catalogError = if (res.ok) "" else "Search failed (HTTP ${res.code}).",
            )
        }
    }

    fun refreshExtensions() {
        scope.launch {
            val res = api.extensions()
            if (res.ok) _uiState.value = _uiState.value.copy(extensions = MediaHubCatalogParser.parseExtensions(res.body), catalogError = "")
            else _uiState.value = _uiState.value.copy(catalogError = "Plugins require Media Hub admin token (HTTP ${res.code}).")
        }
    }

    fun toggleExtension(extId: String, enabled: Boolean) {
        scope.launch {
            val res = api.toggleExtension(extId, enabled)
            if (res.ok) refreshExtensions()
            else _uiState.value = _uiState.value.copy(statusMessage = "Plugin toggle failed (HTTP ${res.code}).")
        }
    }

    fun updateAllExtensions() {
        scope.launch {
            val res = api.updateAllExtensions()
            _uiState.value = _uiState.value.copy(statusMessage = if (res.ok) "All plugins updated." else "Plugin update failed.")
            if (res.ok) refreshExtensions()
        }
    }

    fun refreshTogetherRooms() {
        scope.launch {
            val res = api.togetherRooms()
            if (res.ok) _uiState.value = _uiState.value.copy(togetherRooms = MediaHubCatalogParser.parseTogetherRooms(res.body))
        }
    }

    fun createTogetherRoom(name: String) {
        scope.launch {
            val res = api.createTogetherRoom(name.ifBlank { "Living Room" })
            if (res.ok) {
                val code = runCatching { JSONObject(res.body).optString("code") }.getOrNull().orEmpty()
                _uiState.value = _uiState.value.copy(togetherRoomCode = code, statusMessage = "Room created: $code")
                refreshTogetherRooms()
            }
        }
    }

    fun joinTogetherRoom(roomId: String) {
        scope.launch {
            val res = api.joinTogetherRoom(roomId)
            if (res.ok) _uiState.value = _uiState.value.copy(togetherRoomCode = roomId, statusMessage = "Joined room $roomId")
        }
    }

    fun refreshCastDevices() {
        scope.launch {
            val res = api.castDevices()
            if (res.ok) _uiState.value = _uiState.value.copy(castDevices = MediaHubCatalogParser.parseCastDevices(res.body))
        }
    }

    fun castToDevice(deviceId: String) {
        val trackId = _uiState.value.track?.id ?: return
        scope.launch {
            val res = api.castPlay(JSONObject().put("device_id", deviceId).put("track_id", trackId))
            if (res.ok) setOutputMode(PlaybackOutputMode.SERVER_REMOTE)
        }
    }

    fun sendHandoff(targetDevice: String, onResult: ((Boolean) -> Unit)? = null) {
        val snap = _uiState.value
        val pos = progressClock.currentPositionMs().coerceAtLeast(snap.positionMs)
        scope.launch {
            val res = MediaHubHandoffClient.postHandoff(
                configStore.current.mediaHubUrl,
                configStore.current.mediaHubToken,
                targetDevice,
                snap.track,
                pos,
                snap.durationMs,
                snap.isPlaying,
            )
            _uiState.value = _uiState.value.copy(statusMessage = res.message)
            onResult?.invoke(res.ok)
        }
    }

    fun applyTogetherSync(roomTargetMs: Long): DriftCorrection {
        val correction = TogetherAndPassSync.correctDrift(progressClock.currentPositionMs(), roomTargetMs)
        if (correction is DriftCorrection.HardSeek) seekToMs(correction.targetPositionMs)
        return correction
    }

    fun transitionFrame(progress01: Float) = TransitionEngine.evaluate(_uiState.value.transitionStyle, progress01)

    fun flushOutboxAsync() {
        if (outbox.size() == 0) return
        scope.launch {
            val res = api.syncOutbox(outbox.toBatchRequestJson())
            if (res.ok) {
                val ids = runCatching { JSONObject(res.body).optJSONArray("applied") }.getOrNull()
                    ?.let { arr -> (0 until arr.length()).mapNotNull { arr.optString(it).ifBlank { null } } }.orEmpty()
                if (ids.isNotEmpty()) outbox.acknowledge(ids)
            }
        }
    }

    fun connect() { socket.connect() }
    fun disconnect() { socket.close() }

    companion object {
        private fun buildPreset(name: String, gains: DoubleArray): EqPreset = EqPreset(
            name = name,
            preampDb = 0.0,
            bands = BiquadFilterMath.ISO_10_BAND_HZ.mapIndexed { idx, freq ->
                EqBand(freqHz = freq, gainDb = gains.getOrElse(idx) { 0.0 })
            },
        )

        val EQ_PRESETS = listOf(
            BiquadFilterMath.flat10Band(),
            buildPreset("Bass Boost", doubleArrayOf(5.0, 4.0, 2.5, 0.5, 0.0, 0.0, 0.0, 0.5, 1.0, 1.5)),
            buildPreset("Vocal", doubleArrayOf(-2.0, -1.0, 1.0, 3.0, 4.0, 3.0, 1.5, 0.0, -1.0, -1.5)),
            buildPreset("Acoustic", doubleArrayOf(2.0, 1.5, 1.0, 0.0, 1.0, 2.0, 2.5, 2.0, 1.0, 0.5)),
            buildPreset("Late Night", doubleArrayOf(-3.0, -2.0, 0.0, 1.5, 2.0, 1.5, 0.0, -1.5, -2.5, -3.5)),
        )

        @Volatile private var instance: FaserfPlaybackController? = null

        fun getOrCreate(context: Context, configStore: EcosystemConfigStore): FaserfPlaybackController =
            instance ?: synchronized(this) {
                instance ?: FaserfPlaybackController(context, configStore).also { instance = it }
            }
    }
}
