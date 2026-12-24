package de.faserf.cinema.player

import android.content.Context
import android.view.SurfaceView
import android.view.Window
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.cast.model.CastItem
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.cinema.engine.AmbientLightingController
import de.faserf.cinema.engine.CinemaMpvEngine
import de.faserf.cinema.engine.CinemaPlaybackDiagnostics
import de.faserf.cinema.engine.CinemaPlaybackOutput
import de.faserf.cinema.engine.ShaderPresetManager
import de.faserf.cinema.engine.mpv.AudioChannels
import de.faserf.cinema.engine.mpv.CinemaSubtitleFontAssets
import de.faserf.cinema.engine.mpv.Downmix
import de.faserf.cinema.engine.mpv.EngineState
import de.faserf.cinema.engine.mpv.LoadRequest
import de.faserf.cinema.engine.mpv.MpvVideoView
import de.faserf.cinema.engine.mpv.ShaderPreset as EngineShaderPreset
import de.faserf.cinema.engine.mpv.ShaderRenderer
import de.faserf.cinema.engine.mpv.SubtitleStyle
import de.faserf.cinema.engine.mpv.TrackInfo
import de.faserf.cinema.engine.mpv.VideoLayout
import de.faserf.cinema.state.CinemaOfflineStore
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinema.state.CinemaSettingsStore
import de.faserf.cinema.state.CinemaVaultManager
import de.faserf.cinema.watchnext.CinemaWatchNextSyncWorker
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaSegmentType
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.api.TrickplayManifest
import de.faserf.cinemaproto.settings.AudioChannelLimit
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.cinemaproto.settings.TrackMemoryEntry
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Owns dual-engine (MPV default + Media3 fallback) playback orchestration, subtitle sidecar
 * fetching, track memory, trickplay cropping, skip segments, next-episode autoplay, cast handoff,
 * and offline/online progress reporting for [CinemaPlayerActivity].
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

    var mpvEngine: CinemaMpvEngine? = null
        private set
    var media3Player: CinemaMedia3Player? = null
        private set
    var mpvView: MpvVideoView? = null
        private set
    var media3View: SurfaceView? = null
        private set
    lateinit var playbackOutput: CinemaPlaybackOutput
        private set
    private lateinit var shaderManager: ShaderPresetManager
    lateinit var ambientLighting: AmbientLightingController
        private set

    private var activeRequest: CinemaPlayerLaunchRequest? = null
    private var activeClient: MediaServerApiClient? = null
    private var activeResolvedItemId: String? = null
    private var activeMediaSourceId: String? = null
    private var activePlaySessionId: String? = null
    private var activeLiveChannelId: String? = null
    private var activeSeriesId: String? = null
    private var activeTrickplay: TrickplayManifest? = null
    private var activeStreamUrl: String? = null
    private var activeAudioStreamIndex: Int? = null
    private var activeSubtitleStreamIndex: Int? = null
    private var tracksAppliedForItemId: String? = null
    private var nextEpisodeFetchedForItemId: String? = null
    private var nextEpisodeCancelled: Boolean = false
    private var lastReportedPaused: Boolean = false
    private var progressJob: Job? = null
    private var sleepJob: Job? = null
    private var nextEpisodeCountdownJob: Job? = null

    fun initEngines() {
        val s = settingsStore.current
        val fonts = CinemaSubtitleFontAssets.extract(context)
        CinemaPlaybackDiagnostics.read(context)
        val engine = CinemaMpvEngine(context = context, config = settingsStore.toEngineConfig(), tv = isTvMode, subtitleFonts = fonts)
        mpvEngine = engine
        mpvView = MpvVideoView(context).also(engine::attach)
        playbackOutput = CinemaPlaybackOutput(context, engine.mpv, windowProvider) { sw ->
            uiState.update { it.copy(isDisplaySwitching = sw) }
        }
        shaderManager = ShaderPresetManager.forAndroid(context, ShaderRenderer.OPENGL_ES)
        ambientLighting = AmbientLightingController(engine, shaderManager.shaderFiles, settingsStore::setAmbientLightingEnabled, scope)
            .apply { saved = settingsStore.ambientLightingEnabled.value }
        val channels = when (s.audioChannelLimit) {
            AudioChannelLimit.AUTO -> AudioChannels.AUTO
            AudioChannelLimit.SURROUND_5_1 -> AudioChannels.SURROUND_51
            AudioChannelLimit.STEREO -> AudioChannels.STEREO
        }
        engine.setAudioChannels(channels, if (s.centerChannelBoostDb > 0.0) Downmix.CENTER_BOOST else Downmix.DEFAULT)
        engine.setCenterChannelBoost(s.centerChannelBoostDb)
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
                marginX = s.subtitleMarginHorizontal,
                alignY = s.subtitleAnchor.wireName,
                scale = s.subtitleRenderScale,
                assOverride = s.subtitleAssOverride.wireName,
            ),
        )
        engine.setListener(::onEngineState)

        if (useMedia3Engine) {
            val m3 = CinemaMedia3Player(context, coordinator.httpClient)
            media3View = SurfaceView(context).also(m3::attach)
            m3.setListener(::onEngineState)
            media3Player = m3
        }
    }

    fun handleLaunch(req: CinemaPlayerLaunchRequest) {
        activeRequest = req; dismissedSkipIds.clear()
        tracksAppliedForItemId = null; nextEpisodeFetchedForItemId = null; nextEpisodeCancelled = false
        nextEpisodeCountdownJob?.cancel()
        uiState.update { it.copy(title = req.title.orEmpty(), isLive = req.isLive, isLoading = true, error = null, nextEpisodePrompt = null) }
        scope.launch {
            try {
                if (!req.localFilePath.isNullOrBlank()) playLocalFile(req) else playRemote(req)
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
        activeStreamUrl = path
        activeResolvedItemId = req.itemId
        dispatchLoad(LoadRequest(url = path, title = req.title, startSeconds = req.startMs / 1000.0))
        onUpdateMediaSession(req.title.orEmpty(), "", true, false, req.startMs, 1f, false)
        uiState.update { it.copy(isLoading = false, fileInfoSummary = "Offline file") }
    }

    private suspend fun playRemote(req: CinemaPlayerLaunchRequest) {
        when (val outcome = CinemaPlayerMediaLoader.resolveRemote(req, vaultManager, settingsStore, playbackOutput, isTvMode, context)) {
            is RemoteLoadOutcome.LaunchExternal -> onLaunchExternal(outcome.url, outcome.title, outcome.packageName)
            is RemoteLoadOutcome.LiveReady -> {
                activeClient = outcome.client; activeLiveChannelId = outcome.channelId
                activeStreamUrl = outcome.loadRequest.url
                dispatchLoad(outcome.loadRequest)
                onUpdateMediaSession(req.title.orEmpty(), "Live TV", true, false, 0L, 1f, false)
                uiState.update { it.copy(isLoading = false, isLive = true, fileInfoSummary = "Live TV HLS") }
            }
            is RemoteLoadOutcome.ItemReady -> {
                activeClient = outcome.client; activeResolvedItemId = outcome.resolvedItemId
                activeMediaSourceId = outcome.mediaSourceId; activePlaySessionId = outcome.playSessionId
                activeSeriesId = outcome.seriesId; activeTrickplay = outcome.trickplayManifest
                activeStreamUrl = outcome.loadRequest.url
                dispatchLoad(outcome.loadRequest)
                val savedAud = syncOffsetStore.resolveOffset(true, outcome.resolvedItemId, outcome.seriesId)
                val savedSub = syncOffsetStore.resolveOffset(false, outcome.resolvedItemId, outcome.seriesId)
                if (savedAud != 0) mpvEngine?.setAudioDelay(savedAud / 1000.0)
                if (savedSub != 0) mpvEngine?.setSubtitleDelay(savedSub / 1000.0)
                onUpdateMediaSession(outcome.title, outcome.subtitle, true, false, req.startMs, 1f, false)
                uiState.update {
                    it.copy(
                        title = outcome.title, subtitle = outcome.subtitle, isLoading = false,
                        chapters = outcome.chapters, segments = outcome.segments,
                        trickplayAuthHeaders = outcome.authHeaders, fileInfoSummary = outcome.fileInfoSummary,
                        activeShader = settingsStore.current.shaderPreset,
                        audioOffsetMs = savedAud, subtitleOffsetMs = savedSub,
                    )
                }
                fetchAndAttachExternalSubtitles(outcome.loadRequest.url, outcome.authHeaders, outcome.externalSubtitles)
                outcome.client.playback.reportPlaying(outcome.resolvedItemId, outcome.mediaSourceId, outcome.playSessionId, req.startMs, isPaused = false)
                startProgressLoop()
            }
        }
    }

    private fun dispatchLoad(request: LoadRequest) {
        if (useMedia3Engine) media3Player?.load(request) else mpvEngine?.load(request)
    }

    private fun fetchAndAttachExternalSubtitles(streamUrl: String, headers: Map<String, String>, subs: List<ExternalSubtitleDescriptor>) {
        if (subs.isEmpty()) return
        scope.launch {
            for (sub in subs) {
                val localPath = sidecarFetcher.fetch(sub.url, streamUrl, headers) ?: continue
                if (useMedia3Engine) media3Player?.addExternalSubtitle(localPath, sub.title, sub.language)
                else mpvEngine?.addExternalSubtitle(localPath, sub.title, sub.language, select = sub.isDefault)
            }
        }
    }

    private fun onEngineState(state: EngineState) {
        val posMs = (state.positionSeconds * 1000.0).toLong().coerceAtLeast(0L)
        val durMs = (state.durationSeconds * 1000.0).toLong().coerceAtLeast(0L)
        if (state.loaded && !useMedia3Engine) ambientLighting.onFirstFrame()
        if (state.tracks.isNotEmpty()) maybeApplyPreferredAndRememberedTracks(state.tracks)

        val s = settingsStore.current
        val skip = CinemaPlayerStateLogic.activeSkipPrompt(posMs, uiState.value.segments, dismissedSkipIds, s.skipIntroMode, s.skipCreditsMode)
        if (CinemaPlayerStateLogic.shouldAutoSkipNow(skip) && skip != null) {
            dismissedSkipIds.add(skip.segment.id); seekToMs(skip.segment.endPositionMs)
        }
        val inOutro = uiState.value.segments.any { it.type == MediaSegmentType.OUTRO && posMs >= it.startPositionMs }
        if ((state.eof || inOutro) && !nextEpisodeCancelled && activeSeriesId != null) maybePromptNextEpisode()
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

    private fun maybeApplyPreferredAndRememberedTracks(tracks: List<TrackInfo>) {
        val itemId = activeResolvedItemId ?: return
        if (tracksAppliedForItemId == itemId) return
        tracksAppliedForItemId = itemId
        val serverId = activeClient?.serverId ?: return
        val remembered = settingsStore.resolveTrackSelection(serverId, itemId, activeSeriesId)
        val s = settingsStore.current
        if (remembered?.audioStreamIndex != null) selectAudio(remembered.audioStreamIndex!!.toLong())
        else if (s.audioPreferredLanguage.isNotBlank()) tracks.firstOrNull { it.type == "audio" && it.language.equals(s.audioPreferredLanguage, ignoreCase = true) }?.let { selectAudio(it.id) }
        if (remembered?.subtitleStreamIndex != null) selectSubtitle(remembered.subtitleStreamIndex!!.toLong())
        else if (s.subtitlePreferredLanguage.isNotBlank()) tracks.firstOrNull { it.type == "sub" && it.language.equals(s.subtitlePreferredLanguage, ignoreCase = true) }?.let { selectSubtitle(it.id) }
        remembered?.playbackSpeed?.let(::setSpeed)
    }

    private fun maybePromptNextEpisode() {
        val itemId = activeResolvedItemId ?: return; val seriesId = activeSeriesId ?: return; val client = activeClient ?: return
        if (nextEpisodeFetchedForItemId == itemId) return
        nextEpisodeFetchedForItemId = itemId
        scope.launch {
            val nextEp = CinemaPlayerRemoteOps.resolveNextEpisode(client, seriesId, itemId) ?: return@launch
            if (!settingsStore.current.autoPlayNextEpisode) {
                uiState.update { it.copy(nextEpisodePrompt = NextEpisodePrompt(nextEp, countdownSeconds = 0)) }; return@launch
            }
            nextEpisodeCountdownJob?.cancel()
            nextEpisodeCountdownJob = launch {
                for (sec in 10 downTo 1) {
                    uiState.update { it.copy(nextEpisodePrompt = NextEpisodePrompt(nextEp, countdownSeconds = sec)) }
                    delay(1_000L)
                }
                if (!nextEpisodeCancelled) launchEpisode(nextEp)
            }
        }
    }

    fun advanceToNextEpisode() { uiState.value.nextEpisodePrompt?.episode?.let { nextEpisodeCountdownJob?.cancel(); launchEpisode(it) } }
    fun cancelNextEpisode() { nextEpisodeCancelled = true; nextEpisodeCountdownJob?.cancel(); uiState.update { it.copy(nextEpisodePrompt = null) } }
    private fun launchEpisode(ep: MediaItem) {
        reportPlayState(stopped = true)
        handleLaunch(CinemaPlayerLaunchRequest(serverId = ep.serverId, itemId = ep.id, title = ep.name))
    }

    fun searchRemoteSubtitles(lang: String) {
        val client = activeClient ?: return; val itemId = activeResolvedItemId ?: return
        uiState.update { it.copy(isSearchingSubtitles = true) }
        scope.launch {
            val results = CinemaPlayerRemoteOps.searchSubtitles(client, itemId, lang)
            uiState.update { it.copy(isSearchingSubtitles = false, remoteSubtitles = results) }
        }
    }

    fun downloadRemoteSubtitle(subtitleId: String) {
        val client = activeClient ?: return; val itemId = activeResolvedItemId ?: return
        scope.launch {
            if (CinemaPlayerRemoteOps.downloadRemoteSubtitle(client, itemId, subtitleId)) {
                uiState.update { it.copy(remoteSubtitles = emptyList()) }
            }
        }
    }

    fun setPaused(paused: Boolean) {
        if (useMedia3Engine) media3Player?.setPaused(paused) else mpvEngine?.setPaused(paused)
        publishDreamPlayback(isPaused = paused, stopped = false)
    }
    fun togglePlayPause() = setPaused(!uiState.value.isPaused)
    fun seekByMs(deltaMs: Long) = seekToMs((uiState.value.positionMs + deltaMs).coerceAtLeast(0L))
    fun seekToMs(posMs: Long) { if (useMedia3Engine) media3Player?.seek(posMs / 1000.0) else mpvEngine?.seek(posMs / 1000.0, exact = false) }
    fun selectAudio(id: Long) { activeAudioStreamIndex = id.toInt(); if (useMedia3Engine) media3Player?.selectAudioTrack(id) else mpvEngine?.selectAudioTrack(id); persistTrackChoice(audioIdx = id.toInt()) }
    fun selectSubtitle(id: Long?) { activeSubtitleStreamIndex = id?.toInt(); if (useMedia3Engine) media3Player?.selectSubtitleTrack(id) else mpvEngine?.selectSubtitleTrack(id); persistTrackChoice(subIdx = id?.toInt()) }
    fun dismissActiveSkip() { uiState.value.activeSkip?.let { dismissedSkipIds.add(it.segment.id) }; uiState.update { it.copy(activeSkip = null) } }
    fun executeActiveSkip() { uiState.value.activeSkip?.let { dismissedSkipIds.add(it.segment.id); seekToMs(it.segment.endPositionMs) } }
    fun toggleAmbientGlow() { ambientLighting.toggle().let { on -> uiState.update { it.copy(ambientGlowEnabled = on) } } }
    fun playCurrentExternally() { activeStreamUrl?.let { setPaused(true); onLaunchExternal(it, uiState.value.title, settingsStore.current.externalPlayerPackage) } }

    fun updateScrubPreview(previewMs: Long?) {
        val crop = previewMs?.let { CinemaPlayerIntentBuilder.buildTrickplayCrop(activeClient?.transport?.currentBaseUrl, activeTrickplay, it, activeClient?.config?.token) }
        uiState.update { it.copy(scrubPreviewMs = previewMs, trickplayCrop = crop, trickplayUrl = crop?.tileUrl) }
    }

    fun setSpeed(speed: Double) {
        val c = CinemaPlayerStateLogic.clampSpeed(speed)
        if (useMedia3Engine) media3Player?.setSpeed(c) else mpvEngine?.setSpeed(c)
        uiState.update { it.copy(speed = c) }; persistTrackChoice(speed = c)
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
    fun selectQuality(qualityId: String) { uiState.update { it.copy(activeQualityId = qualityId) } }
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

    fun buildUniversalHandoffPayload(): UniversalHandoffPayload? {
        val server = activeClient?.config ?: return null
        val req = activeRequest ?: return null
        val state = uiState.value
        val isLive = req.isLive && !req.channelId.isNullOrBlank()
        val itemId = if (isLive) req.channelId else activeResolvedItemId ?: return null
        val baseUrl = server.normalizedBaseUrls.firstOrNull()?.trimEnd('/').orEmpty()
        val artworkUrl = if (baseUrl.isNotBlank() && !itemId.isNullOrBlank()) "$baseUrl/Items/$itemId/Images/Primary" else ""
        return UniversalHandoffPayload(
            kind = if (isLive) HandoffContentKind.LIVE_TV else HandoffContentKind.CINEMA_VIDEO,
            title = state.title.ifBlank { req.title.orEmpty().ifBlank { if (isLive) "Live TV" else "Cinema" } },
            subtitle = state.subtitle,
            artworkUrl = artworkUrl,
            streamUrl = activeStreamUrl.orEmpty(),
            contentType = if (isLive) "application/x-mpegURL" else "video/mp4",
            positionMs = if (isLive) 0L else state.positionMs.coerceAtLeast(0L),
            durationMs = state.durationMs.coerceAtLeast(0L),
            isPlaying = !state.isPaused,
            serverId = server.id,
            itemId = itemId,
            mediaSourceId = activeMediaSourceId,
            audioStreamIndex = activeAudioStreamIndex,
            subtitleStreamIndex = activeSubtitleStreamIndex,
            virtualAppId = "cinema",
        )
    }

    fun openCastHandoff() {
        val bridge = UniversalHandoffBridgeHost.instance
        if (bridge != null) {
            val payload = buildUniversalHandoffPayload() ?: return
            bridge.requestHandoff(payload, payload.title)
            return
        }
        val peer = coordinator.castPeerRegistry.peers.value.firstOrNull() ?: return
        val server = activeClient?.config ?: return; val req = activeRequest ?: return
        val castItem = when {
            req.isLive && !req.channelId.isNullOrBlank() -> CastItem.LiveTv(req.channelId, req.channelNumber)
            activeResolvedItemId != null -> CastItem.Video(
                itemId = activeResolvedItemId!!,
                startMs = uiState.value.positionMs,
                mediaSourceId = activeMediaSourceId,
                audioStreamIndex = activeAudioStreamIndex,
                subtitleStreamIndex = activeSubtitleStreamIndex,
                streamUrl = activeStreamUrl,
                title = uiState.value.title.takeIf { it.isNotBlank() },
            )
            else -> return
        }
        coordinator.castItemToPeer(peer, server, castItem).onSuccess { setPaused(true) }
    }

    fun startTogetherMode() {
        val bridge = UniversalHandoffBridgeHost.instance ?: return
        val req = activeRequest ?: return
        val isLive = req.isLive && !req.channelId.isNullOrBlank()
        val itemId = if (isLive) req.channelId.orEmpty() else activeResolvedItemId.orEmpty()
        if (itemId.isBlank()) return
        bridge.startTogetherRoom(
            mediaKind = if (isLive) "live_tv" else "cinema",
            itemId = itemId,
            title = uiState.value.title.ifBlank { req.title.orEmpty().ifBlank { "Cinema" } },
            positionMs = if (isLive) 0L else uiState.value.positionMs.coerceAtLeast(0L),
        )
    }

    private fun persistTrackChoice(audioIdx: Int? = null, subIdx: Int? = null, speed: Double? = null) {
        val serverId = activeClient?.serverId ?: return; val itemId = activeResolvedItemId ?: return
        val prev = settingsStore.resolveTrackSelection(serverId, itemId, activeSeriesId) ?: TrackMemoryEntry()
        settingsStore.rememberTrackSelection(serverId, itemId, activeSeriesId, prev.copy(audioStreamIndex = audioIdx ?: prev.audioStreamIndex, subtitleStreamIndex = subIdx ?: prev.subtitleStreamIndex, playbackSpeed = speed ?: prev.playbackSpeed, updatedAtEpochMs = System.currentTimeMillis()))
    }

    private fun startProgressLoop() {
        progressJob?.cancel()
        progressJob = scope.launch { while (true) { delay(10_000L); reportPlayState(stopped = false) } }
    }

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
            val watched = durMs > 0L && posMs >= (durMs * 0.9).toLong()
            offlineStore.enqueueWatchedMutation(srvId, itemId, played = if (watched) true else null, positionMs = posMs)
            return
        }
        val client = activeClient ?: return; val itemId = activeResolvedItemId ?: return
        val sourceId = activeMediaSourceId ?: itemId
        scope.launch {
            if (req?.isLive == true && stopped) {
                CinemaPlayerRemoteOps.closeLiveStream(client, activeLiveChannelId); return@launch
            }
            try {
                if (stopped) client.playback.reportStopped(itemId, sourceId, activePlaySessionId, posMs)
                else client.playback.reportProgress(itemId, sourceId, activePlaySessionId, posMs, paused)
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                FaserfLogger.w(TAG, "Queued offline progress fallback for $itemId", ex)
                offlineStore.enqueueWatchedMutation(client.serverId, itemId, played = null, positionMs = posMs)
            }
        }
    }

    fun release() {
        progressJob?.cancel(); sleepJob?.cancel(); nextEpisodeCountdownJob?.cancel()
        reportPlayState(stopped = true)
        if (::playbackOutput.isInitialized) playbackOutput.restore()
        mpvEngine?.release(); media3Player?.release(); coordinator.close()
    }

    companion object { private const val TAG = "CinemaPlayerController" }
}
