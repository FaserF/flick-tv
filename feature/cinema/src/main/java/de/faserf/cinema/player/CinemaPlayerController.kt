// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import android.content.Context
import android.view.SurfaceView
import android.view.Window
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.cinema.engine.AmbientLightingController
import de.faserf.cinema.engine.CinemaMpvEngine
import de.faserf.cinema.engine.CinemaPlaybackDiagnostics
import de.faserf.cinema.engine.CinemaPlaybackOutput
import de.faserf.cinema.engine.ShaderPresetManager
import de.faserf.cinema.engine.mpv.CinemaSubtitleFontAssets
import de.faserf.cinema.engine.mpv.EngineState
import de.faserf.cinema.engine.mpv.LoadRequest
import de.faserf.cinema.engine.mpv.MpvVideoView
import de.faserf.cinema.engine.mpv.ShaderPreset as EngineShaderPreset
import de.faserf.cinema.engine.mpv.ShaderRenderer
import de.faserf.cinema.engine.mpv.TrackInfo
import de.faserf.cinema.engine.mpv.VideoLayout
import de.faserf.cinema.state.CinemaOfflineStore
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinema.state.CinemaSettingsStore
import de.faserf.cinema.state.CinemaVaultManager
import de.faserf.cinema.state.WatchPartySessionCoordinator
import de.faserf.cinema.state.WatchPartySyncCommand
import de.faserf.cinema.watchnext.CinemaWatchNextSyncWorker
import de.faserf.cinemaproto.api.BifArchive
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaSegmentType
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.api.TrickplayManifest
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.common.FaserfLogger
import de.faserf.mediacore.engine.FaserfMediaSessionController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Dual-engine (MPV default + Media3 fallback) playback orchestrator for [CinemaPlayerActivity].
 * Quality switching, subtitle hot-attach, and Emby BIF scrub helpers live in [CinemaSubtitleAndQualityOps].
 */
internal class CinemaPlayerController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val windowProvider: () -> Window,
    val isTvMode: Boolean,
    val useMedia3Engine: Boolean,
    val vaultManager: CinemaVaultManager,
    val settingsStore: CinemaSettingsStore,
    val offlineStore: CinemaOfflineStore,
    val coordinator: CinemaSessionCoordinator,
    val uiState: MutableStateFlow<CinemaPlayerUiState>,
    private val onLaunchExternal: (url: String, title: String, pkg: String) -> Unit,
    private val onUpdateMediaSession: (title: String, subtitle: String, isPlaying: Boolean, isBuffering: Boolean, posMs: Long, speed: Float, stopped: Boolean) -> Unit,
) {
    private val sidecarFetcher = SidecarSubtitleFetcher(context, coordinator.httpClient)
    private val syncOffsetStore = ScopedSyncOffsetStore(context)
    private val dismissedSkipIds = mutableSetOf<String>()

    var mpvEngine: CinemaMpvEngine? = null; private set
    var media3Player: CinemaMedia3Player? = null; private set
    var mpvView: MpvVideoView? = null; private set
    var media3View: SurfaceView? = null; private set
    lateinit var playbackOutput: CinemaPlaybackOutput; private set
    private lateinit var shaderManager: ShaderPresetManager
    lateinit var ambientLighting: AmbientLightingController; private set

    private var activeRequest: CinemaPlayerLaunchRequest? = null
    private var activeClient: MediaServerApiClient? = null
    private var activeResolvedItemId: String? = null
    private var activeMediaSourceId: String? = null
    private var activePlaySessionId: String? = null
    private var activeLiveChannelId: String? = null
    private var activeLiveStreamId: String? = null
    private var activeLiveChannels: List<de.faserf.cinemaproto.api.LiveTvChannel> = emptyList()
    private var suppressPartyBroadcast: Boolean = false
    private var partySyncJob: Job? = null
    private var liveHeartbeatJob: Job? = null
    private var activeSeriesId: String? = null
    private var activeTrickplay: TrickplayManifest? = null
    private var activeBifArchive: BifArchive? = null
    private var activeStreamUrl: String? = null
    private var activeAuthHeaders: Map<String, String> = emptyMap()
    private var activeAudioStreamIndex: Int? = null
    private var activeSubtitleStreamIndex: Int? = null
    private var knownExternalSubIndices: Set<Int> = emptySet()
    private var tracksAppliedForItemId: String? = null
    private var nextEpisodeFetchedForItemId: String? = null
    private var nextEpisodeCancelled: Boolean = false
    private var lastReportedPaused: Boolean = false
    private var standbyController: FaserfMediaSessionController? = null
    private var progressJob: Job? = null; private var sleepJob: Job? = null; private var nextEpisodeCountdownJob: Job? = null

    fun initEngines() {
        val s = settingsStore.current
        val fonts = CinemaSubtitleFontAssets.extract(context)
        CinemaPlaybackDiagnostics.read(context)
        val engine = CinemaMpvEngine(context = context, config = settingsStore.toEngineConfig(), tv = isTvMode, subtitleFonts = fonts)
        mpvEngine = engine
        mpvView = MpvVideoView(context).also(engine::attach)
        playbackOutput = CinemaPlaybackOutput(context, engine.mpv, windowProvider) { sw -> uiState.update { it.copy(isDisplaySwitching = sw) } }
        shaderManager = ShaderPresetManager.forAndroid(context, ShaderRenderer.OPENGL_ES)
        ambientLighting = AmbientLightingController(engine, shaderManager.shaderFiles, settingsStore::setAmbientLightingEnabled, scope).apply { saved = settingsStore.ambientLightingEnabled.value }
        CinemaSubtitleAndQualityOps.applyInitialEngineAudioAndSubtitleStyle(engine, s)
        runCatching { CinemaSubtitleAndQualityOps.applySpatialAudioTier(engine, context) }
        standbyController = FaserfMediaSessionController(
            context = context,
            onPausePlayback = {
                if (!uiState.value.isPaused) {
                    setPaused(true)
                    FaserfLogger.i(TAG, "Paused Cinema playback on TV standby/HDMI disconnect")
                }
            },
            onSuspendPolling = { progressJob?.cancel() },
            onResumePolling = { if (activeResolvedItemId != null && !uiState.value.isPaused) startProgressLoop() },
        ).also { it.start() }
        engine.setListener(::onEngineState)
        if (useMedia3Engine) {
            media3Player = CinemaMedia3Player(context, coordinator.httpClient).also { m3 ->
                media3View = SurfaceView(context).also(m3::attach)
                m3.setListener(::onEngineState)
            }
        }
        partySyncJob?.cancel()
        partySyncJob = scope.launch {
            WatchPartySessionCoordinator.syncCommands.collect { cmd ->
                suppressPartyBroadcast = true
                try {
                    when (cmd) {
                        is WatchPartySyncCommand.Play -> { seekToMs(cmd.positionMs); setPaused(false) }
                        is WatchPartySyncCommand.Pause -> { seekToMs(cmd.positionMs); setPaused(true) }
                        is WatchPartySyncCommand.Seek -> seekToMs(cmd.positionMs)
                        is WatchPartySyncCommand.LoadMedia -> cmd.descriptor.sourceItemId?.let { id ->
                            handleLaunch(CinemaPlayerLaunchRequest(serverId = cmd.descriptor.sourceServerId, itemId = id, title = cmd.descriptor.title, startMs = cmd.positionMs))
                        }
                    }
                } finally {
                    suppressPartyBroadcast = false
                }
            }
        }
    }

    fun handleLaunch(req: CinemaPlayerLaunchRequest) {
        activeRequest = req; dismissedSkipIds.clear(); activeBifArchive = null
        tracksAppliedForItemId = null; nextEpisodeFetchedForItemId = null; nextEpisodeCancelled = false
        nextEpisodeCountdownJob?.cancel()
        uiState.update { it.copy(title = req.title.orEmpty(), isLive = req.isLive, isLoading = true, error = null, episodeContinuity = null, nextEpisodePrompt = null, bifFrame = null) }
        scope.launch {
            try { if (!req.localFilePath.isNullOrBlank()) playLocalFile(req) else playRemote(req) }
            catch (ex: CancellationException) { throw ex }
            catch (ex: Exception) { FaserfLogger.e(TAG, "Failed to start Cinema playback", ex); uiState.update { it.copy(isLoading = false, error = ex.message ?: "Playback failed") } }
        }
    }

    private fun playLocalFile(req: CinemaPlayerLaunchRequest) {
        val path = req.localFilePath ?: return
        activeStreamUrl = path; activeResolvedItemId = req.itemId
        dispatchLoad(LoadRequest(url = path, title = req.title, startSeconds = req.startMs / 1000.0))
        onUpdateMediaSession(req.title.orEmpty(), "", true, false, req.startMs, 1f, false)
        uiState.update { it.copy(isLoading = false, fileInfoSummary = "Offline file") }
    }

    private suspend fun playRemote(req: CinemaPlayerLaunchRequest) {
        when (val outcome = CinemaPlayerMediaLoader.resolveRemote(req, vaultManager, settingsStore, playbackOutput, isTvMode, context)) {
            is RemoteLoadOutcome.LaunchExternal -> onLaunchExternal(outcome.url, outcome.title, outcome.packageName)
            is RemoteLoadOutcome.LiveReady -> {
                closeActiveLiveStream()
                activeClient = outcome.client; activeLiveChannelId = outcome.channelId
                activeLiveStreamId = outcome.liveStreamId; activePlaySessionId = outcome.playSessionId
                activeMediaSourceId = outcome.mediaSourceId
                activeStreamUrl = outcome.loadRequest.url; activeAuthHeaders = outcome.loadRequest.headers
                dispatchLoad(outcome.loadRequest)
                startLiveHeartbeat(outcome.client, outcome.channelId, outcome.playSessionId, outcome.liveStreamId, outcome.mediaSourceId)
                if (activeLiveChannels.isEmpty()) {
                    scope.launch { activeLiveChannels = runCatching { outcome.client.liveTv.getChannels(limit = 200).items }.getOrDefault(emptyList()) }
                }
                onUpdateMediaSession(req.title.orEmpty(), "Live TV", true, false, 0L, 1f, false)
                uiState.update { it.copy(isLoading = false, isLive = true, fileInfoSummary = "Live TV HLS", liveChannelLabel = req.title) }
            }
            is RemoteLoadOutcome.ItemReady -> {
                activeClient = outcome.client; activeResolvedItemId = outcome.resolvedItemId
                activeMediaSourceId = outcome.mediaSourceId; activePlaySessionId = outcome.playSessionId
                activeSeriesId = outcome.seriesId; activeTrickplay = outcome.trickplayManifest
                activeStreamUrl = outcome.loadRequest.url; activeAuthHeaders = outcome.authHeaders
                knownExternalSubIndices = outcome.externalSubtitles.map { it.streamIndex }.toSet()
                dispatchLoad(outcome.loadRequest)
                val savedAud = syncOffsetStore.resolveOffset(true, outcome.resolvedItemId, outcome.seriesId)
                val savedSub = syncOffsetStore.resolveOffset(false, outcome.resolvedItemId, outcome.seriesId)
                if (savedAud != 0) mpvEngine?.setAudioDelay(savedAud / 1000.0)
                if (savedSub != 0) mpvEngine?.setSubtitleDelay(savedSub / 1000.0)
                onUpdateMediaSession(outcome.title, outcome.subtitle, true, false, req.startMs, 1f, false)
                uiState.update {
                    it.copy(
                        title = outcome.title, subtitle = outcome.subtitle, isLoading = false, chapters = outcome.chapters, segments = outcome.segments,
                        trickplayAuthHeaders = outcome.authHeaders, fileInfoSummary = outcome.fileInfoSummary, activeShader = settingsStore.current.shaderPreset, audioOffsetMs = savedAud, subtitleOffsetMs = savedSub,
                        serverId = outcome.client.serverId, itemId = outcome.resolvedItemId, tmdbId = outcome.tmdbId, imdbId = outcome.imdbId, mediaType = outcome.mediaType,
                    )
                }
                if (outcome.trickplayManifest == null) scope.launch { activeBifArchive = CinemaSubtitleAndQualityOps.fetchEmbyBifArchive(outcome.client, outcome.resolvedItemId, outcome.mediaSourceId) }
                outcome.seriesId?.takeIf { it.isNotBlank() }?.let { sid ->
                    scope.launch {
                        val (_, continuity) = CinemaPlayerRemoteOps.resolveEpisodeContinuity(outcome.client, sid, outcome.resolvedItemId)
                        if (activeResolvedItemId == outcome.resolvedItemId && continuity != null) {
                            uiState.update { it.copy(episodeContinuity = continuity) }
                        }
                    }
                }
                fetchAndAttachExternalSubtitles(outcome.loadRequest.url, outcome.authHeaders, outcome.externalSubtitles)
                outcome.client.playback.reportPlaying(outcome.resolvedItemId, outcome.mediaSourceId, outcome.playSessionId, req.startMs, isPaused = false)
                startProgressLoop()
            }
        }
    }

    private fun dispatchLoad(request: LoadRequest) { if (useMedia3Engine) media3Player?.load(request) else mpvEngine?.load(request) }

    private fun fetchAndAttachExternalSubtitles(streamUrl: String, headers: Map<String, String>, subs: List<ExternalSubtitleDescriptor>) {
        if (subs.isEmpty()) return
        scope.launch { subs.forEach { sub -> sidecarFetcher.fetch(sub.url, streamUrl, headers)?.let { attachSubtitleTrack(it, sub, sub.isDefault) } } }
    }

    private fun attachSubtitleTrack(localPath: String, sub: ExternalSubtitleDescriptor, select: Boolean) {
        if (useMedia3Engine) media3Player?.addExternalSubtitle(localPath, sub.title, sub.language) else mpvEngine?.addExternalSubtitle(localPath, sub.title, sub.language, select = select)
    }

    private fun onEngineState(state: EngineState) {
        val posMs = (state.positionSeconds * 1000.0).toLong().coerceAtLeast(0L)
        val durMs = (state.durationSeconds * 1000.0).toLong().coerceAtLeast(0L)
        standbyController?.notifyPlaybackState(!state.paused && state.loaded)
        if (state.loaded && !useMedia3Engine) ambientLighting.onFirstFrame()
        if (state.tracks.isNotEmpty()) maybeApplyTracksOnce(state.tracks)

        val s = settingsStore.current
        val skip = CinemaPlayerStateLogic.activeSkipPrompt(posMs, uiState.value.segments, dismissedSkipIds, s.skipIntroMode, s.skipCreditsMode)
        if (CinemaPlayerStateLogic.shouldAutoSkipNow(skip) && skip != null) {
            dismissedSkipIds.add(skip.segment.id); seekToMs(skip.segment.endPositionMs)
        }
        val inOutro = uiState.value.segments.any { it.type == MediaSegmentType.OUTRO && posMs >= it.startPositionMs }
        if (CinemaPlayerExtras.shouldAdvanceFromEpisode(state.eof, inOutro, nextEpisodeCancelled, activeSeriesId)) maybePromptNextEpisode()
        if (state.eof && uiState.value.sleepAtEndOfMedia) { setPaused(true); uiState.update { it.copy(sleepAtEndOfMedia = false) } }
        val stats = if (uiState.value.statsVisible) CinemaTrackAndSyncHelper.buildStats(state, mpvEngine?.mpv?.droppedFrames() ?: 0L) else uiState.value.playbackStats
        if (state.paused != lastReportedPaused) {
            lastReportedPaused = state.paused; reportPlayState(stopped = false)
            if (state.paused) CinemaWatchNextSyncWorker.triggerNow(context)
        }
        onUpdateMediaSession(uiState.value.title, uiState.value.subtitle, !state.paused, state.buffering, posMs, state.speed.toFloat(), false)
        uiState.update {
            it.copy(isPaused = state.paused, isBuffering = state.buffering, positionMs = posMs, durationMs = durMs, speed = state.speed, tracks = state.tracks, activeSkip = skip, playbackStats = stats, error = state.error ?: it.error)
        }
    }

    private fun maybeApplyTracksOnce(tracks: List<TrackInfo>) {
        val itemId = activeResolvedItemId ?: return; val serverId = activeClient?.serverId ?: return
        if (tracksAppliedForItemId == itemId) return
        tracksAppliedForItemId = itemId
        CinemaSubtitleAndQualityOps.applyPreferredAndRememberedTracks(tracks, settingsStore, serverId, itemId, activeSeriesId, ::selectAudio, ::selectSubtitle, ::setSpeed)
    }

    private fun maybePromptNextEpisode() {
        val itemId = activeResolvedItemId ?: return; val seriesId = activeSeriesId ?: return; val client = activeClient ?: return
        if (nextEpisodeFetchedForItemId == itemId) return
        nextEpisodeFetchedForItemId = itemId
        scope.launch {
            val (continuityNext, continuity) = CinemaPlayerRemoteOps.resolveEpisodeContinuity(client, seriesId, itemId)
            val nextEp = continuityNext ?: CinemaPlayerRemoteOps.resolveNextEpisode(client, seriesId, itemId)
            if (continuity != null) {
                uiState.update { it.copy(episodeContinuity = continuity) }
            }
            if (nextEp == null) {
                if (continuity?.isLastAvailableInSeries == true || continuity?.milestone?.name == "SEASON_FINALE") {
                    uiState.update { it.copy(nextEpisodePrompt = NextEpisodePrompt(episode = null, countdownSeconds = 0, continuity = continuity)) }
                }
                return@launch
            }
            if (!settingsStore.current.autoPlayNextEpisode) {
                uiState.update { it.copy(nextEpisodePrompt = NextEpisodePrompt(nextEp, 0, continuity)) }
                return@launch
            }
            nextEpisodeCountdownJob?.cancel()
            nextEpisodeCountdownJob = launch {
                var remaining = 10
                while (remaining > 0 && !nextEpisodeCancelled) {
                    uiState.update { it.copy(nextEpisodePrompt = NextEpisodePrompt(nextEp, remaining, continuity)) }
                    delay(1_000L)
                    // Freeze countdown while playback is paused (UpNextPrompt v3 parity)
                    if (!uiState.value.isPaused) remaining--
                }
                if (!nextEpisodeCancelled && remaining <= 0) launchEpisode(nextEp)
            }
        }
    }

    /** Cancels auto-play countdown on user input while preserving the manual "Next Episode" button. */
    fun interruptNextEpisodeCountdown() {
        val current = uiState.value.nextEpisodePrompt ?: return
        if (current.countdownSeconds <= 0) return
        nextEpisodeCancelled = true
        nextEpisodeCountdownJob?.cancel()
        uiState.update { it.copy(nextEpisodePrompt = current.copy(countdownSeconds = 0)) }
    }

    fun applySubtitleLift(osdVisible: Boolean) {
        val basePos = settingsStore.current.subtitlePositionPercent.coerceIn(50, 100)
        val targetPos = if (osdVisible) (basePos - 14).coerceAtLeast(50) else basePos
        mpvEngine?.setProperty("sub-pos", targetPos.toString())
    }

    fun stepLiveChannel(delta: Int) {
        val currentId = activeLiveChannelId ?: return
        val list = activeLiveChannels; if (list.isEmpty()) return
        val idx = list.indexOfFirst { it.id == currentId }.takeIf { it >= 0 } ?: 0
        val next = list[(idx + delta + list.size) % list.size]
        handleLaunch(CinemaPlayerLaunchRequest(serverId = next.serverId, channelId = next.id, channelNumber = next.number, title = "${next.number.orEmpty()} ${next.name}".trim(), isLive = true))
    }

    private fun startLiveHeartbeat(client: MediaServerApiClient, channelId: String, playSessionId: String?, liveStreamId: String?, mediaSourceId: String?) {
        liveHeartbeatJob?.cancel()
        liveHeartbeatJob = scope.launch { while (activeLiveChannelId == channelId) { delay(15_000L); runCatching { client.liveTv.sendLiveStreamHeartbeat(channelId, playSessionId, liveStreamId, mediaSourceId) } } }
    }

    private fun closeActiveLiveStream() {
        liveHeartbeatJob?.cancel()
        val client = activeClient; val lsId = activeLiveStreamId; activeLiveStreamId = null
        if (client != null && !lsId.isNullOrBlank()) scope.launch { runCatching { client.liveTv.closeLiveStream(lsId) } }
    }

    fun advanceToNextEpisode() { uiState.value.nextEpisodePrompt?.episode?.let { nextEpisodeCountdownJob?.cancel(); launchEpisode(it) } }
    fun cancelNextEpisode() { nextEpisodeCancelled = true; nextEpisodeCountdownJob?.cancel(); uiState.update { it.copy(nextEpisodePrompt = null) } }
    private fun launchEpisode(ep: MediaItem) { reportPlayState(stopped = true); handleLaunch(CinemaPlayerLaunchRequest(serverId = ep.serverId, itemId = ep.id, title = ep.name)) }

    fun searchRemoteSubtitles(lang: String) {
        val client = activeClient ?: return; val itemId = activeResolvedItemId ?: return
        uiState.update { it.copy(isSearchingSubtitles = true) }
        scope.launch { uiState.update { it.copy(isSearchingSubtitles = false, remoteSubtitles = CinemaPlayerRemoteOps.searchSubtitles(client, itemId, lang)) } }
    }

    /** Downloads a remote subtitle on the server, re-fetches metadata, fetches sidecar, and live-attaches it. */
    fun downloadRemoteSubtitle(subtitleId: String) {
        val client = activeClient ?: return; val itemId = activeResolvedItemId ?: return
        val sourceId = activeMediaSourceId ?: itemId; val streamUrl = activeStreamUrl ?: return
        val beforeIndices = knownExternalSubIndices
        scope.launch {
            uiState.update { it.copy(remoteSubtitles = emptyList()) }
            val attached = CinemaSubtitleAndQualityOps.downloadAndAttachRemoteSubtitle(
                client = client, itemId = itemId, mediaSourceId = sourceId, subtitleId = subtitleId,
                streamUrl = streamUrl, authHeaders = activeAuthHeaders, beforeExternalIndices = beforeIndices,
                fetchSidecar = { subUrl, sUrl, hdrs -> sidecarFetcher.fetch(subUrl, sUrl, hdrs) },
                attachTrack = { localPath, desc -> attachSubtitleTrack(localPath, desc, select = true) },
            )
            if (attached != null) {
                knownExternalSubIndices = knownExternalSubIndices + attached.descriptor.streamIndex
                FaserfLogger.i(TAG, "Hot-attached downloaded subtitle ${attached.descriptor.title} ($itemId)")
            }
        }
    }

    /** Re-resolves playback via [de.faserf.cinemaproto.api.PlaybackApi.resolvePlayback] + `JellyfinDeviceProfile` and reloads cleanly. */
    fun selectQuality(qualityId: String) {
        val client = activeClient ?: return; val itemId = activeResolvedItemId ?: return
        val resumeMs = uiState.value.positionMs; val wasPaused = uiState.value.isPaused
        uiState.update { it.copy(activeQualityId = qualityId, isLoading = true) }
        scope.launch {
            val switched = CinemaSubtitleAndQualityOps.reresolveQuality(
                client = client, itemId = itemId, mediaSourceId = activeMediaSourceId,
                qualityId = qualityId, resumePositionMs = resumeMs, title = uiState.value.title,
                headers = activeAuthHeaders, audioStreamIndex = activeAudioStreamIndex,
                subtitleStreamIndex = activeSubtitleStreamIndex, wasPaused = wasPaused,
            )
            if (switched != null) {
                activeMediaSourceId = switched.mediaSourceId; activePlaySessionId = switched.playSessionId
                activeStreamUrl = switched.loadRequest.url
                dispatchLoad(switched.loadRequest)
                uiState.update { it.copy(isLoading = false, activeQualityId = qualityId, fileInfoSummary = switched.fileInfoSummary) }
            } else {
                uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun setPaused(paused: Boolean) {
        if (useMedia3Engine) media3Player?.setPaused(paused) else mpvEngine?.setPaused(paused)
        publishDreamPlayback(paused, false)
        if (!suppressPartyBroadcast && WatchPartySessionCoordinator.isConnected) {
            if (paused) WatchPartySessionCoordinator.broadcastPause(uiState.value.positionMs) else WatchPartySessionCoordinator.broadcastPlay(uiState.value.positionMs)
        }
    }
    fun togglePlayPause() { interruptNextEpisodeCountdown(); setPaused(!uiState.value.isPaused) }
    fun seekByMs(deltaMs: Long) { interruptNextEpisodeCountdown(); seekToMs((uiState.value.positionMs + deltaMs).coerceAtLeast(0L)) }
    fun seekToMs(posMs: Long) {
        if (useMedia3Engine) media3Player?.seek(posMs / 1000.0) else mpvEngine?.seek(posMs / 1000.0, exact = false)
        if (!suppressPartyBroadcast && WatchPartySessionCoordinator.isConnected) WatchPartySessionCoordinator.broadcastSeek(posMs)
    }
    fun selectAudio(id: Long) { activeAudioStreamIndex = id.toInt(); if (useMedia3Engine) media3Player?.selectAudioTrack(id) else mpvEngine?.selectAudioTrack(id); persistTracks(audioIdx = id.toInt()) }
    fun selectSubtitle(id: Long?) { activeSubtitleStreamIndex = id?.toInt(); if (useMedia3Engine) media3Player?.selectSubtitleTrack(id) else mpvEngine?.selectSubtitleTrack(id); persistTracks(subIdx = id?.toInt()) }
    fun dismissActiveSkip() { uiState.value.activeSkip?.let { dismissedSkipIds.add(it.segment.id) }; uiState.update { it.copy(activeSkip = null) } }
    fun executeActiveSkip() { uiState.value.activeSkip?.let { dismissedSkipIds.add(it.segment.id); seekToMs(it.segment.endPositionMs) } }
    fun toggleAmbientGlow() { ambientLighting.toggle().let { on -> uiState.update { it.copy(ambientGlowEnabled = on) } } }
    fun playCurrentExternally() { activeStreamUrl?.let { setPaused(true); onLaunchExternal(it, uiState.value.title, settingsStore.current.externalPlayerPackage) } }

    fun updateScrubPreview(previewMs: Long?) {
        val crop = previewMs?.let { CinemaPlayerIntentBuilder.buildTrickplayCrop(activeClient?.transport?.currentBaseUrl, activeTrickplay, it, activeClient?.config?.token) }
        val bifFrame = if (crop == null && previewMs != null) TrickplayTileCrop.fromBifArchive(activeBifArchive, previewMs) else null
        uiState.update { it.copy(scrubPreviewMs = previewMs, trickplayCrop = crop, trickplayUrl = crop?.tileUrl, bifFrame = bifFrame) }
    }

    fun setSpeed(speed: Double) {
        val c = CinemaPlayerStateLogic.clampSpeed(speed)
        if (useMedia3Engine) media3Player?.setSpeed(c) else mpvEngine?.setSpeed(c)
        uiState.update { it.copy(speed = c) }; persistTracks(speed = c)
    }

    fun applyShader(preset: ShaderPreset) {
        val engine = mpvEngine ?: return
        scope.launch {
            val ep = CinemaPlayerMediaLoader.toEngineShaderPreset(preset)
            if (ep != EngineShaderPreset.Off) ambientLighting.offForShader()
            shaderManager.applyPreset(engine, ep); uiState.update { it.copy(activeShader = preset) }
        }
    }

    fun adjustAudioOffset(deltaMs: Int) = setAudioOffsetMs(uiState.value.audioOffsetMs + deltaMs)
    fun adjustSubtitleOffset(deltaMs: Int) = setSubtitleOffsetMs(uiState.value.subtitleOffsetMs + deltaMs)
    fun setAudioOffsetMs(rawMs: Int) { val c = CinemaTrackAndSyncHelper.clampOffsetMs(rawMs); mpvEngine?.setAudioDelay(c / 1000.0); syncOffsetStore.saveOffset(true, uiState.value.syncScope, scopeKey(), c); uiState.update { it.copy(audioOffsetMs = c) } }
    fun setSubtitleOffsetMs(rawMs: Int) { val c = CinemaTrackAndSyncHelper.clampOffsetMs(rawMs); mpvEngine?.setSubtitleDelay(c / 1000.0); syncOffsetStore.saveOffset(false, uiState.value.syncScope, scopeKey(), c); uiState.update { it.copy(subtitleOffsetMs = c) } }
    fun setSyncScope(scope: SyncOffsetScope) { uiState.update { it.copy(syncScope = scope) } }
    fun selectSecondarySubtitle(id: Long?) { mpvEngine?.mpv?.selectSecondarySubtitleTrack(id); uiState.update { it.copy(secondarySubtitleId = id) } }
    fun setDeinterlace(enabled: Boolean) { mpvEngine?.mpv?.setDeinterlace(enabled); uiState.update { it.copy(deinterlaceEnabled = enabled) } }
    fun toggleStatsOverlay(enabled: Boolean) { uiState.update { it.copy(statsVisible = enabled) } }
    fun toggleSleepAtEndOfMedia() { uiState.update { it.copy(sleepAtEndOfMedia = !it.sleepAtEndOfMedia, sleepTimerRemainingMin = null) } }
    fun toggleScreenLock(locked: Boolean) { uiState.update { it.copy(screenLocked = locked, isOsdVisible = !locked) } }
    private fun scopeKey(): String? = if (uiState.value.syncScope == SyncOffsetScope.SERIES) activeSeriesId else activeResolvedItemId

    fun applyZoom(percent: Int, preset: CinemaZoomPreset) {
        val c = CinemaPlayerStateLogic.clampZoomPercent(percent)
        mpvEngine?.setVideoLayout(VideoLayout(mode = preset.layoutMode, zoom = CinemaPlayerStateLogic.zoomPercentToMpvZoom(c)))
        uiState.update { it.copy(zoomPercent = c, zoomPreset = preset) }
    }

    fun startSleepTimer(minutes: Int?) {
        sleepJob?.cancel()
        if (minutes == null || minutes <= 0) { uiState.update { it.copy(sleepTimerRemainingMin = null) }; return }
        sleepJob = scope.launch {
            var remaining = minutes
            while (remaining > 0) { uiState.update { it.copy(sleepTimerRemainingMin = remaining) }; delay(60_000L); remaining-- }
            setPaused(true); uiState.update { it.copy(sleepTimerRemainingMin = null) }
        }
    }

    fun buildUniversalHandoffPayload(): UniversalHandoffPayload? = CinemaPlayerExtras.buildUniversalHandoffPayload(activeClient, activeRequest, uiState.value, activeResolvedItemId, activeMediaSourceId, activeStreamUrl, activeAudioStreamIndex, activeSubtitleStreamIndex)
    fun openCastHandoff() = CinemaPlayerExtras.openCastHandoff(coordinator, buildUniversalHandoffPayload(), activeClient, activeRequest, activeResolvedItemId, activeMediaSourceId, activeStreamUrl, uiState.value, activeAudioStreamIndex, activeSubtitleStreamIndex) { setPaused(true) }
    fun startTogetherMode() = CinemaPlayerExtras.startTogetherMode(activeRequest, activeResolvedItemId, uiState.value)
    private fun persistTracks(audioIdx: Int? = null, subIdx: Int? = null, speed: Double? = null) = CinemaSubtitleAndQualityOps.persistTrackChoice(settingsStore, activeClient?.serverId, activeResolvedItemId, activeSeriesId, audioIdx, subIdx, speed)
    private fun startProgressLoop() { progressJob?.cancel(); progressJob = scope.launch { while (true) { delay(10_000L); reportPlayState(stopped = false) } } }

    private fun publishDreamPlayback(isPaused: Boolean, stopped: Boolean) {
        val req = activeRequest ?: return; val st = uiState.value
        val id = if (req.isLive && !req.channelId.isNullOrBlank()) req.channelId else activeResolvedItemId
        CinemaDreamPublisher.publish(activeClient?.config?.normalizedBaseUrls?.firstOrNull()?.trimEnd('/').orEmpty(), id, st.title.ifBlank { req.title.orEmpty() }, st.subtitle, req.isLive, st.positionMs, st.durationMs, isPaused, stopped)
    }

    fun reportPlayState(stopped: Boolean) {
        val posMs = uiState.value.positionMs; val durMs = uiState.value.durationMs; val paused = uiState.value.isPaused
        publishDreamPlayback(isPaused = paused, stopped = stopped)
        val req = activeRequest
        if (req != null && !req.localFilePath.isNullOrBlank()) {
            val srvId = req.serverId ?: return; val itemId = req.itemId ?: return
            offlineStore.enqueueWatchedMutation(srvId, itemId, played = if (durMs > 0L && posMs >= (durMs * 0.9).toLong()) true else null, positionMs = posMs)
            return
        }
        val client = activeClient ?: return; val itemId = activeResolvedItemId ?: return
        scope.launch {
            CinemaSubtitleAndQualityOps.reportRemotePlayState(client, offlineStore, req?.isLive == true, activeLiveChannelId, itemId, activeMediaSourceId ?: itemId, activePlaySessionId, posMs, paused, stopped)
        }
    }

    fun release() {
        standbyController?.stop(); standbyController = null
        partySyncJob?.cancel(); closeActiveLiveStream()
        progressJob?.cancel(); sleepJob?.cancel(); nextEpisodeCountdownJob?.cancel(); reportPlayState(stopped = true)
        if (::playbackOutput.isInitialized) playbackOutput.restore()
        mpvEngine?.release(); media3Player?.release(); coordinator.close()
    }

    companion object { private const val TAG = "CinemaPlayerController" }
}
