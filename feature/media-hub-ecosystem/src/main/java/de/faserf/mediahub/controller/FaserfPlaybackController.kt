package de.faserf.mediahub.controller

import android.content.Context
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
import de.faserf.mediacore.engine.DualDeckConfig
import de.faserf.mediacore.engine.DualDeckStateMachine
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
)

/**
 * App-scoped unified playback orchestrator connecting Dual-Deck DSP state,
 * `LibraryMutationOutbox`, `PlaybackSocket`, `PlaybackProgressClock`, and Together sync.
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

    private var pendingMove: QueueDragMath.PendingMove? = null

    init {
        val style = runCatching { TransitionStyle.valueOf(configStore.current.audioTransitionStyle) }
            .getOrDefault(TransitionStyle.SMART)
        deckStateMachine.config = deckStateMachine.config.copy(
            transitionStyle = style,
            crossfadeSeconds = configStore.current.crossfadeSeconds,
            gaplessEnabled = configStore.current.gaplessPreload,
            normalizeLufs = configStore.current.normalizeVolume,
        )
        _uiState.value = _uiState.value.copy(transitionStyle = style)
        scope.launch {
            socket.state.collect { snap ->
                val track = snap.track ?: _uiState.value.track
                progressClock.update(snap.positionMs, snap.durationMs, snap.isPlaying, _uiState.value.playbackSpeed)
                val serverIds = snap.queue.map { it.id }
                val (reconciledIds, nextPending) = QueueDragMath.reconcile(serverIds, pendingMove, System.currentTimeMillis())
                pendingMove = nextPending
                val byId = (snap.queue + _uiState.value.queue).associateBy { it.id }
                val orderedQueue = reconciledIds.mapNotNull { byId[it] }
                _uiState.value = _uiState.value.copy(
                    track = track,
                    isPlaying = snap.isPlaying,
                    positionMs = snap.positionMs,
                    durationMs = snap.durationMs,
                    queue = orderedQueue.ifEmpty { snap.queue },
                    shuffle = snap.shuffle,
                    repeatMode = snap.repeat,
                )
                drawSignal.invalidate()
            }
        }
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
            socket.sendCommand(JSONObject().put("action", "play").put("track_id", track.id))
        }
    }

    fun togglePlayPause() {
        val next = !_uiState.value.isPlaying
        val pos = progressClock.currentPositionMs()
        progressClock.update(pos, _uiState.value.durationMs, next, _uiState.value.playbackSpeed)
        _uiState.value = _uiState.value.copy(isPlaying = next, positionMs = pos)
        drawSignal.invalidate()
        scope.launch { socket.sendCommand(JSONObject().put("action", if (next) "play" else "pause")) }
    }

    fun seekToFraction(fraction: Float) {
        val dur = _uiState.value.durationMs.coerceAtLeast(1L)
        seekToMs((fraction.coerceIn(0f, 1f) * dur).toLong())
    }

    fun seekToMs(positionMs: Long) {
        val clamped = positionMs.coerceIn(0L, _uiState.value.durationMs.coerceAtLeast(0L))
        val target = if (configStore.current.sponsorBlockEnabled) {
            WaterfallStreamResolver.findSkipTargetMs(clamped, _uiState.value.sponsorSegments) ?: clamped
        } else clamped
        progressClock.update(target, _uiState.value.durationMs, _uiState.value.isPlaying, _uiState.value.playbackSpeed)
        _uiState.value = _uiState.value.copy(positionMs = target)
        drawSignal.invalidate()
        scope.launch { socket.sendCommand(JSONObject().put("action", "seek").put("position_ms", target)) }
    }

    fun skipNext() = skipBy(1)
    fun skipPrevious() = skipBy(-1)

    private fun skipBy(delta: Int) {
        val list = _uiState.value.queue
        val cur = _uiState.value.track
        if (list.isEmpty()) return
        val idx = list.indexOfFirst { it.id == cur?.id }.takeIf { it >= 0 } ?: 0
        val nextIdx = ((idx + delta) % list.size + list.size) % list.size
        playTrack(list[nextIdx], list)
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
        _uiState.value = _uiState.value.copy(eqPreset = preset)
    }

    fun setSpeedAndPitch(speed: Float, pitch: Float) {
        val s = speed.coerceIn(0.5f, 2.0f)
        val p = pitch.coerceIn(0.5f, 2.0f)
        deckStateMachine.config = deckStateMachine.config.copy(playbackSpeed = s, playbackPitch = p)
        _uiState.value = _uiState.value.copy(playbackSpeed = s, playbackPitch = p)
    }

    fun setSleepTimerMinutes(minutes: Int) {
        val endMs = if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else null
        deckStateMachine.config = deckStateMachine.config.copy(sleepTimerEndEpochMs = endMs)
        _uiState.value = _uiState.value.copy(sleepTimerMinutes = minutes.coerceAtLeast(0))
    }

    fun setSkipSilence(enabled: Boolean) {
        deckStateMachine.config = deckStateMachine.config.copy(skipSilenceEnabled = enabled)
        _uiState.value = _uiState.value.copy(skipSilence = enabled)
    }

    fun applyTogetherSync(roomTargetMs: Long): DriftCorrection {
        val correction = TogetherAndPassSync.correctDrift(progressClock.currentPositionMs(), roomTargetMs)
        if (correction is DriftCorrection.HardSeek) seekToMs(correction.targetPositionMs)
        return correction
    }

    fun transitionFrame(progress01: Float) =
        TransitionEngine.evaluate(_uiState.value.transitionStyle, progress01)

    fun flushOutboxAsync() {
        if (outbox.size() == 0) return
        scope.launch {
            val res = api.syncOutbox(outbox.toBatchRequestJson())
            if (res.ok) {
                val applied = runCatching { JSONObject(res.body).optJSONArray("applied") }.getOrNull()
                if (applied != null) {
                    val ids = (0 until applied.length()).mapNotNull { applied.optString(it).ifBlank { null } }
                    outbox.acknowledge(ids)
                }
            }
        }
    }

    fun connect() { socket.connect() }
    fun disconnect() { socket.close() }

    companion object {
        @Volatile private var instance: FaserfPlaybackController? = null

        fun getOrCreate(context: Context, configStore: EcosystemConfigStore): FaserfPlaybackController =
            instance ?: synchronized(this) {
                instance ?: FaserfPlaybackController(context, configStore).also { instance = it }
            }
    }
}
