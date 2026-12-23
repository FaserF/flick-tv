package app.flick.tv.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRowStyleTest {
    @Test fun activeAwakeRowExpandsBeyondInactiveRow() {
        val active = resolveRowVisualStyle(isActive = true, isIdle = false, compactTiles = false)
        val inactive = resolveRowVisualStyle(isActive = false, isIdle = false, compactTiles = false)
        assertTrue(active.appTileWidthDp > inactive.appTileWidthDp)
        assertTrue(active.mediaCardWidthDp > inactive.mediaCardWidthDp)
        assertTrue(active.headerSizeSp > inactive.headerSizeSp)
        assertTrue(active.headerAlpha > inactive.headerAlpha)
        assertTrue(active.cardFocusedScale > inactive.cardFocusedScale)
        assertEquals(1.0f, active.alpha, 0.001f)
    }

    @Test fun compactModePreservesExpansionHierarchy() {
        val activeCompact = resolveRowVisualStyle(isActive = true, isIdle = false, compactTiles = true)
        val inactiveCompact = resolveRowVisualStyle(isActive = false, isIdle = false, compactTiles = true)
        val activeNormal = resolveRowVisualStyle(isActive = true, isIdle = false, compactTiles = false)
        assertTrue(activeCompact.appTileWidthDp > inactiveCompact.appTileWidthDp)
        assertTrue(activeCompact.appTileWidthDp < activeNormal.appTileWidthDp)
    }

    @Test fun idleModeDimsRowsWithoutOversizing() {
        val activeIdle = resolveRowVisualStyle(isActive = true, isIdle = true, compactTiles = false)
        val inactiveIdle = resolveRowVisualStyle(isActive = false, isIdle = true, compactTiles = false)
        val activeAwake = resolveRowVisualStyle(isActive = true, isIdle = false, compactTiles = false)
        assertTrue(inactiveIdle.alpha < activeIdle.alpha)
        assertTrue(activeIdle.appTileWidthDp < activeAwake.appTileWidthDp)
    }
}
