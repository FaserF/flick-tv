// SPDX-License-Identifier: MIT
package app.flick.tv.ui

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow

/**
 * Pixel 18-level Predictive Back ("swipe to preview back") container with live
 * scale, horizontal parallax, rounded-corner morphing, and alpha depth scrubbing.
 */
@Composable
fun PredictiveBackScrubContainer(
    enabled: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    maxShiftDp: Float = 28f,
    minScale: Float = 0.90f,
    maxCornerDp: Float = 28f,
    content: @Composable () -> Unit,
) {
    val progress = remember { Animatable(0f) }
    var swipeEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
    val maxShiftPx = with(LocalDensity.current) { maxShiftDp.dp.toPx() }

    PredictiveBackHandler(enabled = enabled) { events: Flow<BackEventCompat> ->
        try {
            events.collect { event ->
                swipeEdge = event.swipeEdge
                progress.snapTo(event.progress.coerceIn(0f, 1f))
            }
            onBack()
            progress.snapTo(0f)
        } catch (_: CancellationException) {
            progress.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 420f))
        }
    }

    val p = progress.value
    val direction = if (swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
    val scale = 1f - ((1f - minScale) * p)
    val cornerDp = (maxCornerDp * p).dp

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = direction * maxShiftPx * p
                alpha = 1f - (0.14f * p)
                shape = RoundedCornerShape(cornerDp)
                clip = p > 0.001f
            }
            .let { if (p > 0.001f) it.clip(RoundedCornerShape(cornerDp)) else it },
    ) {
        content()
    }
}
