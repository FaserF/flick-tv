package de.faserf.mediahub.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.designsystem.components.BeatReactiveBars
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.faserfLiquidGlass
import de.faserf.designsystem.motion.GlyphSwap
import de.faserf.designsystem.motion.drawInvalidation
import de.faserf.designsystem.motion.pressHint
import de.faserf.mediahub.controller.FaserfPlaybackController
import kotlin.math.abs
import de.faserf.common.M3ExpressiveTokens

/**
 * Conditional `56.dp` glass capsule anchored above the Pixel 17 QSB/Hotseat dock:
 * - Hidden completely when no track is loaded
 * - `84.dp` horizontal swipe-to-skip with spring kick translation
 * - Zero-recomposition `DrawInvalidationSignal` hairline progress bar
 */
@Composable
fun ImmersiveMiniPlayer(
    controller: FaserfPlaybackController,
    tier: FaserfGlassTier,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
    onCastClick: (() -> Unit)? = null,
) {
    val ui by controller.uiState.collectAsState()
    val track = ui.track
    var swipePx by remember { mutableFloatStateOf(0f) }

    AnimatedVisibility(
        visible = track != null,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        if (track == null) return@AnimatedVisibility
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .graphicsLayer { translationX = swipePx * 0.35f }
                .faserfLiquidGlass(tier = tier, depthDp = 64f, shape = RoundedCornerShape(999.dp))
                .pointerInput(track.id) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            val thresholdPx = 84.dp.toPx()
                            if (abs(swipePx) >= thresholdPx) {
                                if (swipePx < 0f) controller.skipNext() else controller.skipPrevious()
                            }
                            swipePx = 0f
                        },
                        onDragCancel = { swipePx = 0f },
                        onHorizontalDrag = { _, dragAmount -> swipePx += dragAmount },
                    )
                }
                .pressHint { }
                .clickable(onClick = onExpand)
                .then(Modifier.miniPlayerProgressLine(controller, ui.durationMs)),
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(M3ExpressiveTokens.SurfaceContainerHigh), contentAlignment = Alignment.Center) {
                    if (track.artworkUrl.isNotBlank()) {
                        val artCtx = LocalContext.current
                        AsyncImage(
                            model = remember(track.artworkUrl, artCtx) { ImageRequest.Builder(artCtx).data(track.artworkUrl).size(120, 120).build() },
                            contentDescription = track.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(Icons.Default.MusicNote, null, tint = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.size(20.dp))
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(track.title.ifBlank { "Now Playing" }, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, color = M3ExpressiveTokens.OnSurfaceMuted.copy(alpha = 0.80f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                BeatReactiveBars(isPlaying = ui.isPlaying, color = M3ExpressiveTokens.AccentPrimary)
                if (onCastClick != null) {
                    Box(
                        modifier = Modifier.size(34.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.15f)).clickable(onClick = onCastClick),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.Cast, "Cast to device", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
                Box(
                    modifier = Modifier.size(38.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.20f)).clickable { controller.togglePlayPause() },
                    contentAlignment = Alignment.Center,
                ) {
                    GlyphSwap(ui.isPlaying) { playing ->
                        Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play or pause", tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Modifier.miniPlayerProgressLine(
    controller: FaserfPlaybackController,
    durationMs: Long,
): Modifier {
    val positionMs by controller.positionMsFlow.collectAsState()
    val frac = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else controller.progressClock.fraction()
    return this.drawInvalidation(controller.drawSignal) {
        drawLine(
            color = M3ExpressiveTokens.AccentPrimary,
            start = Offset(18.dp.toPx(), size.height - 2.dp.toPx()),
            end = Offset(18.dp.toPx() + (size.width - 36.dp.toPx()) * frac, size.height - 2.dp.toPx()),
            strokeWidth = 2.dp.toPx(),
        )
    }
}
