package de.faserf.mediahub.tv

import de.faserf.mediahub.R
import androidx.compose.ui.res.stringResource
import android.view.KeyEvent
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

@OptIn(UnstableApi::class)
@Composable
fun TvVideoPlayerOverlay(
    title: String,
    url: String,
    onDismiss: () -> Unit,
    subtitle: String = "",
    isLive: Boolean = false,
    authHeaders: Map<String, String> = emptyMap(),
    onFallbackExternal: ((title: String, url: String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val focusRequester = remember { FocusRequester() }
    val playPauseFocus = remember { FocusRequester() }
    var retryKey by remember { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var controlsVisible by remember { mutableStateOf(true) }
    var lastActivityMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val exoPlayer = remember(url, retryKey, authHeaders) {
        val dsFactory = OkHttpDataSource.Factory(tvVideoPlayerHttp).apply { if (authHeaders.isNotEmpty()) setDefaultRequestProperties(authHeaders) }
        val mime = when {
            url.contains(".m3u8", ignoreCase = true) -> MimeTypes.APPLICATION_M3U8
            url.contains(".mpd", ignoreCase = true) -> MimeTypes.APPLICATION_MPD
            else -> null
        }
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dsFactory))
            .build()
            .apply {
                setMediaItem(MediaItem.Builder().setUri(url).apply { if (mime != null) setMimeType(mime) }.build())
                playWhenReady = true
                prepare()
            }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) { errorMsg = null; durationMs = exoPlayer.duration.coerceAtLeast(0L) }
            }
            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false; isPlaying = false; controlsVisible = true
                errorMsg = error.localizedMessage ?: "Playback failed (${error.errorCodeName})"
            }
        }
        exoPlayer.addListener(listener)
        onDispose { exoPlayer.removeListener(listener); exoPlayer.release() }
    }

    LaunchedEffect(controlsVisible, errorMsg) {
        if (controlsVisible && errorMsg == null) {
            delay(50L)
            runCatching { playPauseFocus.requestFocus() }
        } else if (!controlsVisible && errorMsg == null) {
            runCatching { focusRequester.requestFocus() }
        }
    }
    LaunchedEffect(exoPlayer, errorMsg) {
        while (errorMsg == null) {
            positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            durationMs = exoPlayer.duration.coerceAtLeast(0L)
            delay(500L)
        }
    }
    LaunchedEffect(lastActivityMs, isPlaying, errorMsg) {
        if (!isPlaying || errorMsg != null) { controlsVisible = true; return@LaunchedEffect }
        controlsVisible = true; delay(5_000L); controlsVisible = false
    }

    fun seekBy(deltaMs: Long) {
        if (isLive || durationMs <= 0L) return
        exoPlayer.seekTo((exoPlayer.currentPosition + deltaMs).coerceIn(0L, durationMs))
        lastActivityMs = System.currentTimeMillis()
    }

    BackHandler {
        if (controlsVisible && errorMsg == null && isPlaying) controlsVisible = false
        else onDismiss()
    }

    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black).focusRequester(focusRequester).focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                lastActivityMs = System.currentTimeMillis()
                val keyCode = ev.nativeKeyEvent.keyCode
                // Hardware media keys work regardless of overlay visibility.
                when (keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ->
                        return@onPreviewKeyEvent if (errorMsg == null) { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play(); true } else false
                    KeyEvent.KEYCODE_MEDIA_PLAY -> { exoPlayer.play(); return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> { exoPlayer.pause(); return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_MEDIA_REWIND -> { seekBy(-10_000L); return@onPreviewKeyEvent true }
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seekBy(10_000L); return@onPreviewKeyEvent true }
                }
                // When controls or error dialog are visible, let D-Pad navigate focusable buttons normally!
                if (controlsVisible || errorMsg != null) {
                    return@onPreviewKeyEvent false
                }
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        controlsVisible = true
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        controlsVisible = true
                        seekBy(-10_000L)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        controlsVisible = true
                        seekBy(10_000L)
                        true
                    }
                    else -> {
                        controlsVisible = true
                        true
                    }
                }
            },
    ) {
        androidx.compose.runtime.key(url, retryKey) {
            AndroidView(
                factory = { ctx -> SurfaceView(ctx).apply { keepScreenOn = true; exoPlayer.setVideoSurfaceView(this) } },
                onRelease = { view -> exoPlayer.clearVideoSurfaceView(view) },
                modifier = Modifier.fillMaxSize(),
            )
        }

        AnimatedVisibility(visible = controlsVisible || errorMsg != null, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.67f), Color.Transparent, M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.80f))))) {
                Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(horizontal = 44.dp, vertical = 28.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(if (isLive) "LIVE TV" else "NATIVE MEDIA3", color = M3ExpressiveTokens.SurfaceBase, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.background(if (isLive) M3ExpressiveTokens.AccentSecondary else M3ExpressiveTokens.AccentPrimary, RoundedCornerShape(999.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
                        Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (subtitle.isNotBlank()) Text(subtitle, color = M3ExpressiveTokens.OnSurfaceMuted.copy(alpha = 0.80f), fontSize = 12.sp, maxLines = 1)
                    }
                    OverlayActionBtn(Icons.Default.Close, "Close", onClick = onDismiss)
                }
                if (errorMsg == null) {
                    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 44.dp, vertical = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (!isLive && durationMs > 0L) {
                            val progress = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                            Box(Modifier.fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.25f), CircleShape)) {
                                Box(Modifier.fillMaxWidth(progress).height(4.dp).background(M3ExpressiveTokens.AccentPrimary, CircleShape))
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (!isLive) OverlayActionBtn(Icons.Default.FastRewind, "-10s") { seekBy(-10_000L) }
                            OverlayActionBtn(
                                icon = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                label = if (isPlaying) "Pause" else "Play",
                                primary = true,
                                modifier = Modifier.focusRequester(playPauseFocus),
                            ) { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() }
                            if (!isLive) OverlayActionBtn(Icons.Default.FastForward, "+10s") { seekBy(10_000L) }
                            if (onFallbackExternal != null) {
                                OverlayActionBtn(Icons.Default.OpenInNew, "External") { onDismiss(); onFallbackExternal(title, url) }
                            }
                            Text(if (isBuffering) "Buffering…" else if (isLive) "Live Stream" else "${formatTime(positionMs)} / ${formatTime(durationMs)}", color = FaserfDarkColors.Text, fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        errorMsg?.let { msg ->
            Column(Modifier.align(Alignment.Center).background(M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.90f), RoundedCornerShape(20.dp)).padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Default.ErrorOutline, null, tint = M3ExpressiveTokens.AccentDanger, modifier = Modifier.size(36.dp))
                Text(stringResource(R.string.media_stream_error), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(msg, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OverlayActionBtn(Icons.Default.Refresh, "Retry", primary = true) { errorMsg = null; retryKey += 1 }
                    if (onFallbackExternal != null) OverlayActionBtn(Icons.Default.OpenInNew, "External") { onDismiss(); onFallbackExternal(title, url) }
                    OverlayActionBtn(Icons.Default.Close, "Back", onClick = onDismiss)
                }
            }
        }
    }
}

@Composable
private fun OverlayActionBtn(
    icon: ImageVector,
    label: String,
    primary: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = if (primary) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.40f), contentColor = if (primary) M3ExpressiveTokens.SurfaceBase else Color.White, focusedContainerColor = Color.White, focusedContentColor = M3ExpressiveTokens.SurfaceBase),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(999.dp))),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, label, modifier = Modifier.size(18.dp))
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

private val tvVideoPlayerHttp = FaserfHttpPool.client(connectTimeoutMs = 8_000, readTimeoutMs = 15_000)

private fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L; val m = (totalSec % 3600L) / 60L; val s = totalSec % 60L
    return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
