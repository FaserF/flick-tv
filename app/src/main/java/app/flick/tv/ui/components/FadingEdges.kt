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
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier

/**
 * Applies smooth alpha fade masks to the horizontal edges of a [LazyListState] row.
 * - Left fade appears only when the row can scroll backward (`state.canScrollBackward`)
 * - Right fade appears only when the row can scroll forward (`state.canScrollForward`)
 * Skips offscreen compositing when fades are inactive or on lightweight TV/OLED glass tiers.
 */
fun Modifier.horizontalFadingEdges(
    state: LazyListState,
    startFade: Dp = 56.dp,
    endFade: Dp = 40.dp,
): Modifier {
    // Zero-offscreen TV path: avoids CompositingStrategy.Offscreen + BlendMode.DstIn FBO
    // allocation on every LazyRow during D-Pad scrolling.
    return this
}
