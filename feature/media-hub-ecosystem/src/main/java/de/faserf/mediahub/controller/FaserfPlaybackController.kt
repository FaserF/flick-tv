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
import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cinemaproto.api.MusicBitratePreset
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.designsystem.motion.DrawInvalidationSignal
import de.faserf.designsystem.motion.PlaybackProgressClock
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
import de.faserf.mediacore.resolvers.WaterfallStreamResolver
import de.faserf.mediacore.sync.DriftCorrection
import de.faserf.mediacore.sync.MediaHubApi
import de.faserf.mediacore.sync.MediaHubMultiProviderApi
import de.faserf.mediacore.sync.MusicSourceProvider
import de.faserf.mediacore.sync.PlaybackSocket
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediacore.sync.TogetherAndPassSync
import de.faserf.mediahub.cast.MusicCastBridge
import de.faserf.mediahub.cast.MusicCastPayloadBuilder
import de.faserf.mediahub.service.FaserfMediaLibraryService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * App-scoped unified 100% native playback orchestrator binding Media3 `MediaController`
 * (`FaserfMediaLibraryService`), `/api/ws/playback`, `MediaHubMultiProviderApi`,
 * Jellyfin/Emby `MusicApi`, SponsorBlock skipping, sleep timer, and `cast-core` Music Queue casting.
 */
class FaserfPlaybackController(
    context: Context,
    internal val configStore: EcosystemConfigStore,
    private val serverConfigProvider: () -> MediaServerConfig? = {
        JellyfinMusicRepository.configFromRuntime(configStore.current)
    },
) {
    private val appContext = context.applicationContext
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val progressClock = PlaybackProgressClock()
    val drawSignal = DrawInvalidationSignal()
    val deckStateMachine = DualDeckStateMachine()
    val cachePlanner = PredictiveCachePlanner()
    val outbox = LibraryMutationOutbox()

    val api = MediaHubApi(
        baseUrlProvider = { configStore.current.mediaHubUrl },
        tokenProvider = { configStore.current.mediaHubToken },
    )
    val multiProviderApi = MediaHubMultiProviderApi(api)
    val serverMusicRepo = JellyfinMusicRepository(serverConfigProvider)
    val castBridge = MusicCastBridge(
        senderId = configStore.current.deviceId.ifBlank { "faserf-music-sender" },
        senderName = configStore.current.deviceName.ifBlank { "FaserF Music" },
    )
    val socket = PlaybackSocket(
        baseUrlProvider = { configStore.current.mediaHubUrl },
        tokenProvider = { configStore.current.mediaHubToken },
    )

    internal val _uiState = MutableStateFlow(NativePlayerUiState())
    val uiState: StateFlow<NativePlayerUiState> = _uiState.asStateFlow()
    private var mediaController: MediaController? = null
    private var pendingMove: QueueDragMath.PendingMove? = null
    private var sleepTimerJob: Job? = null

    init {
        val cfg = configStore.current
        val style = runCatching { TransitionStyle.valueOf(cfg.audioTransitionStyle) }
            .onFailure { FaserfLogger.w(TAG, "Invalid transition style '${cfg.audioTransitionStyle}'", it) }
            .getOrDefault(TransitionStyle.SMART)
        val output = PlaybackOutputMode.fromKey(cfg.playbackOutputMode)
        val preset = EQ_PRESETS.firstOrNull { it.name.equals(cfg.eqPresetName, ignoreCase = true) }
            ?: BiquadFilterMath.flat10Band()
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
        observeSocket()
    }

    private fun observeSocket() {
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

    private fun bindMediaControllerAsync() {
        runCatching {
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
                }.onFailure { FaserfLogger.w(TAG, "MediaController future failed", it) }
            }, ContextCompat.getMainExecutor(appContext))
        }.onFailure { FaserfLogger.w(TAG, "Failed to bind MediaController", it) }
    }

    fun playTrack(track: PlaybackTrack, queue: List<PlaybackTrack> = _uiState.value.queue) {
        val nextQueue = queue.ifEmpty { listOf(track) }
        val bitrate = _uiState.value.musicBitratePreset
        progressClock.update(0L, track.durationMs, true, _uiState.value.playbackSpeed)
        _uiState.value = _uiState.value.copy(
            track = track,
            isPlaying = true,
            positionMs = 0L,
            durationMs = track.durationMs,
            queue = nextQueue,
            codecBadge = "${providerBadgeLabel(track.source)} · ${bitrate.label}",
            lyrics = emptyList(),
            sponsorSegments = emptyList(),
        )
        drawSignal.invalidate()
        scope.launch {
            if (_uiState.value.outputMode == PlaybackOutputMode.LOCAL_MEDIA3) {
                val url = resolvePlayableUrl(track, bitrate)
                if (!url.isNullOrBlank()) {
                    loadIntoMediaController(track, url)
                } else {
                    _uiState.value = _uiState.value.copy(statusMessage = "Stream unavailable for ${track.title}")
                }
            }
            launch { loadLyricsForTrack(track) }
            launch { loadSponsorSegmentsForTrack(track) }
            socket.sendCommand(JSONObject().put("action", "play").put("track_id", track.id))
        }
    }

    private suspend fun resolvePlayableUrl(track: PlaybackTrack, bitrate: MusicBitratePreset): String? {
        val provider = MusicSourceProvider.fromRaw(track.source)
        if (provider == MusicSourceProvider.JELLYFIN || provider == MusicSourceProvider.EMBY) {
            return serverMusicRepo.buildStreamUrl(track.id, bitrate)
        }
        if (track.uri.startsWith("http://") || track.uri.startsWith("https://")) {
            return track.uri
        }
        if (!configStore.current.mediaHubConfigured) return null
        val resolved = multiProviderApi.resolveStreamUrl(
            trackId = track.id,
            provider = provider,
            qualityKbps = bitrate.toKbpsOrDefault(),
            title = track.title,
            artist = track.artist,
            album = track.album,
            durationMs = track.durationMs,
        )
        return resolved?.url?.takeIf { it.isNotBlank() }
            ?: resolved?.proxyFallbackUrl?.takeIf { it.isNotBlank() }
            ?: api.audioStreamUrl(track.id)
    }

    private fun loadIntoMediaController(track: PlaybackTrack, url: String) {
        mediaController?.let { mc ->
            mc.setMediaItem(
                MediaItem.Builder()
                    .setMediaId(track.id)
                    .setUri(url)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(track.title)
                            .setArtist(track.artist)
                            .setAlbumTitle(track.album)
                            .setArtworkUri(track.artworkUrl.takeIf { it.isNotBlank() }?.let(Uri::parse))
                            .build(),
                    ).build(),
            )
            mc.playbackParameters = PlaybackParameters(_uiState.value.playbackSpeed, _uiState.value.playbackPitch)
            mc.prepare()
            mc.play()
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

    fun seekToFraction(fraction: Float) =
        seekToMs((fraction.coerceIn(0f, 1f) * _uiState.value.durationMs.coerceAtLeast(1L)).toLong())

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

    fun setProviderFilter(filter: MusicProviderFilter) {
        _uiState.value = _uiState.value.copy(activeProviderFilter = filter)
        if (filter == MusicProviderFilter.JELLYFIN_EMBY && _uiState.value.serverMusic.tracks.isEmpty()) {
            refreshServerMusic()
        }
    }

    fun setMusicBitratePreset(preset: MusicBitratePreset) {
        _uiState.value = _uiState.value.copy(
            musicBitratePreset = preset,
            statusMessage = "Audio quality: ${preset.label}",
        )
    }

    fun playNext(track: PlaybackTrack) = updateQueue(
        MusicQueueOperations.playNext(_uiState.value.queue, _uiState.value.track?.id, track),
        "Playing next: ${track.title}",
    )

    fun addToQueue(track: PlaybackTrack) = updateQueue(
        MusicQueueOperations.addToQueue(_uiState.value.queue, track),
        "Queued: ${track.title}",
    )

    fun removeFromQueue(index: Int) {
        val removed = _uiState.value.queue.getOrNull(index) ?: return
        updateQueue(MusicQueueOperations.removeAt(_uiState.value.queue, index), "Removed: ${removed.title}")
    }

    fun jumpToQueueIndex(index: Int) {
        val target = MusicQueueOperations.trackAt(_uiState.value.queue, index) ?: return
        playTrack(target, _uiState.value.queue)
    }

    fun reorderQueue(fromIndex: Int, toIndex: Int) {
        val next = MusicQueueOperations.move(_uiState.value.queue, fromIndex, toIndex)
        if (next === _uiState.value.queue) return
        val ids = next.map { it.id }
        pendingMove = QueueDragMath.PendingMove(ids, createdAtMs = System.currentTimeMillis())
        updateQueue(next)
    }

    private fun updateQueue(next: List<PlaybackTrack>, message: String? = null) {
        _uiState.value = _uiState.value.copy(queue = next, statusMessage = message ?: _uiState.value.statusMessage)
        outbox.enqueue(
            OutboxMutation(
                kind = MutationKind.QUEUE_SAVE,
                payloadJson = JSONObject().put("ids", next.map { it.id }).toString(),
                timestampMs = System.currentTimeMillis(),
            ),
        )
        scope.launch { api.syncOutbox(outbox.toBatchRequestJson()) }
    }

    fun setVisualMode(mode: PlayerVisualMode) {
        _uiState.value = _uiState.value.copy(visualMode = mode)
    }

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
        val mins = minutes.coerceAtLeast(0)
        sleepTimerJob?.cancel()
        val endMs = if (mins > 0) System.currentTimeMillis() + mins * 60_000L else null
        deckStateMachine.config = deckStateMachine.config.copy(sleepTimerEndEpochMs = endMs)
        _uiState.value = _uiState.value.copy(sleepTimerMinutes = mins, sleepTimerRemainingSec = mins * 60)
        if (mins > 0 && endMs != null) {
            sleepTimerJob = scope.launch {
                while (true) {
                    val remainingSec = ((endMs - System.currentTimeMillis()) / 1_000L).toInt().coerceAtLeast(0)
                    _uiState.value = _uiState.value.copy(sleepTimerRemainingSec = remainingSec)
                    if (remainingSec <= 0) {
                        if (_uiState.value.isPlaying) togglePlayPause()
                        _uiState.value = _uiState.value.copy(sleepTimerMinutes = 0, statusMessage = "Sleep timer paused playback.")
                        break
                    }
                    delay(1_000L)
                }
            }
        }
    }

    fun setSkipSilence(enabled: Boolean) {
        deckStateMachine.config = deckStateMachine.config.copy(skipSilenceEnabled = enabled)
        configStore.update { it.copy(skipSilence = enabled) }
        _uiState.value = _uiState.value.copy(skipSilence = enabled)
    }

    fun castCurrentQueueTo(peer: CastServiceAnnouncement) {
        val snap = _uiState.value
        castBridge.connect(peer)
        val access = MusicCastPayloadBuilder.buildServerAccess(
            serverConfig = serverMusicRepo.currentConfig(),
            fallbackBaseUrl = configStore.current.mediaHubUrl,
            fallbackToken = configStore.current.mediaHubToken,
        )
        if (access == null) {
            _uiState.value = snap.copy(statusMessage = "Configure Media Hub or Jellyfin/Emby to cast queue.")
            return
        }
        val pos = progressClock.currentPositionMs().coerceAtLeast(snap.positionMs)
        val result = castBridge.castMusicQueue(access, snap.queue, snap.track?.id, pos, snap.shuffle, snap.track?.title)
        _uiState.value = snap.copy(
            statusMessage = result.fold(
                onSuccess = { "Casting ${it.trackIds.size} tracks to ${peer.name}" },
                onFailure = { "Queued cast connection to ${peer.name}" },
            ),
        )
    }

    fun applyTogetherSync(roomTargetMs: Long): DriftCorrection {
        val correction = TogetherAndPassSync.correctDrift(progressClock.currentPositionMs(), roomTargetMs)
        if (correction is DriftCorrection.HardSeek) seekToMs(correction.targetPositionMs)
        return correction
    }

    fun transitionFrame(progress01: Float) = TransitionEngine.evaluate(_uiState.value.transitionStyle, progress01)

    fun connect() { socket.connect() }
    fun disconnect() { socket.close() }

    companion object {
        internal const val TAG = "FaserfPlaybackCtrl"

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
