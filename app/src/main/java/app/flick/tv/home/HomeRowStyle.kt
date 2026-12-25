package app.flick.tv.home

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer

/** Minimum alpha for a channel row scrolled behind the top header bar (94% transparent). */
internal const val BEHIND_HEADER_MIN_ALPHA = 0.06f

internal data class RowVisualStyle(
    val alpha: Float,
    val headerSizeSp: Float,
    val headerAlpha: Float,
    val appTileWidthDp: Int,
    val mediaCardWidthDp: Int,
    val verticalPaddingDp: Int,
    val cardFocusedScale: Float,
)

/**
 * Stable row layout dimensions + Draw-phase contrast parameters.
 * Keeping dp dimensions constant across active/inactive rows eliminates LazyColumn
 * re-layout thrashing and D-Pad focus hangs when scrolling vertically.
 */
internal fun resolveRowVisualStyle(
    isActive: Boolean,
    isIdle: Boolean,
    compactTiles: Boolean,
    fontScale: Float = 1f,
): RowVisualStyle {
    val activeAwake = isActive && !isIdle
    return RowVisualStyle(
        alpha = when {
            isIdle && !isActive -> 0.42f
            isIdle && isActive -> 0.82f
            isActive -> 1.0f
            else -> 0.72f
        },
        headerSizeSp = 15.5f * fontScale,
        headerAlpha = if (activeAwake) 1.0f else 0.68f,
        appTileWidthDp = if (compactTiles) 120 else 142,
        mediaCardWidthDp = 214,
        verticalPaddingDp = 8,
        cardFocusedScale = 1.09f,
    )
}

/**
 * Computes draw-phase opacity for a channel row scrolling behind the top header bar.
 * Rows below the header stay at 1.0f; rows overlapping behind the header fade smoothly
 * down to [BEHIND_HEADER_MIN_ALPHA] (94% transparent). Active focused rows stay at 1.0f.
 */
internal fun computeBehindHeaderAlpha(
    itemTopPx: Int,
    itemHeightPx: Int,
    headerBottomPx: Int,
    isActiveRow: Boolean,
): Float {
    if (isActiveRow || headerBottomPx <= 0 || itemHeightPx <= 0) return 1f
    if (itemTopPx >= headerBottomPx) return 1f
    val overlapPx = (headerBottomPx - itemTopPx).coerceAtLeast(0)
    val fadeDistancePx = (headerBottomPx * 0.75f).coerceAtLeast(1f)
    val fraction = (overlapPx / fadeDistancePx).coerceIn(0f, 1f)
    return 1f - fraction * (1f - BEHIND_HEADER_MIN_ALPHA)
}

/**
 * Zero-FBO draw-phase fade for TV channel rows scrolling behind the top header bar.
 * Steady-state inactive rows keep alpha = 1f (contrast stays crisp via [RowVisualStyle.headerAlpha])
 * so Skia OpenGL ES does not allocate 80 Scratch RenderTargets for rounded child cards.
 */
internal fun Modifier.fadeBehindHeader(
    listState: LazyListState,
    itemKey: Any,
    headerBottomPx: Int,
    baseAlpha: Float,
    isActiveRow: Boolean,
): Modifier = graphicsLayer {
    compositingStrategy = CompositingStrategy.ModulateAlpha
    val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == itemKey }
    val behindAlpha = if (info != null) {
        computeBehindHeaderAlpha(info.offset, info.size, headerBottomPx, isActiveRow)
    } else {
        1f
    }
    alpha = when {
        behindAlpha < 0.99f -> (baseAlpha * behindAlpha).coerceIn(0f, 1f)
        baseAlpha < 0.50f -> baseAlpha.coerceIn(0f, 1f) // Pre-Screensaver idle dim
        else -> 1f
    }
}
