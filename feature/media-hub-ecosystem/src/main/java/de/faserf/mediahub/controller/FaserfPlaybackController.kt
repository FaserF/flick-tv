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
import de.faserf.cast.crypto.CastPairedPeerStore
import de.faserf.cast.discovery.CastDiscovery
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
import kotlin.math.pow

/**
 * App-scoped unified 100% native playback orchestrator binding Media3 `MediaController`
 * (`FaserfMediaLibraryService`), 100ms ticker (`positionMsFlow`), DSP, palette sampling,
 * `/api/ws/playback`, `/api/ws/together/{room_id}`, SponsorBlock, sleep fade, and `cast-core`.
 */
class FaserfPlaybackController(
    context: Context,
    internal val configStore: EcosystemConfigStore,
    private val serverConfigProvider: () -> MediaServerConfig? = {
        JellyfinMusicRepository.configFromRuntime(configStore.current)
    },
    castDiscovery: CastDiscovery? = null,
    castPairedPeerStore: CastPairedPeerStore? = null,
) {
    internal val appContext = context.applicationContext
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
        castDiscovery = castDiscovery,
        pairedPeerStore = castPairedPeerStore,
    )
    val socket = PlaybackSocket(
        baseUrlProvider = { configStore.current.mediaHubUrl },
        tokenProvider = { configStore.current.mediaHubToken },
    )
    val togetherClient = TogetherRoomClient(
        baseUrlProvider = { configStore.current.mediaHubUrl },
        tokenProvider = { configStore.current.mediaHubToken },
        onSync = { evt -> scope.launch { handleTogetherSync(evt) } },
        onReaction = { emoji -> _uiState.value = _uiState.value.copy(togetherLastReaction = emoji) },
    )

    internal val _uiState = MutableStateFlow(NativePlayerUiState())
    val uiState: StateFlow<NativePlayerUiState> = _uiState.asStateFlow()

    internal val _positionMsFlow = MutableStateFlow(0L)
    val positionMsFlow: StateFlow<Long> = _positionMsFlow.asStateFlow()

    internal var mediaController: MediaController? = null
    internal var manualBitrateOverride: MusicBitratePreset? = null
    internal var pendingMove: QueueDragMath.PendingMove? = null
    private var sleepTimerJob: Job? = null
    private var tickerJob: Job? = null
    @Volatile internal var uiTickerForeground: Boolean = true
    internal var lastSkippedTargetMs: Long = -1L

    internal fun syncTickerState() {
        val playing = _uiState.value.isPlaying
        de.faserf.mediahub.wallpaper.LyricsLiveWallpaperService.externalPlaying = playing
        if (playing) {
            if (tickerJob?.isActive != true) tickerJob = launchTickerLoop()
        } else {
            tickerJob?.cancel()
            tickerJob = null
        }
    }

    init {
        val cfg = configStore.current
        val style = runCatching { TransitionStyle.valueOf(cfg.audioTransitionStyle) }
            .onFailure { FaserfLogger.w(TAG, "Invalid transition style '${cfg.audioTransitionStyle}'", it) }
            .getOrDefault(TransitionStyle.SMART)
        val output = PlaybackOutputMode.fromKey(cfg.playbackOutputMode)
        val preset = EQ_PRESETS.firstOrNull { it.name.equals(cfg.eqPresetName, ignoreCase = true) }
            ?: BiquadFilterMath.flat10Band()
        deckStateMachine.config = deckStateMachine.config.copy(
            transitionStyle = style, crossfadeSeconds = cfg.crossfadeSeconds,
            gaplessEnabled = cfg.gaplessPreload, normalizeLufs = cfg.normalizeVolume,
            playbackSpeed = cfg.playbackSpeed, playbackPitch = cfg.playbackPitch,
            skipSilenceEnabled = cfg.skipSilence,
        )
        _uiState.value = _uiState.value.copy(
            transitionStyle = style, eqPreset = preset, outputMode = output,
            playbackSpeed = cfg.playbackSpeed, playbackPitch = cfg.playbackPitch,
            skipSilence = cfg.skipSilence, shuffle = cfg.shuffleEnabled, repeatMode = cfg.repeatMode,
            musicBitratePreset = MusicNetworkBitratePolicy.resolveEffectivePreset(appContext),
        )
        bindMediaControllerAsync()
        startSocketObserver()
        observeTogetherConnection()
        scope.launch {
            uiState.collect { syncTickerState() }
        }
    }

    private fun observeTogetherConnection() {
        scope.launch {
            togetherClient.connected.collect { ok ->
                _uiState.value = _uiState.value.copy(togetherConnected = ok)
            }
        }
    }

    private fun handleTogetherSync(evt: TogetherSyncEvent) {
        val ui = _uiState.value
        if (evt.trackId.isNotBlank() && evt.trackId != ui.track?.id) {
            val match = (ui.queue + ui.libraryTracks + ui.serverMusic.tracks).firstOrNull { it.id == evt.trackId }
            if (match != null) playTrack(match, ui.queue)
        }
        applyTogetherSync(evt.positionMs)
        if (evt.playing != _uiState.value.isPlaying) togglePlayPause()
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
                    pushDspState()
                    ctrl.addListener(object : Player.Listener {
                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            if (_uiState.value.outputMode == PlaybackOutputMode.LOCAL_MEDIA3) {
                                val pos = ctrl.currentPosition.coerceAtLeast(0L)
                                val dur = ctrl.duration.takeIf { it > 0L } ?: _uiState.value.durationMs
                                progressClock.update(pos, dur, isPlaying, _uiState.value.playbackSpeed)
                                _positionMsFlow.value = pos
                                _uiState.value = _uiState.value.copy(isPlaying = isPlaying, positionMs = pos, durationMs = dur)
                                drawSignal.invalidate()
                            }
                        }

                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == Player.STATE_ENDED && _uiState.value.outputMode == PlaybackOutputMode.LOCAL_MEDIA3) {
                                handleTrackEndedInternal()
                            }
                        }
                    })
                }.onFailure { FaserfLogger.w(TAG, "MediaController future failed", it) }
            }, ContextCompat.getMainExecutor(appContext))
        }.onFailure { FaserfLogger.w(TAG, "Failed to bind MediaController", it) }
    }

    fun playTrack(track: PlaybackTrack, queue: List<PlaybackTrack> = _uiState.value.queue) {
        val nextQueue = queue.ifEmpty { listOf(track) }
        val bitrate = MusicNetworkBitratePolicy.resolveEffectivePreset(appContext, manualBitrateOverride)
        lastSkippedTargetMs = -1L
        progressClock.update(0L, track.durationMs, true, _uiState.value.playbackSpeed)
        _positionMsFlow.value = 0L
        _uiState.value = _uiState.value.copy(
            track = track, isPlaying = true, positionMs = 0L, durationMs = track.durationMs,
            queue = nextQueue, musicBitratePreset = bitrate,
            codecBadge = "${providerBadgeLabel(track.source)} · ${bitrate.label}",
            lyrics = emptyList(), sponsorSegments = emptyList(),
        )
        drawSignal.invalidate()
        launchPaletteSample(track)
        StandbyDeckPreloader.prepareNextDeck(nextQueue, nextQueue.indexOfFirst { it.id == track.id }.coerceAtLeast(0))
        scope.launch {
            if (_uiState.value.outputMode == PlaybackOutputMode.LOCAL_MEDIA3) {
                val resolved = resolvePlayableUrl(track, bitrate)
                if (resolved != null && resolved.url.isNotBlank()) {
                    loadIntoMediaController(track, resolved)
                } else {
                    _uiState.value = _uiState.value.copy(statusMessage = "Stream unavailable for ${track.title}")
                }
            }
            launch { loadLyricsForTrack(track) }
            launch { loadSponsorSegmentsForTrack(track) }
            socket.sendCommand(JSONObject().put("action", "play").put("track_id", track.id))
            if (_uiState.value.togetherConnected) togetherClient.sendSync(track.id, 0L, true)
        }
    }

    private fun loadIntoMediaController(track: PlaybackTrack, resolved: ResolvedPlayback) {
        val mc = mediaController ?: return
        sendHeadersCommand(mc, resolved.url, resolved.headers)
        sendVolumeCommand(mc, 1f)
        mc.setMediaItem(
            MediaItem.Builder().setMediaId(track.id).setUri(resolved.url).setMediaMetadata(
                MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist)
                    .setAlbumTitle(track.album)
                    .setArtworkUri(track.artworkUrl.takeIf { it.isNotBlank() }?.let(Uri::parse))
                    .build(),
            ).build(),
        )
        mc.playbackParameters = PlaybackParameters(_uiState.value.playbackSpeed, _uiState.value.playbackPitch)
        pushDspState()
        mc.prepare()
        mc.play()
    }

    fun togglePlayPause() {
        val next = !_uiState.value.isPlaying
        val pos = mediaController?.currentPosition?.takeIf { _uiState.value.outputMode == PlaybackOutputMode.LOCAL_MEDIA3 }
            ?: progressClock.currentPositionMs()
        progressClock.update(pos, _uiState.value.durationMs, next, _uiState.value.playbackSpeed)
        _positionMsFlow.value = pos
        _uiState.value = _uiState.value.copy(isPlaying = next, positionMs = pos)
        drawSignal.invalidate()
        if (_uiState.value.outputMode == PlaybackOutputMode.LOCAL_MEDIA3) {
            if (next) mediaController?.play() else mediaController?.pause()
        }
        scope.launch { socket.sendCommand(JSONObject().put("action", if (next) "play" else "pause")) }
        if (_uiState.value.togetherConnected) {
            _uiState.value.track?.id?.let { togetherClient.sendSync(it, pos, next) }
        }
    }

    fun seekToFraction(fraction: Float) =
        seekToMs((fraction.coerceIn(0f, 1f) * _uiState.value.durationMs.coerceAtLeast(1L)).toLong())

    fun seekToMs(positionMs: Long) {
        val clamped = positionMs.coerceIn(0L, _uiState.value.durationMs.coerceAtLeast(0L))
        val target = if (configStore.current.sponsorBlockEnabled) {
            WaterfallStreamResolver.findSkipTargetMs(clamped, _uiState.value.sponsorSegments) ?: clamped
        } else clamped
        progressClock.update(target, _uiState.value.durationMs, _uiState.value.isPlaying, _uiState.value.playbackSpeed)
        _positionMsFlow.value = target
        _uiState.value = _uiState.value.copy(positionMs = target)
        drawSignal.invalidate()
        if (_uiState.value.outputMode == PlaybackOutputMode.LOCAL_MEDIA3) mediaController?.seekTo(target)
        scope.launch { socket.sendCommand(JSONObject().put("action", "seek").put("position_ms", target)) }
        if (_uiState.value.togetherConnected) {
            _uiState.value.track?.id?.let { togetherClient.sendSync(it, target, _uiState.value.isPlaying) }
        }
    }

    fun skipNext() = computeNextQueueIndex(1)?.let { playTrack(_uiState.value.queue[it], _uiState.value.queue) }
    fun skipPrevious() = computeNextQueueIndex(-1)?.let { playTrack(_uiState.value.queue[it], _uiState.value.queue) }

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
            "all" -> Player.REPEAT_MODE_ALL; "one" -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF
        }
        scope.launch { socket.sendCommand(JSONObject().put("action", "repeat").put("mode", next)) }
    }

    fun toggleLikeTrack(trackId: String = _uiState.value.track?.id.orEmpty()) {
        if (trackId.isBlank()) return
        val cur = _uiState.value.likedTrackIds
        val liked = trackId !in cur
        _uiState.value = _uiState.value.copy(
            likedTrackIds = if (liked) cur + trackId else cur - trackId,
            statusMessage = if (liked) "Saved to Liked Songs" else "Removed from Liked Songs",
        )
        _uiState.value.track?.takeIf { it.id == trackId }?.let { syncLikeToServer(it, liked) }
    }

    fun setOutputMode(mode: PlaybackOutputMode) {
        configStore.update { it.copy(playbackOutputMode = mode.key) }
        _uiState.value = _uiState.value.copy(outputMode = mode, statusMessage = "Output: ${mode.label}")
        if (mode == PlaybackOutputMode.SERVER_REMOTE) mediaController?.pause()
    }

    fun setProviderFilter(filter: MusicProviderFilter) {
        _uiState.value = _uiState.value.copy(activeProviderFilter = filter)
        if (filter == MusicProviderFilter.JELLYFIN_EMBY && _uiState.value.serverMusic.tracks.isEmpty()) refreshServerMusic()
    }

    fun setMusicBitratePreset(preset: MusicBitratePreset) {
        manualBitrateOverride = preset
        _uiState.value = _uiState.value.copy(musicBitratePreset = preset, statusMessage = "Audio quality: ${preset.label}")
    }

    fun playNext(track: PlaybackTrack) = updateQueue(
        MusicQueueOperations.playNext(_uiState.value.queue, _uiState.value.track?.id, track), "Playing next: ${track.title}",
    )

    fun addToQueue(track: PlaybackTrack) = updateQueue(
        MusicQueueOperations.addToQueue(_uiState.value.queue, track), "Queued: ${track.title}",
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
        pendingMove = QueueDragMath.PendingMove(next.map { it.id }, createdAtMs = System.currentTimeMillis())
        updateQueue(next)
    }

    private fun updateQueue(next: List<PlaybackTrack>, message: String? = null) {
        _uiState.value = _uiState.value.copy(queue = next, statusMessage = message ?: _uiState.value.statusMessage)
        outbox.enqueue(OutboxMutation(kind = MutationKind.QUEUE_SAVE, payloadJson = JSONObject().put("ids", next.map { it.id }).toString(), timestampMs = System.currentTimeMillis()))
        scope.launch { api.syncOutbox(outbox.toBatchRequestJson()) }
    }

    fun setVisualMode(mode: PlayerVisualMode) { _uiState.value = _uiState.value.copy(visualMode = mode) }

    fun setTransitionStyle(style: TransitionStyle) {
        deckStateMachine.config = deckStateMachine.config.copy(transitionStyle = style)
        configStore.update { it.copy(audioTransitionStyle = style.name) }
        _uiState.value = _uiState.value.copy(transitionStyle = style)
        pushDspState()
    }

    fun setEqPreset(preset: EqPreset) {
        configStore.update { it.copy(eqPresetName = preset.name) }
        _uiState.value = _uiState.value.copy(eqPreset = preset, statusMessage = "EQ: ${preset.name}")
        pushDspState()
    }

    fun setSpeedAndPitch(speed: Float, pitch: Float) {
        val s = speed.coerceIn(0.5f, 2.0f); val p = pitch.coerceIn(0.5f, 2.0f)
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
        if (mins == 0) sendVolumeCommand(mediaController, 1f)
        if (mins > 0 && endMs != null) {
            sleepTimerJob = scope.launch {
                while (true) {
                    val remainingSec = ((endMs - System.currentTimeMillis()) / 1_000L).toInt().coerceAtLeast(0)
                    _uiState.value = _uiState.value.copy(sleepTimerRemainingSec = remainingSec)
                    if (remainingSec in 1..15) {
                        sendVolumeCommand(mediaController, (remainingSec / 15f).pow(2f).coerceIn(0.02f, 1f))
                    }
                    if (remainingSec <= 0) {
                        if (_uiState.value.isPlaying) togglePlayPause()
                        sendVolumeCommand(mediaController, 1f)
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
        pushDspState()
    }

    fun castCurrentQueueTo(peer: CastServiceAnnouncement) {
        val snap = _uiState.value
        castBridge.connect(peer)
        val access = MusicCastPayloadBuilder.buildServerAccess(
            serverConfig = serverMusicRepo.currentConfig(),
            fallbackBaseUrl = configStore.current.mediaHubUrl,
            fallbackToken = configStore.current.mediaHubToken,
        ) ?: return run { _uiState.value = snap.copy(statusMessage = "Configure Media Hub or Jellyfin/Emby to cast queue.") }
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
    fun connect() { resumeSocket() }
    fun disconnect() { togetherClient.disconnect(); pauseSocket() }

    /** Disconnects `PlaybackSocket` and throttles UI ticker to 1s while activity is stopped. */
    fun pauseSocket() {
        uiTickerForeground = false
        socket.close()
    }

    /** Reconnects `PlaybackSocket` and restores 100ms foreground ticker cadence while playing. */
    fun resumeSocket() {
        uiTickerForeground = true
        socket.connect()
        syncTickerState()
    }

    companion object {
        internal const val TAG = "FaserfPlaybackCtrl"

        val EQ_PRESETS = listOf(
            BiquadFilterMath.flat10Band(),
            buildEqPreset("Bass Boost", doubleArrayOf(5.0, 4.0, 2.5, 0.5, 0.0, 0.0, 0.0, 0.5, 1.0, 1.5)),
            buildEqPreset("Vocal", doubleArrayOf(-2.0, -1.0, 1.0, 3.0, 4.0, 3.0, 1.5, 0.0, -1.0, -1.5)),
            buildEqPreset("Acoustic", doubleArrayOf(2.0, 1.5, 1.0, 0.0, 1.0, 2.0, 2.5, 2.0, 1.0, 0.5)),
            buildEqPreset("Late Night", doubleArrayOf(-3.0, -2.0, 0.0, 1.5, 2.0, 1.5, 0.0, -1.5, -2.5, -3.5)),
        )

        @Volatile private var instance: FaserfPlaybackController? = null

        fun getOrCreate(
            context: Context,
            configStore: EcosystemConfigStore,
            serverConfigProvider: (() -> MediaServerConfig?)? = null,
            castDiscovery: CastDiscovery? = null,
            castPairedPeerStore: CastPairedPeerStore? = null,
        ): FaserfPlaybackController =
            instance ?: synchronized(this) {
                instance ?: FaserfPlaybackController(
                    context = context,
                    configStore = configStore,
                    serverConfigProvider = serverConfigProvider ?: { JellyfinMusicRepository.configFromRuntime(configStore.current) },
                    castDiscovery = castDiscovery,
                    castPairedPeerStore = castPairedPeerStore,
                ).also { instance = it }
            }
    }
}
