package app.flick.tv.home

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
        cardFocusedScale = 1.14f,
    )
}
