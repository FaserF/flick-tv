package app.flick.tv.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRowStyleTest {
    @Test fun activeAwakeRowHighlightsWithoutLayoutThrashing() {
        val active = resolveRowVisualStyle(isActive = true, isIdle = false, compactTiles = false)
        val inactive = resolveRowVisualStyle(isActive = false, isIdle = false, compactTiles = false)
        assertEquals(active.appTileWidthDp, inactive.appTileWidthDp)
        assertEquals(active.mediaCardWidthDp, inactive.mediaCardWidthDp)
        assertEquals(active.verticalPaddingDp, inactive.verticalPaddingDp)
        assertEquals(active.headerSizeSp, inactive.headerSizeSp, 0.001f)
        assertTrue(active.alpha > inactive.alpha)
        assertTrue(active.headerAlpha > inactive.headerAlpha)
        assertEquals(1.0f, active.alpha, 0.001f)
    }

    @Test fun compactModeKeepsNarrowerStableTiles() {
        val activeCompact = resolveRowVisualStyle(isActive = true, isIdle = false, compactTiles = true)
        val inactiveCompact = resolveRowVisualStyle(isActive = false, isIdle = false, compactTiles = true)
        val activeNormal = resolveRowVisualStyle(isActive = true, isIdle = false, compactTiles = false)
        assertEquals(activeCompact.appTileWidthDp, inactiveCompact.appTileWidthDp)
        assertTrue(activeCompact.appTileWidthDp < activeNormal.appTileWidthDp)
    }

    @Test fun idleModeDimsRowsWithoutResizing() {
        val activeIdle = resolveRowVisualStyle(isActive = true, isIdle = true, compactTiles = false)
        val inactiveIdle = resolveRowVisualStyle(isActive = false, isIdle = true, compactTiles = false)
        val activeAwake = resolveRowVisualStyle(isActive = true, isIdle = false, compactTiles = false)
        assertTrue(inactiveIdle.alpha < activeIdle.alpha)
        assertEquals(activeIdle.appTileWidthDp, activeAwake.appTileWidthDp)
    }
}
