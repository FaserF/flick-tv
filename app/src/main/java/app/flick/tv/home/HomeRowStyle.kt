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
 * Projectivy-inspired row sizing and contrast parameters.
 * Animating layout dp dimensions keeps card artwork razor sharp without bitmap upscaling blur.
 */
internal fun resolveRowVisualStyle(
    isActive: Boolean,
    isIdle: Boolean,
    compactTiles: Boolean,
    fontScale: Float = 1f,
): RowVisualStyle {
    val activeAwake = isActive && !isIdle
    val baseAppWidth = if (compactTiles) 112 else 132
    val activeAppWidth = if (compactTiles) 134 else 158
    return RowVisualStyle(
        alpha = when {
            isIdle && !isActive -> 0.42f
            isIdle && isActive -> 0.82f
            isActive -> 1.0f
            else -> 0.70f
        },
        headerSizeSp = (if (activeAwake) 17f else 14f) * fontScale,
        headerAlpha = if (activeAwake) 1.0f else 0.68f,
        appTileWidthDp = if (activeAwake) activeAppWidth else baseAppWidth,
        mediaCardWidthDp = if (activeAwake) 232 else 196,
        verticalPaddingDp = if (activeAwake) 8 else 4,
        cardFocusedScale = if (activeAwake) 1.12f else 1.06f,
    )
}
