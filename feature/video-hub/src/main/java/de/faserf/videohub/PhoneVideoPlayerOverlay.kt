package de.faserf.videohub

import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Native Media3/ExoPlayer In-App Video Player for smartphones with:
 * - Automatic Media Hub / Piped stream resolution + SponsorBlock segment skipping
 * - Background audio toggle & Android System Picture-in-Picture (with API 31+ auto-enter)
 * - Automatic seamless fallback to SmartTube / NewPipe / ReVanced / YouTube when unresolved
 */
@OptIn(UnstableApi::class)
@Composable
fun PhoneVideoPlayerOverlay(
    item: VideoHubItem,
    mediaHubUrl: String = "",
    mediaHubToken: String = "",
    sponsorBlockEnabled: Boolean = true,
    onFallbackExternal: (VideoHubItem) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val activity = remember(context) { VideoPipHelper.findActivity(context) }
    val lifecycleOwner = LocalLifecycleOwner.current

    var retryKey by remember { mutableIntStateOf(0) }
    var resolved by remember(item.id, retryKey) { mutableStateOf<ResolvedVideoStream?>(null) }
    var resolving by remember(item.id, retryKey) { mutableStateOf(true) }
    var errorMsg by remember(item.id, retryKey) { mutableStateOf<String?>(null) }
    var controlsVisible by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var backgroundAudio by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(item.durationMs) }
    var toastMsg by remember { mutableStateOf("") }
    var lastSkippedMs by remember { mutableLongStateOf(-1L) }

    LaunchedEffect(item.id, retryKey) {
        resolving = true
        errorMsg = null
        val target = item.watchUrl.ifBlank { item.videoId.ifBlank { item.id } }
        val stream = VideoStreamResolver.resolve(target, mediaHubUrl, mediaHubToken)
        resolving = false
        if (stream == null) {
            onFallbackExternal(item)
            onDismiss()
        } else {
            resolved = stream
            if (stream.durationMs > 0L) durationMs = stream.durationMs
        }
    }

    val activeStream = resolved
    val exoPlayer = remember(activeStream?.streamUrl, retryKey) {
        if (activeStream == null) return@remember null
        val dsFactory = OkHttpDataSource.Factory(phoneVideoPlayerHttp).apply {
            if (activeStream.headers.isNotEmpty()) setDefaultRequestProperties(activeStream.headers)
        }
        val mime = when {
            activeStream.mimeType.isNotBlank() -> activeStream.mimeType
            activeStream.streamUrl.contains(".m3u8", ignoreCase = true) -> MimeTypes.APPLICATION_M3U8
            activeStream.streamUrl.contains(".mpd", ignoreCase = true) -> MimeTypes.APPLICATION_MPD
            else -> null
        }
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dsFactory))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                setMediaItem(MediaItem.Builder().setUri(activeStream.streamUrl).apply { if (mime != null) setMimeType(mime) }.build())
                playWhenReady = true
                prepare()
            }
    }

    DisposableEffect(exoPlayer) {
        val player = exoPlayer ?: return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                VideoPipHelper.updateAutoEnter(activity, enabled = playing && !backgroundAudio)
            }
            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY && player.duration > 0L) durationMs = player.duration
            }
            override fun onPlayerError(error: PlaybackException) {
                errorMsg = error.localizedMessage ?: "Playback failed (${error.errorCodeName})"
                controlsVisible = true
            }
        }
        player.addListener(listener)
        onDispose {
            VideoPipHelper.updateAutoEnter(activity, enabled = false)
            player.removeListener(listener)
            player.release()
        }
    }

    DisposableEffect(lifecycleOwner, exoPlayer, backgroundAudio) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && !backgroundAudio && activity?.isInPictureInPictureMode != true) {
                exoPlayer?.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(exoPlayer, activeStream, sponsorBlockEnabled) {
        val player = exoPlayer ?: return@LaunchedEffect
        while (true) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            if (player.duration > 0L) durationMs = player.duration
            if (sponsorBlockEnabled && activeStream != null && activeStream.sponsorSegments.isNotEmpty()) {
                val target = VideoStreamResolver.findSkipTargetMs(positionMs, activeStream.sponsorSegments)
                if (target != null && target != lastSkippedMs) {
                    lastSkippedMs = target
                    player.seekTo(target)
                    toastMsg = "Skipped SponsorBlock segment"
                }
            }
            delay(250L)
        }
    }

    LaunchedEffect(toastMsg) {
        if (toastMsg.isNotBlank()) { delay(2_500L); toastMsg = "" }
    }

    BackHandler(onBack = onDismiss)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable { controlsVisible = !controlsVisible },
    ) {
        if (exoPlayer != null) {
            AndroidView(
                factory = { ctx -> SurfaceView(ctx).apply { keepScreenOn = true; exoPlayer.setVideoSurfaceView(this) } },
                onRelease = { view -> exoPlayer.clearVideoSurfaceView(view) },
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (resolving || (isBuffering && errorMsg == null)) {
            CircularProgressIndicator(color = Color(0xFF38BDF8), modifier = Modifier.align(Alignment.Center))
        }

        AnimatedVisibility(visible = controlsVisible || errorMsg != null, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            Box(
                Modifier.fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0xAA020617), Color.Transparent, Color(0xCC020617))))
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                Row(
                    Modifier.align(Alignment.TopStart).fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(activeStream?.title?.ifBlank { item.title } ?: item.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(activeStream?.channelName?.ifBlank { item.channelName } ?: item.channelName, color = Color(0xCCCBD5E1), fontSize = 12.sp, maxLines = 1)
                    }
                    IconButton(onClick = {
                        val started = VideoHubHandoffHelper.startTogether(item, positionMs)
                        if (started) toastMsg = "Together room requested"
                    }) {
                        Icon(Icons.Default.Groups, "Together Mode", tint = Color(0xFF7DD3FC))
                    }
                    IconButton(onClick = {
                        val ok = VideoHubHandoffHelper.dispatchHandoff(
                            item = item,
                            positionMs = positionMs,
                            sponsorBlock = sponsorBlockEnabled,
                            streamUrl = activeStream?.streamUrl.orEmpty(),
                        )
                        if (ok) toastMsg = "Handoff opened"
                    }) {
                        Icon(Icons.Default.Cast, "Cast / Handoff", tint = Color.White)
                    }
                    IconButton(onClick = { backgroundAudio = !backgroundAudio; VideoPipHelper.updateAutoEnter(activity, isPlaying && !backgroundAudio) }) {
                        Icon(Icons.Default.Headphones, "Background audio", tint = if (backgroundAudio) Color(0xFF2DD4BF) else Color.White)
                    }
                    if (VideoPipHelper.isPipSupported(context)) {
                        IconButton(onClick = { VideoPipHelper.enterPip(activity) }) {
                            Icon(Icons.Default.PictureInPictureAlt, "Picture-in-Picture", tint = Color.White)
                        }
                    }
                    IconButton(onClick = { onDismiss(); onFallbackExternal(item) }) {
                        Icon(Icons.Default.OpenInNew, "Open external player", tint = Color(0xFF38BDF8))
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, "Close", tint = Color.White)
                    }
                }

                if (errorMsg == null && exoPlayer != null) {
                    Row(
                        Modifier.align(Alignment.Center),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)) }) {
                            Icon(Icons.Default.FastRewind, "-10s", tint = Color.White, modifier = Modifier.size(32.dp))
                        }
                        Box(
                            Modifier.size(60.dp).clip(CircleShape).background(Color(0xCC38BDF8)).clickable { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Play or pause", tint = Color(0xFF020617), modifier = Modifier.size(34.dp))
                        }
                        IconButton(onClick = { if (durationMs > 0L) exoPlayer.seekTo((exoPlayer.currentPosition + 10_000L).coerceAtMost(durationMs)) }) {
                            Icon(Icons.Default.FastForward, "+10s", tint = Color.White, modifier = Modifier.size(32.dp))
                        }
                    }
                    if (!item.isLive && durationMs > 0L) {
                        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(16.dp)) {
                            Slider(
                                value = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f),
                                onValueChange = { frac -> exoPlayer.seekTo((frac * durationMs).toLong()) },
                                colors = SliderDefaults.colors(thumbColor = Color(0xFF38BDF8), activeTrackColor = Color(0xFF38BDF8)),
                            )
                            Text("${formatVideoMs(positionMs)} / ${formatVideoMs(durationMs)}", color = Color(0xFFE2E8F0), fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        if (toastMsg.isNotBlank()) {
            Text(
                toastMsg,
                color = Color(0xFF020617),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 72.dp).clip(RoundedCornerShape(999.dp)).background(Color(0xFF2DD4BF)).padding(horizontal = 12.dp, vertical = 5.dp),
            )
        }

        errorMsg?.let { msg ->
            Column(
                Modifier.align(Alignment.Center).clip(RoundedCornerShape(16.dp)).background(Color(0xE60F172A)).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(msg, color = Color.White, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    IconButton(onClick = { errorMsg = null; retryKey += 1 }) { Icon(Icons.Default.Refresh, "Retry", tint = Color(0xFF38BDF8)) }
                    IconButton(onClick = { onDismiss(); onFallbackExternal(item) }) { Icon(Icons.Default.OpenInNew, "External", tint = Color(0xFF2DD4BF)) }
                }
            }
        }
    }
}

private val phoneVideoPlayerHttp = FaserfHttpPool.client(connectTimeoutMs = 8_000, readTimeoutMs = 15_000)

private fun formatVideoMs(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val h = total / 3600L; val m = (total % 3600L) / 60L; val s = total % 60L
    return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
