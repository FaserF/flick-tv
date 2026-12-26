package de.faserf.mediahub

import de.faserf.mediahub.R
import androidx.compose.ui.res.stringResource
import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import de.faserf.common.M3ExpressiveTokens

data class NowPlayingBannerState(
    val isPlaying: Boolean,
    val title: String,
    val artist: String,
    val album: String,
    val sourceLabel: String,
    val artworkUri: String = "",
    val artworkBitmap: Bitmap? = null,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val canSkipPrev: Boolean = true,
    val canSkipNext: Boolean = true,
    val isSpotify: Boolean = false,
)

/**
 * Full-width glassmorphic Now Playing Studio card displayed at the top of Movies & TV
 * whenever Media Hub, Spotify, YouTube Music, Cinema, or Jellyfin is active.
 */
@Composable
fun NowPlayingStudioCard(
    state: NowPlayingBannerState,
    onTransport: (String) -> Unit,
    onOpenApp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = if (state.isSpotify) M3ExpressiveTokens.AccentPositive else M3ExpressiveTokens.AccentPrimary
    val lifecycleOwner = LocalLifecycleOwner.current
    val ctx = LocalContext.current
    var livePosMs by remember(state.title, state.positionMs, state.isPlaying) { mutableLongStateOf(state.positionMs) }

    LaunchedEffect(lifecycleOwner, state.title, state.positionMs, state.isPlaying, state.durationMs) {
        livePosMs = state.positionMs
        if (!state.isPlaying || state.durationMs <= 0L) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (livePosMs < state.durationMs) {
                delay(1_000L)
                livePosMs = (livePosMs + 1_000L).coerceAtMost(state.durationMs)
            }
        }
    }

    val progress = if (state.durationMs > 0L) (livePosMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(114.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.22f), M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.80f), M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.80f))))
            .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(86.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(M3ExpressiveTokens.SurfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            when {
                state.artworkBitmap != null -> Image(
                    bitmap = state.artworkBitmap.asImageBitmap(),
                    contentDescription = state.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                state.artworkUri.isNotBlank() -> AsyncImage(
                    model = remember(state.artworkUri, ctx) {
                        ImageRequest.Builder(ctx).data(state.artworkUri).size(172, 172).build()
                    },
                    contentDescription = state.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                else -> Icon(Icons.Default.MusicNote, null, tint = accent, modifier = Modifier.size(36.dp))
            }
        }
        Column(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "${state.sourceLabel.ifBlank { "MEDIA" }.uppercase()} · ${if (state.isPlaying) "NOW PLAYING" else "PAUSED"}",
                    color = accent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    state.title.ifBlank { "Active playback" },
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOf(state.artist, state.album).filter { it.isNotBlank() }.joinToString(" · "),
                    color = M3ExpressiveTokens.OnSurfaceMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (state.durationMs > 0L) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(formatTime(livePosMs), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 10.sp)
                    Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f))) {
                        Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(accent, CircleShape))
                    }
                    Text(formatTime(state.durationMs), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 10.sp)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (state.canSkipPrev) StudioCircleBtn(Icons.Default.SkipPrevious, "Previous", accent) { onTransport("previous") }
            StudioCircleBtn(if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Play/Pause", accent, sizeDp = 44) { onTransport("play_pause") }
            if (state.canSkipNext) StudioCircleBtn(Icons.Default.SkipNext, "Next", accent) { onTransport("next") }
            Surface(
                onClick = onOpenApp,
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                colors = ClickableSurfaceDefaults.colors(containerColor = M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.33f), contentColor = Color.White, focusedContainerColor = accent, focusedContentColor = M3ExpressiveTokens.SurfaceBase),
                border = ClickableSurfaceDefaults.border(border = Border(BorderStroke(1.dp, accent.copy(alpha = 0.4f)), shape = RoundedCornerShape(999.dp))),
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(15.dp))
                    Text(stringResource(R.string.media_open), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun StudioCircleBtn(icon: ImageVector, desc: String, accent: Color, sizeDp: Int = 36, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(containerColor = M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.33f), contentColor = Color.White, focusedContainerColor = accent, focusedContentColor = M3ExpressiveTokens.SurfaceBase),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = CircleShape)),
        modifier = Modifier.size(sizeDp.dp),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, desc, modifier = Modifier.size((sizeDp * 0.52f).dp))
        }
    }
}

private fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val m = totalSec / 60L
    val s = totalSec % 60L
    return "%d:%02d".format(m, s)
}
