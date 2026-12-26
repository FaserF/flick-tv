// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Build
import android.util.Rational
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import de.faserf.cinema.engine.AmbientLightingController
import de.faserf.cinema.engine.CinemaEngineConfig
import de.faserf.cinema.engine.CinemaMpvEngine
import de.faserf.cinema.engine.CinemaPlaybackOutput
import de.faserf.cinema.engine.ShaderPresetManager
import de.faserf.cinema.engine.mpv.LoadRequest
import de.faserf.cinema.engine.mpv.MpvVideoView
import de.faserf.cinema.engine.mpv.PlayerEngineListener
import de.faserf.cinema.engine.mpv.VideoLayout
import de.faserf.designsystem.tv.TvDisplayQualityBridge
import de.faserf.designsystem.tv.TvPipConfig
import de.faserf.designsystem.tv.TvPipController
import de.faserf.designsystem.tv.TvPipMode
import de.faserf.designsystem.tv.selectBestDisplayMode
import de.faserf.ecosystem.platform.Android18PlatformCompat
import de.faserf.mediacore.engine.TvSpatialAudioBridge
import de.faserf.videoengine.SponsorAction
import de.faserf.videoengine.VideoAudioTrack
import de.faserf.videoengine.VideoCaptionTrack
import de.faserf.videoengine.VideoPlaybackBundle
import de.faserf.videoengine.VideoPlayerEngineMode
import de.faserf.videoengine.enhancements.SponsorBlockClient
import de.faserf.videohub.R
import de.faserf.videohub.VideoHubController
import de.faserf.videohub.VideoHubDesign
import de.faserf.videohub.VideoHubUiState
import de.faserf.videohub.player.VideoPlayerMedia3Binding.tvPlayerDpadKeys
import de.faserf.videohub.service.VideoPlaybackService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * Adaptive Dual-Engine Video Player (Media3 ExoPlayer default + optional libmpv via `:core:cinema-engine`).
 * Supports synthetic DASH / MergingMediaSource / libmpv `--audio-files` + `--sub-files`, live track
 * switching without 0ms reset, Media3 AFR/HDR/Ambient Glow/DRC/Volume Boost, conflict-free swipe zones,
 * hold-for-2x, zoom-to-fill, TV D-Pad OSD, Auto-PiP + Mini-PiP minimize, and 1-tap "Listen in Music".
 */
@OptIn(UnstableApi::class)
@Composable
fun NativeVideoPlayerScreen(
    controller: VideoHubController,
    state: VideoHubUiState,
    bundle: VideoPlaybackBundle,
    isTv: Boolean,
    onBack: () -> Unit,
    onMinimize: ((positionMs: Long) -> Unit)? = null,
    onVideoEnded: (() -> Unit)? = null,
    onPlayAudioOnly: ((videoId: String, title: String, streamUrl: String) -> Unit)? = null,
    onSwitchToMusic: ((videoId: String, positionMs: Long, handoffUri: String) -> Unit)? = null,
    onOpenChannel: ((channelId: String, channelName: String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    val scope = rememberCoroutineScope()
    val settings = state.videoSettings
    val useLibMpv = settings.playerEngine == VideoPlayerEngineMode.LIBMPV

    var isPlaying by remember { mutableStateOf(true) }
    var positionMs by remember(bundle.videoId) { mutableLongStateOf(state.activePositionMs.takeIf { it > 0L } ?: (state.activeStartSeconds * 1000L)) }
    var durationMs by remember(bundle.videoId) { mutableLongStateOf(bundle.durationSec.coerceAtLeast(0L) * 1000L) }
    var videoWidth by remember { mutableIntStateOf(0) }
    var videoHeight by remember { mutableIntStateOf(0) }
    var showControls by remember { mutableStateOf(true) }
    var showEnhancements by remember { mutableStateOf(false) }
    var scrubPreviewMs by remember { mutableStateOf<Long?>(null) }
    var zoomToFill by remember { mutableStateOf(false) }
    var drcNormalization by remember { mutableStateOf(false) }
    var volumeBoostDb by remember { mutableIntStateOf(0) }
    var loopEnabled by remember { mutableStateOf(false) }
    var abStartMs by remember { mutableStateOf<Long?>(null) }
    var abEndMs by remember { mutableStateOf<Long?>(null) }
    var sleepRemainingMin by remember { mutableStateOf<Int?>(null) }
    var sleepAtEndOfVideo by remember { mutableStateOf(false) }
    var holdSpeedBoost by remember { mutableFloatStateOf(1.0f) }
    var whitelistVersion by remember { mutableIntStateOf(0) }
    var translateToLang by remember { mutableStateOf("") }
    var transcriptCues by remember(bundle.videoId) { mutableStateOf<List<TranscriptCue>>(emptyList()) }
    var selectedAudioTrack by remember(bundle.videoId) { mutableStateOf<VideoAudioTrack?>(VideoStreamSelector.selectPreferredAudioTrack(bundle, settings, runCatching { TvSpatialAudioBridge.probe(context).tier }.getOrNull())) }
    var selectedCaption by remember(bundle.videoId) { mutableStateOf<VideoCaptionTrack?>(null) }
    var skippedUuids by remember(bundle.videoId) { mutableStateOf(emptySet<String>()) }
    var lastSkipOriginMs by remember(bundle.videoId) { mutableStateOf<Long?>(null) }
    var gestureHudText by remember { mutableStateOf<String?>(null) }
    var loadedSourcePlan by remember(bundle.videoId) { mutableStateOf<VideoSourcePlan?>(null) }
    var media3SurfaceView by remember { mutableStateOf<SurfaceView?>(null) }
    var loudnessEnhancer by remember { mutableStateOf<LoudnessEnhancer?>(null) }

    val sourcePlan = remember(bundle, settings.maxResolution, settings.preferredCodec, selectedAudioTrack) {
        VideoStreamSelector.selectSourcePlan(bundle, settings, selectedAudioTrack)
    }
    val mpdCacheFile = remember(bundle.videoId, bundle.dashManifestXml) {
        if (bundle.dashManifestXml.isNotBlank() && bundle.dashManifestXml.contains("<MPD")) {
            File(context.cacheDir, "dash_${bundle.videoId.filter { it.isLetterOrDigit() || it == '_' || it == '-' }}.mpd")
                .apply { writeText(bundle.dashManifestXml, StandardCharsets.UTF_8) }
        } else null
    }
    val primaryUrl = remember(sourcePlan, bundle, mpdCacheFile) {
        when (sourcePlan) {
            is VideoSourcePlan.Hls -> sourcePlan.manifestUrl
            is VideoSourcePlan.Progressive -> sourcePlan.url
            is VideoSourcePlan.MergingAdaptive -> sourcePlan.video.url
            is VideoSourcePlan.SyntheticDash -> mpdCacheFile?.toURI()?.toString() ?: bundle.hlsManifestUrl
            VideoSourcePlan.None -> bundle.hlsManifestUrl
        }
    }

    val trackSelector = remember { DefaultTrackSelector(context) }
    val exoPlayer = remember(useLibMpv) {
        if (useLibMpv) null else ExoPlayer.Builder(context)
            .setTrackSelector(trackSelector)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true).build()
    }
    val mpvEngine = remember(useLibMpv) {
        if (!useLibMpv) null else CinemaMpvEngine(
            context, CinemaEngineConfig(hdrEnabled = settings.forceHdr, matchFrameRate = settings.afrEnabled, ambientLightingEnabled = settings.ambientGlow), isTv,
        )
    }

    fun seekToMs(targetMs: Long) {
        val clamped = targetMs.coerceAtLeast(0L).let { if (durationMs > 0L) it.coerceAtMost(durationMs) else it }
        positionMs = clamped; exoPlayer?.seekTo(clamped); mpvEngine?.seek(clamped / 1000.0, exact = true)
    }
    fun togglePlayPause() {
        if (exoPlayer != null) { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() } else mpvEngine?.setPaused(isPlaying)
    }

    val enterPip: (() -> Unit)? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity != null) {
        {
            val mode = TvPipController.enterPip(
                activity = activity,
                config = TvPipConfig(
                    aspectWidth = 16,
                    aspectHeight = 9,
                    autoEnterEnabled = settings.pipAutoEnter,
                    seamlessResizeEnabled = true,
                    title = bundle.title,
                    isPlaying = isPlaying,
                ),
            )
            if (mode == TvPipMode.IN_APP_CORNER_DOCK) onMinimize?.invoke(positionMs)
        }
    } else null
    val listenInMusic: () -> Unit = {
        val qIds = state.queue.mapNotNull { it.videoId.ifBlank { it.id }.takeIf(String::isNotBlank) }
        val uri = VideoStreamSelector.buildMusicHandoffUri(bundle.videoId, positionMs, bundle.title, qIds)
        if (onSwitchToMusic != null) onSwitchToMusic(bundle.videoId, positionMs, uri)
        else runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { onPlayAudioOnly?.invoke(bundle.videoId, bundle.title, selectedAudioTrack?.url.orEmpty().ifBlank { primaryUrl }) }
    }

    BackHandler {
        when {
            showEnhancements -> showEnhancements = false
            state.showQuickDrawer -> controller.setShowQuickDrawer(false)
            state.activeSocialSheet != null -> controller.setActiveSocialSheet(null)
            isPlaying && onMinimize != null -> onMinimize(positionMs)
            !isTv && isPlaying && enterPip != null -> enterPip()
            else -> onBack()
        }
    }

    LaunchedEffect(exoPlayer, selectedAudioTrack, selectedCaption, settings.maxResolution, settings.preferredCodec) {
        if (exoPlayer != null) VideoPlayerMedia3Binding.applyTrackSelectorParameters(trackSelector, settings, selectedAudioTrack, selectedCaption)
    }
    LaunchedEffect(exoPlayer, bundle.videoId, sourcePlan, translateToLang) {
        val player = exoPlayer ?: return@LaunchedEffect
        if (loadedSourcePlan != null && !VideoStreamSelector.requiresSourceReload(loadedSourcePlan, sourcePlan) && translateToLang.isBlank()) return@LaunchedEffect
        val mediaSrc = VideoPlayerMedia3Binding.buildMediaSource(context, bundle, sourcePlan, mpdCacheFile, selectedCaption, translateToLang) ?: return@LaunchedEffect
        val resumeAt = player.currentPosition.takeIf { it > 0L } ?: positionMs.takeIf { it > 0L } ?: (state.activeStartSeconds * 1000L)
        loadedSourcePlan = sourcePlan
        player.setMediaSource(mediaSrc, resumeAt)
        player.prepare()
        player.playWhenReady = isPlaying
        VideoPlaybackService.updateMediaMetadata(player, bundle.title, bundle.channelName, bundle.thumbnailUrl)
    }

    LaunchedEffect(exoPlayer, mpvEngine, settings.defaultSpeed, settings.pitchLock, holdSpeedBoost) {
        val spd = (settings.defaultSpeed * holdSpeedBoost).coerceIn(0.25f, 4.0f)
        exoPlayer?.playbackParameters = PlaybackParameters(spd, if (settings.pitchLock) 1.0f else spd)
        mpvEngine?.setSpeed(spd.toDouble())
    }
    LaunchedEffect(exoPlayer, loopEnabled) { exoPlayer?.repeatMode = if (loopEnabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF }
    LaunchedEffect(exoPlayer, mpvEngine, zoomToFill) {
        exoPlayer?.videoScalingMode = if (zoomToFill) C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING else C.VIDEO_SCALING_MODE_SCALE_TO_FIT
        mpvEngine?.setVideoLayout(VideoLayout(mode = if (zoomToFill) VideoLayout.Mode.FILL else VideoLayout.Mode.FIT))
    }
    LaunchedEffect(exoPlayer, mpvEngine, drcNormalization, volumeBoostDb) {
        mpvEngine?.setAudioNormalization(drcNormalization); mpvEngine?.setCenterChannelBoost(volumeBoostDb.toDouble())
        exoPlayer?.let { p -> loudnessEnhancer = VideoMedia3HardwareHelper.updateLoudnessEnhancer(p.audioSessionId, volumeBoostDb, drcNormalization, loudnessEnhancer) }
    }
    LaunchedEffect(activity, settings.pipAutoEnter, isPlaying) { VideoMedia3HardwareHelper.configureAutoPip(activity, settings.pipAutoEnter, isPlaying) }
    LaunchedEffect(activity, settings.forceHdr, bundle.videoStreams) {
        val hdrActive = settings.forceHdr || bundle.videoStreams.any { it.isHdr }
        VideoMedia3HardwareHelper.applyWindowHdrMode(activity?.window, hdrActive)
        if (activity != null) {
            if (hdrActive) Android18PlatformCompat.enableUltraHdrIfSupported(activity.window)
            val mqCaps = runCatching { TvDisplayQualityBridge.probe(activity) }.getOrNull()
            if (mqCaps?.mediaQualityServiceAvailable == true) {
                TvDisplayQualityBridge.selectMediaQualityProfile(activity, if (hdrActive) "HDR" else "Standard")
            }
        }
    }
    LaunchedEffect(media3SurfaceView, settings.afrEnabled, exoPlayer?.videoFormat?.frameRate) {
        val targetFps = exoPlayer?.videoFormat?.frameRate ?: bundle.bestAdaptiveVideo?.fps?.toFloat() ?: 0f
        VideoMedia3HardwareHelper.applyMedia3FrameRate(media3SurfaceView?.holder?.surface, targetFps, settings.afrEnabled)
        if (settings.afrEnabled && targetFps > 1f && activity != null) {
            val best = runCatching { selectBestDisplayMode(TvDisplayQualityBridge.probe(activity).availableModes, targetFps, preferSeamless = true) }.getOrNull()
            if (best != null) {
                runCatching {
                    val attrs = activity.window.attributes
                    if (attrs.preferredDisplayModeId != best.modeId) {
                        attrs.preferredDisplayModeId = best.modeId
                        activity.window.attributes = attrs
                    }
                }
            }
        }
    }
    LaunchedEffect(mpvEngine, selectedCaption, translateToLang) {
        val mpv = mpvEngine ?: return@LaunchedEffect
        val cap = selectedCaption
        if (cap == null) mpv.selectSubtitleTrack(null)
        else VideoStreamSelector.normalizeCaptionUrl(cap, translateToLang).takeIf { it.isNotBlank() }?.let { mpv.addExternalSubtitle(it, cap.name, cap.languageCode, select = true) }
    }
    LaunchedEffect(state.activeSocialSheet, selectedCaption, translateToLang, bundle.captions) {
        if (state.activeSocialSheet == VideoSocialTab.TRANSCRIPT) {
            (selectedCaption ?: bundle.captions.firstOrNull())?.let { transcriptCues = TranscriptParser.fetchTranscript(it, translateToLang) }
        }
    }
    LaunchedEffect(state.activeSocialSheet) {
        if (state.activeSocialSheet != VideoSocialTab.LIVE_CHAT) return@LaunchedEffect
        while (true) { controller.loadLiveChat(); delay(4_000L) }
    }
    LaunchedEffect(sleepRemainingMin) {
        val mins = sleepRemainingMin ?: return@LaunchedEffect
        if (mins <= 0) { exoPlayer?.pause(); mpvEngine?.setPaused(true); isPlaying = false; sleepRemainingMin = null; return@LaunchedEffect }
        delay(60_000L); sleepRemainingMin = mins - 1
    }

    DisposableEffect(mpvEngine, primaryUrl, selectedAudioTrack) {
        val mpv = mpvEngine ?: return@DisposableEffect onDispose {}
        val ambient = AmbientLightingController(mpv, ShaderPresetManager.forAndroid(context).shaderFiles, { on -> controller.updateSettings { it.copy(ambientGlow = on) } }, scope).apply { saved = settings.ambientGlow }
        val output = CinemaPlaybackOutput(context, mpv.mpv, window = { activity?.window })
        mpv.setListener(PlayerEngineListener { s ->
            isPlaying = !s.paused && s.loaded; positionMs = (s.positionSeconds * 1000.0).toLong()
            if (s.durationSeconds > 0.0) durationMs = (s.durationSeconds * 1000.0).toLong()
            s.video?.let { v -> videoWidth = v.width; videoHeight = v.height; ambient.onFirstFrame() }
            if (s.eof) when {
                sleepAtEndOfVideo -> { mpv.setPaused(true); isPlaying = false; sleepAtEndOfVideo = false }
                loopEnabled -> seekToMs(0L)
                state.activeFinishOnEnded -> onVideoEnded?.invoke()
            }
        })
        if (primaryUrl.isNotBlank()) {
            val opts = VideoStreamSelector.buildMpvLoadOptions(sourcePlan, selectedAudioTrack, selectedCaption, bundle.captions, translateToLang, drcNormalization, volumeBoostDb)
            mpv.load(LoadRequest(primaryUrl, bundle.title, (positionMs / 1000.0).coerceAtLeast(0.0), options = opts))
        }
        onDispose { ambient.suspend(); output.restore(); mpv.release() }
    }
    DisposableEffect(exoPlayer, settings.backgroundAudioEnabled) {
        val player = exoPlayer ?: return@DisposableEffect onDispose {}
        VideoPlaybackService.attachPlayer(context, player, settings.backgroundAudioEnabled)
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    if (sleepAtEndOfVideo) { player.pause(); isPlaying = false; sleepAtEndOfVideo = false }
                    else if (!loopEnabled && state.activeFinishOnEnded) onVideoEnded?.invoke()
                }
            }
            override fun onVideoSizeChanged(size: VideoSize) { videoWidth = size.width; videoHeight = size.height }
        }
        player.addListener(listener)
        onDispose {
            VideoMedia3HardwareHelper.applyWindowHdrMode(activity?.window, false)
            runCatching { loudnessEnhancer?.release() }; loudnessEnhancer = null
            VideoPlaybackService.detachPlayer(context, player); player.removeListener(listener); player.release()
        }
    }

    LaunchedEffect(bundle.videoId, bundle.sponsorSegments, settings.sponsorBlockEnabled, settings.sponsorPolicy, exoPlayer, mpvEngine, whitelistVersion, abStartMs, abEndMs, isPlaying) {
        if (!isPlaying) return@LaunchedEffect
        while (isPlaying) {
            exoPlayer?.let { positionMs = it.currentPosition.coerceAtLeast(0L); if (it.duration > 0L) durationMs = it.duration }
            controller.updatePlaybackPosition(positionMs)
            val a = abStartMs; val b = abEndMs
            if (a != null && b != null && b > a && positionMs >= b) seekToMs(a)
            if (settings.sponsorBlockEnabled && !controller.sponsorWhitelist.isWhitelisted(bundle.channelId, bundle.channelName) && bundle.sponsorSegments.isNotEmpty() && isPlaying) {
                val active = SponsorBlockClient.findActiveSegment(bundle.sponsorSegments, positionMs / 1000.0, settings.sponsorPolicy)
                if (active != null && active.first.uuid !in skippedUuids) {
                    val (seg, action) = active
                    val label = context.getString(sponsorCategoryLabelRes(seg.category))
                    skippedUuids = skippedUuids + seg.uuid
                    if (action == SponsorAction.AUTO_SKIP) {
                        lastSkipOriginMs = positionMs; seekToMs((seg.endSec * 1000.0).toLong())
                        controller.setActiveSponsorNotice(context.getString(R.string.video_sponsorblock_skipped, label))
                    } else if (action == SponsorAction.TOAST) {
                        controller.setActiveSponsorNotice(context.getString(R.string.video_sponsorblock_notice, label))
                    }
                }
            }
            delay(250L)
        }
    }
    LaunchedEffect(state.activeSponsorNotice) { if (!state.activeSponsorNotice.isNullOrBlank()) { delay(4500L); controller.setActiveSponsorNotice(null) } }
    LaunchedEffect(gestureHudText) { if (!gestureHudText.isNullOrBlank() && holdSpeedBoost <= 1f) { delay(900L); gestureHudText = null } }

    val loopBadge = when {
        abStartMs != null && abEndMs != null -> "A-B"
        loopEnabled -> "Loop"
        sleepAtEndOfVideo -> "End"
        sleepRemainingMin != null -> "${sleepRemainingMin}m"
        holdSpeedBoost > 1f -> stringResource(R.string.video_hold_2x)
        else -> null
    }
    val audioHandoff: (() -> Unit)? = onPlayAudioOnly?.let { cb -> { cb(bundle.videoId, bundle.title, selectedAudioTrack?.url.orEmpty().ifBlank { primaryUrl }) } }
    val channelOpener: (() -> Unit)? = if (onOpenChannel != null && bundle.channelId.isNotBlank()) { { onOpenChannel(bundle.channelId, bundle.channelName) } } else null

    Box(
        modifier = modifier.fillMaxSize()
            .background(if (!useLibMpv && settings.ambientGlow) Brush.radialGradient(listOf(VideoHubDesign.AccentBrand.copy(alpha = 0.24f), Color.Black)) else Brush.verticalGradient(listOf(Color.Black, Color.Black)))
            .focusable()
            .tvPlayerDpadKeys(isTv, ::togglePlayPause, { seekToMs(positionMs + it) }, { showControls = !showControls }, { showControls = true }, { controller.setShowQuickDrawer(!state.showQuickDrawer) })
            .pointerInput(settings.touchGesturesEnabled, isTv) {
                detectTapGestures(
                    onTap = { showControls = !showControls },
                    onPress = {
                        if (!isTv) {
                            val boostJob = scope.launch { delay(320L); holdSpeedBoost = 2f; gestureHudText = context.getString(R.string.video_hold_2x) }
                            tryAwaitRelease(); boostJob.cancel()
                            if (holdSpeedBoost > 1f) { holdSpeedBoost = 1f; gestureHudText = null }
                        }
                    },
                    onDoubleTap = { off ->
                        if (settings.touchGesturesEnabled && !isTv) {
                            val d = if (off.x < size.width / 2f) -10_000L else 10_000L
                            seekToMs(positionMs + d); gestureHudText = context.getString(R.string.video_gesture_seek, if (d > 0) "+10s" else "-10s")
                        }
                    },
                )
            }
            .pointerInput(settings.touchGesturesEnabled, isTv) {
                if (!settings.touchGesturesEnabled || isTv) return@pointerInput
                var lockedAxis = PlayerDragGestureAxis.NONE; var startX = 0f; var startY = 0f
                detectDragGestures(
                    onDragStart = { off -> lockedAxis = PlayerDragGestureAxis.NONE; startX = off.x; startY = off.y },
                    onDragEnd = { lockedAxis = PlayerDragGestureAxis.NONE },
                    onDragCancel = { lockedAxis = PlayerDragGestureAxis.NONE },
                    onDrag = { change, drag ->
                        if (lockedAxis == PlayerDragGestureAxis.NONE) lockedAxis = VideoPlayerGestureZones.classifyDragAxis(startX, startY, drag.x, drag.y, size.width.toFloat(), size.height.toFloat())
                        if (lockedAxis == PlayerDragGestureAxis.NONE) return@detectDragGestures
                        change.consume()
                        VideoPlayerMedia3Binding.applyDragDelta(lockedAxis, drag.x, drag.y, context, activity, audioManager, positionMs, ::seekToMs) { gestureHudText = it }
                    },
                )
            },
    ) {
        when {
            useLibMpv && mpvEngine != null -> AndroidView(factory = { MpvVideoView(it).also(mpvEngine::attach) }, onRelease = { mpvEngine.detach(it) }, modifier = Modifier.fillMaxSize())
            exoPlayer != null -> AndroidView(
                factory = { SurfaceView(it).also { sv -> media3SurfaceView = sv; exoPlayer.setVideoSurfaceView(sv) } },
                modifier = Modifier.fillMaxSize().graphicsLayer { val s = if (zoomToFill) 1.18f else 1f; scaleX = s; scaleY = s },
            )
            else -> Text(stringResource(R.string.video_resolving_stream), color = Color.White, fontSize = 14.sp, modifier = Modifier.align(Alignment.Center))
        }

        VideoPlayerOverlay(
            bundle = bundle, engineLabel = stringResource(if (useLibMpv) R.string.video_libmpv_active else R.string.video_engine_media3),
            videoWidth = videoWidth, videoHeight = videoHeight, isPlaying = isPlaying, positionMs = positionMs, durationMs = durationMs,
            showControls = showControls, zoomToFill = zoomToFill, sponsorNotice = state.activeSponsorNotice, canUndoSkip = lastSkipOriginMs != null,
            gestureHudText = gestureHudText, showStats = settings.statsForNerds,
            onBack = { if (isPlaying && onMinimize != null) onMinimize(positionMs) else onBack() },
            onTogglePlayPause = ::togglePlayPause, onSeekToMs = ::seekToMs, onSeekRelativeMs = { seekToMs(positionMs + it) },
            onToggleZoomFill = { zoomToFill = !zoomToFill },
            onUndoSkip = { lastSkipOriginMs?.let(::seekToMs); lastSkipOriginMs = null; controller.setActiveSponsorNotice(null) },
            onOpenQuickDrawer = { controller.setShowQuickDrawer(true) }, onOpenSocialSheet = { controller.setActiveSocialSheet(VideoSocialTab.CHAPTERS) },
            onOpenEnhancements = { showEnhancements = true }, onOpenChannel = channelOpener,
            onEnterPip = enterPip, onAudioOnlyHandoff = audioHandoff, onListenInMusic = listenInMusic,
            scrubPreviewMs = scrubPreviewMs, onScrubPreviewChanged = { scrubPreviewMs = it }, loopBadgeText = loopBadge,
        )

        if (state.showQuickDrawer) {
            VideoPlayerQuickDrawer(
                settings = settings, audioTracks = bundle.audioTracks, captionTracks = bundle.captions,
                selectedAudioTrackId = selectedAudioTrack?.id, selectedCaptionLang = selectedCaption?.languageCode,
                translateToLang = translateToLang, zoomToFill = zoomToFill, drcNormalization = drcNormalization, volumeBoostDb = volumeBoostDb,
                onUpdateSettings = { controller.updateSettings(it) }, onSelectAudioTrack = { selectedAudioTrack = it },
                onSelectCaption = { selectedCaption = it }, onSelectTranslateLang = { translateToLang = it },
                onToggleZoomFill = { zoomToFill = it }, onToggleDrcNormalization = { drcNormalization = it }, onSelectVolumeBoostDb = { volumeBoostDb = it },
                onAddBookmark = { controller.addBookmark(bundle.videoId, bundle.title, positionMs); controller.setActiveSponsorNotice(context.getString(R.string.video_bookmark_added)) },
                onAudioOnlyHandoff = audioHandoff, onDismiss = { controller.setShowQuickDrawer(false) }, modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
        if (showEnhancements) {
            VideoPlayerEnhancementsSheet(
                videoId = bundle.videoId, channelId = bundle.channelId, channelName = bundle.channelName,
                positionMs = positionMs, durationMs = durationMs, segments = bundle.sponsorSegments,
                loopEnabled = loopEnabled, abStartMs = abStartMs, abEndMs = abEndMs, sleepRemainingMin = sleepRemainingMin,
                sleepAtEndOfVideo = sleepAtEndOfVideo, whitelist = controller.sponsorWhitelist,
                onToggleLoop = { loopEnabled = it }, onSetAbStart = { abStartMs = it }, onSetAbEnd = { abEndMs = it },
                onStartSleepTimer = { sleepRemainingMin = it }, onToggleSleepAtEnd = { sleepAtEndOfVideo = it },
                onWhitelistChanged = { whitelistVersion++ }, onDismiss = { showEnhancements = false }, modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
        state.activeSocialSheet?.let { sheet ->
            VideoSocialSheets(
                activeTab = sheet, videoId = bundle.videoId, videoTitle = bundle.title, currentPositionMs = positionMs,
                chapters = bundle.chapters, transcriptCues = transcriptCues, bookmarks = state.bookmarks,
                comments = state.comments, commentReplies = state.commentReplies, isLoadingComments = state.isLoadingComments,
                liveChat = state.liveChat, queue = state.queue,
                onSelectTab = controller::setActiveSocialSheet, onSeekToMs = ::seekToMs,
                onAddBookmark = { controller.addBookmark(bundle.videoId, bundle.title, positionMs, it) }, onDeleteBookmark = controller::deleteBookmark,
                onLoadComments = { scope.launch { controller.loadComments(bundle.videoId) } },
                onLoadCommentReplies = { c -> scope.launch { controller.loadCommentReplies(bundle.videoId, c) } },
                onRefreshLiveChat = { scope.launch { controller.loadLiveChat() } },
                onPlayQueueItem = { item -> scope.launch { controller.playVideoById(item.videoId.ifBlank { item.id }) } },
                onMoveQueueItem = controller::moveQueueItem, onRemoveQueueItem = controller::removeFromQueue,
                onDismiss = { controller.setActiveSocialSheet(null) }, modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
