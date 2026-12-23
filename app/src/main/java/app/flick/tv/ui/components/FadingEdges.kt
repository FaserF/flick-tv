package app.flick.tv.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Applies smooth alpha fade masks to the horizontal edges of a [LazyListState] row.
 * - Left fade appears only when the row can scroll backward (`state.canScrollBackward`)
 * - Right fade appears only when the row can scroll forward (`state.canScrollForward`)
 * Uses an offscreen compositing layer with `BlendMode.DstIn` so wallpapers show cleanly through.
 */
fun Modifier.horizontalFadingEdges(
    state: LazyListState,
    startFade: Dp = 56.dp,
    endFade: Dp = 40.dp,
): Modifier = composed {
    val startFraction by animateFloatAsState(
        targetValue = if (state.canScrollBackward) 1f else 0f,
        animationSpec = tween(180),
        label = "fadeStart",
    )
    val endFraction by animateFloatAsState(
        targetValue = if (state.canScrollForward) 1f else 0f,
        animationSpec = tween(180),
        label = "fadeEnd",
    )
    this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val startPx = (startFade.toPx() * startFraction).coerceAtMost(size.width * 0.45f)
            if (startPx > 1f) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, Color.Black),
                        startX = 0f,
                        endX = startPx,
                    ),
                    topLeft = Offset.Zero,
                    size = Size(startPx, size.height),
                    blendMode = BlendMode.DstIn,
                )
            }
            val endPx = (endFade.toPx() * endFraction).coerceAtMost(size.width * 0.45f)
            if (endPx > 1f) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Black, Color.Transparent),
                        startX = size.width - endPx,
                        endX = size.width,
                    ),
                    topLeft = Offset(size.width - endPx, 0f),
                    size = Size(endPx, size.height),
                    blendMode = BlendMode.DstIn,
                )
            }
        }
}
