// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.os.Build
import android.util.Rational
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import de.faserf.cinema.engine.AmbientLightingController
import de.faserf.cinema.engine.CinemaEngineConfig
import de.faserf.cinema.engine.CinemaMpvEngine
import de.faserf.cinema.engine.CinemaPlaybackOutput
import de.faserf.cinema.engine.ShaderPresetManager
import de.faserf.cinema.engine.mpv.LoadRequest
import de.faserf.cinema.engine.mpv.MpvVideoView
import de.faserf.cinema.engine.mpv.PlayerEngineListener
import de.faserf.videoengine.SponsorAction
import de.faserf.videoengine.VideoAudioTrack
import de.faserf.videoengine.VideoCaptionTrack
import de.faserf.videoengine.VideoPlaybackBundle
import de.faserf.videoengine.VideoPlayerEngineMode
import de.faserf.videoengine.VideoSettingsConfig
import de.faserf.videoengine.enhancements.SponsorBlockClient
import de.faserf.videohub.R
import de.faserf.videohub.VideoHubController
import de.faserf.videohub.VideoHubDesign
import de.faserf.videohub.VideoHubUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/**
 * Adaptive Dual-Engine Video Player (Media3 ExoPlayer default + optional libmpv via `:core:cinema-engine`),
 * with 9-category SponsorBlock auto-skip/Undo, PiP, touch gestures, Quick Drawer, and Social Sheets.
 */
@Composable
fun NativeVideoPlayerScreen(
    controller: VideoHubController,
    state: VideoHubUiState,
    bundle: VideoPlaybackBundle,
    isTv: Boolean,
    onBack: () -> Unit,
    onVideoEnded: (() -> Unit)? = null,
    onPlayAudioOnly: ((videoId: String, title: String, streamUrl: String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    val scope = rememberCoroutineScope()
    val settings = state.videoSettings
    val useLibMpv = settings.playerEngine == VideoPlayerEngineMode.LIBMPV

    var isPlaying by remember { mutableStateOf(true) }
    var positionMs by remember { mutableLongStateOf(state.activeStartSeconds * 1000L) }
    var durationMs by remember { mutableLongStateOf(bundle.durationSec.coerceAtLeast(0L) * 1000L) }
    var videoWidth by remember { mutableIntStateOf(0) }
    var videoHeight by remember { mutableIntStateOf(0) }
    var showControls by remember { mutableStateOf(true) }
    var selectedAudioTrack by remember(bundle.videoId) {
        mutableStateOf<VideoAudioTrack?>(bundle.audioTracks.firstOrNull { it.isOriginal } ?: bundle.audioTracks.firstOrNull())
    }
    var selectedCaption by remember(bundle.videoId) { mutableStateOf<VideoCaptionTrack?>(null) }
    var skippedUuids by remember(bundle.videoId) { mutableStateOf(emptySet<String>()) }
    var lastSkipOriginMs by remember(bundle.videoId) { mutableStateOf<Long?>(null) }
    var gestureHudText by remember { mutableStateOf<String?>(null) }

    val primaryStreamUrl = remember(bundle, settings.maxResolution, settings.preferredCodec) { selectBestStreamUrl(bundle, settings) }
    val trackSelector = remember { DefaultTrackSelector(context) }
    val exoPlayer = remember(useLibMpv) { if (useLibMpv) null else ExoPlayer.Builder(context).setTrackSelector(trackSelector).build() }
    val mpvEngine = remember(useLibMpv) {
        if (!useLibMpv) null else CinemaMpvEngine(
            context, CinemaEngineConfig(hdrEnabled = settings.forceHdr, matchFrameRate = settings.afrEnabled, ambientLightingEnabled = settings.ambientGlow), isTv,
        )
    }

    fun seekToMs(targetMs: Long) {
        val clamped = targetMs.coerceAtLeast(0L).let { if (durationMs > 0L) it.coerceAtMost(durationMs) else it }
        positionMs = clamped
        exoPlayer?.seekTo(clamped)
        mpvEngine?.seek(clamped / 1000.0, exact = true)
    }

    LaunchedEffect(exoPlayer, primaryStreamUrl, selectedCaption, settings.maxResolution, settings.preferredCodec, settings.forceOriginalAudio, settings.preferredAudioLanguage) {
        val player = exoPlayer ?: return@LaunchedEffect
        if (primaryStreamUrl.isBlank()) return@LaunchedEffect
        val maxH = settings.maxResolution.filter(Char::isDigit).toIntOrNull() ?: if (settings.force4k) 2160 else Int.MAX_VALUE
        val pb = trackSelector.buildUponParameters().setMaxVideoSize(Int.MAX_VALUE, maxH)
        when (settings.preferredCodec.lowercase()) {
            "av01" -> "video/av01"; "vp9" -> "video/x-vnd.on2.vp9"; "h264" -> "video/avc"; else -> null
        }?.let(pb::setPreferredVideoMimeType)
        val audioLang = settings.preferredAudioLanguage.ifBlank { if (settings.forceOriginalAudio) selectedAudioTrack?.languageCode.orEmpty() else "" }
        if (audioLang.isNotBlank()) pb.setPreferredAudioLanguage(audioLang)
        if (selectedCaption != null) pb.setPreferredTextLanguage(selectedCaption!!.languageCode).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        else pb.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        trackSelector.parameters = pb.build()

        val ds = OkHttpDataSource.Factory(OkHttpClient())
        val item = MediaItem.fromUri(primaryStreamUrl)
        val src = when {
            primaryStreamUrl.contains(".m3u8", true) -> HlsMediaSource.Factory(ds).createMediaSource(item)
            primaryStreamUrl.contains(".mpd", true) -> DashMediaSource.Factory(ds).createMediaSource(item)
            else -> DefaultMediaSourceFactory(ds).createMediaSource(item)
        }
        player.setMediaSource(src)
        player.prepare()
        if (state.activeStartSeconds > 0L) player.seekTo(state.activeStartSeconds * 1000L)
        player.playWhenReady = true
    }

    LaunchedEffect(exoPlayer, mpvEngine, settings.defaultSpeed, settings.pitchLock) {
        val spd = settings.defaultSpeed.coerceIn(0.25f, 4.0f)
        exoPlayer?.playbackParameters = PlaybackParameters(spd, if (settings.pitchLock) 1.0f else spd)
        mpvEngine?.setSpeed(spd.toDouble())
    }

    DisposableEffect(mpvEngine, primaryStreamUrl) {
        val mpv = mpvEngine ?: return@DisposableEffect onDispose {}
        val ambient = AmbientLightingController(mpv, ShaderPresetManager.forAndroid(context).shaderFiles, { on -> controller.updateSettings { it.copy(ambientGlow = on) } }, scope).apply { saved = settings.ambientGlow }
        val output = CinemaPlaybackOutput(context, mpv.mpv, window = { activity?.window })
        mpv.setListener(PlayerEngineListener { s ->
            isPlaying = !s.paused && s.loaded
            positionMs = (s.positionSeconds * 1000.0).toLong()
            if (s.durationSeconds > 0.0) durationMs = (s.durationSeconds * 1000.0).toLong()
            s.video?.let { v -> videoWidth = v.width; videoHeight = v.height; ambient.onFirstFrame() }
            if (s.eof && state.activeFinishOnEnded) onVideoEnded?.invoke()
        })
        if (primaryStreamUrl.isNotBlank()) mpv.load(LoadRequest(primaryStreamUrl, bundle.title, state.activeStartSeconds.toDouble()))
        onDispose { ambient.suspend(); output.restore(); mpv.release() }
    }

    DisposableEffect(exoPlayer) {
        val player = exoPlayer ?: return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onPlaybackStateChanged(playbackState: Int) { if (playbackState == Player.STATE_ENDED && state.activeFinishOnEnded) onVideoEnded?.invoke() }
            override fun onVideoSizeChanged(size: VideoSize) { videoWidth = size.width; videoHeight = size.height }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener); player.release() }
    }

    LaunchedEffect(bundle.videoId, bundle.sponsorSegments, settings.sponsorBlockEnabled, settings.sponsorPolicy, exoPlayer, mpvEngine) {
        while (true) {
            exoPlayer?.let { positionMs = it.currentPosition.coerceAtLeast(0L); if (it.duration > 0L) durationMs = it.duration }
            if (settings.sponsorBlockEnabled && bundle.sponsorSegments.isNotEmpty() && isPlaying) {
                val active = SponsorBlockClient.findActiveSegment(bundle.sponsorSegments, positionMs / 1000.0, settings.sponsorPolicy)
                if (active != null && active.first.uuid !in skippedUuids) {
                    val (seg, action) = active
                    val label = context.getString(sponsorCategoryLabelRes(seg.category))
                    if (action == SponsorAction.AUTO_SKIP) {
                        lastSkipOriginMs = positionMs; skippedUuids = skippedUuids + seg.uuid
                        seekToMs((seg.endSec * 1000.0).toLong())
                        controller.setActiveSponsorNotice(context.getString(R.string.video_sponsorblock_skipped, label))
                    } else if (action == SponsorAction.TOAST) {
                        skippedUuids = skippedUuids + seg.uuid
                        controller.setActiveSponsorNotice(context.getString(R.string.video_sponsorblock_notice, label))
                    }
                }
            }
            delay(250L)
        }
    }

    LaunchedEffect(state.activeSponsorNotice) { if (!state.activeSponsorNotice.isNullOrBlank()) { delay(4500L); controller.setActiveSponsorNotice(null) } }
    LaunchedEffect(gestureHudText) { if (!gestureHudText.isNullOrBlank()) { delay(900L); gestureHudText = null } }

    val enterPip: (() -> Unit)? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity != null) {
        { runCatching { activity.enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()) } }
    } else null
    val audioHandoff: (() -> Unit)? = onPlayAudioOnly?.let { cb ->
        { cb(bundle.videoId, bundle.title, bundle.audioTracks.firstOrNull()?.url.orEmpty().ifBlank { primaryStreamUrl }) }
    }

    Box(
        modifier = modifier.fillMaxSize().background(Color.Black)
            .pointerInput(settings.touchGesturesEnabled, isTv) {
                detectTapGestures(
                    onTap = { showControls = !showControls },
                    onDoubleTap = { off ->
                        if (settings.touchGesturesEnabled && !isTv) {
                            val d = if (off.x < size.width / 2f) -10_000L else 10_000L
                            seekToMs(positionMs + d)
                            gestureHudText = context.getString(R.string.video_gesture_seek, if (d > 0) "+10s" else "-10s")
                        }
                    },
                )
            }
            .pointerInput(settings.touchGesturesEnabled, isTv) {
                if (!settings.touchGesturesEnabled || isTv) return@pointerInput
                detectDragGestures { change, drag ->
                    change.consume()
                    if (kotlin.math.abs(drag.x) > kotlin.math.abs(drag.y)) {
                        seekToMs(positionMs + (drag.x * 120f).toLong())
                        gestureHudText = context.getString(R.string.video_gesture_seek, VideoHubDesign.formatDuration(positionMs))
                    } else if (change.position.x < size.width / 2f) {
                        val win = activity?.window ?: return@detectDragGestures
                        val lp = win.attributes
                        val next = ((if (lp.screenBrightness < 0f) 0.5f else lp.screenBrightness) - drag.y / 800f).coerceIn(0.05f, 1f)
                        lp.screenBrightness = next; win.attributes = lp
                        gestureHudText = context.getString(R.string.video_gesture_brightness, (next * 100).toInt())
                    } else {
                        val am = audioManager ?: return@detectDragGestures
                        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                        val step = if (drag.y < -18f) 1 else if (drag.y > 18f) -1 else 0
                        if (step != 0) {
                            val target = (am.getStreamVolume(AudioManager.STREAM_MUSIC) + step).coerceIn(0, max)
                            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                            gestureHudText = context.getString(R.string.video_gesture_volume, (target * 100) / max)
                        }
                    }
                }
            },
    ) {
        when {
            useLibMpv && mpvEngine != null -> AndroidView(factory = { MpvVideoView(it).also(mpvEngine::attach) }, onRelease = { mpvEngine.detach(it) }, modifier = Modifier.fillMaxSize())
            exoPlayer != null -> AndroidView(factory = { SurfaceView(it).also(exoPlayer::setVideoSurfaceView) }, modifier = Modifier.fillMaxSize())
            else -> Text(text = stringResource(R.string.video_resolving_stream), color = Color.White, fontSize = 14.sp, modifier = Modifier.align(Alignment.Center))
        }

        VideoPlayerOverlay(
            bundle = bundle,
            engineLabel = stringResource(if (useLibMpv) R.string.video_libmpv_active else R.string.video_engine_media3),
            videoWidth = videoWidth, videoHeight = videoHeight, isPlaying = isPlaying,
            positionMs = positionMs, durationMs = durationMs, showControls = showControls,
            sponsorNotice = state.activeSponsorNotice, canUndoSkip = lastSkipOriginMs != null,
            gestureHudText = gestureHudText, showStats = settings.statsForNerds,
            onBack = onBack,
            onTogglePlayPause = { if (exoPlayer != null) { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() } else mpvEngine?.setPaused(isPlaying) },
            onSeekToMs = ::seekToMs, onSeekRelativeMs = { seekToMs(positionMs + it) },
            onUndoSkip = { lastSkipOriginMs?.let(::seekToMs); lastSkipOriginMs = null; controller.setActiveSponsorNotice(null) },
            onOpenQuickDrawer = { controller.setShowQuickDrawer(true) },
            onOpenSocialSheet = { controller.setActiveSocialSheet(VideoSocialTab.CHAPTERS) },
            onEnterPip = enterPip, onAudioOnlyHandoff = audioHandoff,
        )

        if (state.showQuickDrawer) {
            VideoPlayerQuickDrawer(
                settings = settings, audioTracks = bundle.audioTracks, captionTracks = bundle.captions,
                selectedAudioTrackId = selectedAudioTrack?.id, selectedCaptionLang = selectedCaption?.languageCode,
                onUpdateSettings = { controller.updateSettings(it) }, onSelectAudioTrack = { selectedAudioTrack = it },
                onSelectCaption = { selectedCaption = it },
                onAddBookmark = { controller.addBookmark(bundle.videoId, bundle.title, positionMs); controller.setActiveSponsorNotice(context.getString(R.string.video_bookmark_added)) },
                onAudioOnlyHandoff = audioHandoff, onDismiss = { controller.setShowQuickDrawer(false) },
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }

        state.activeSocialSheet?.let { sheet ->
            VideoSocialSheets(
                activeTab = sheet, videoId = bundle.videoId, videoTitle = bundle.title,
                currentPositionMs = positionMs, chapters = bundle.chapters, bookmarks = state.bookmarks,
                comments = state.comments, isLoadingComments = state.isLoadingComments, liveChat = state.liveChat, queue = state.queue,
                onSelectTab = controller::setActiveSocialSheet, onSeekToMs = ::seekToMs,
                onAddBookmark = { controller.addBookmark(bundle.videoId, bundle.title, positionMs, it) },
                onDeleteBookmark = controller::deleteBookmark,
                onLoadComments = { scope.launch { controller.loadComments(bundle.videoId) } },
                onPlayQueueItem = { item -> scope.launch { controller.playVideoById(item.videoId.ifBlank { item.id }) } },
                onMoveQueueItem = controller::moveQueueItem, onRemoveQueueItem = controller::removeFromQueue,
                onDismiss = { controller.setActiveSocialSheet(null) }, modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

private fun selectBestStreamUrl(bundle: VideoPlaybackBundle, settings: VideoSettingsConfig): String {
    if (bundle.hlsManifestUrl.isNotBlank()) return bundle.hlsManifestUrl
    val maxH = settings.maxResolution.filter(Char::isDigit).toIntOrNull() ?: if (settings.force4k) 2160 else 1080
    val muxed = bundle.videoStreams.filter { it.isMuxed && it.url.isNotBlank() }
    val candidates = muxed.ifEmpty { bundle.videoStreams.filter { it.url.isNotBlank() } }
    return candidates.filter { it.height in 1..maxH }.maxByOrNull { it.height }?.url ?: candidates.maxByOrNull { it.height }?.url.orEmpty()
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
