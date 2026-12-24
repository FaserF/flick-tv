package app.flick.tv.home

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeHeaderTest {
    @Test fun largerControlGroupLimitsBothSidesEqually() {
        assertEquals(440, homeMessageWidth(864, 200, 140, 12))
    }

    @Test fun largerClockLimitsBothSidesEqually() {
        assertEquals(440, homeMessageWidth(864, 140, 200, 12))
    }

    @Test fun narrowHeaderHasNoMessageSpace() {
        assertEquals(0, homeMessageWidth(420, 220, 140, 12))
    }

    @Test fun exactFitDoesNotOverlapEitherGroup() {
        assertEquals(0, homeMessageWidth(424, 200, 140, 12))
    }

    @Test fun doublingThePixelViewportPreservesTheLayout() {
        assertEquals(2 * homeMessageWidth(864, 180, 128, 12),
            homeMessageWidth(1728, 360, 256, 24))
    }

    @Test fun subTabScrimKeepsWallpaperVisible() {
        assertEquals(0f, subTabScrimAlpha(false), 0.001f)
        val subAlpha = subTabScrimAlpha(true)
        assertEquals(0.48f, subAlpha, 0.001f)
        assertTrue(subAlpha in 0.40f..0.60f)
        assertTrue(SUB_TAB_TOP_INSET_DP >= 88)
    }

    @Test fun topBarGradientFadesSeamlesslyWithoutOpaqueBar() {
        listOf(false, true).forEach { scrolled ->
            val stops = topBarGradientStops(scrolled)
            assertEquals(3, stops.size)
            assertEquals(0.0f, stops.first().first, 0.001f)
            assertEquals(1.0f, stops.last().first, 0.001f)
            assertEquals(Color.Transparent, stops.last().second)
            assertTrue(stops.first().second.alpha <= 0.55f)
        }
    }

    @Test fun activeTabCollapsesWhenUnfocusedAndExpandsWhenFocused() {
        assertEquals(true, shouldCollapseActiveTab(isActive = true, isFocused = false))
        assertEquals(false, shouldCollapseActiveTab(isActive = true, isFocused = true))
        assertEquals(false, shouldCollapseActiveTab(isActive = false, isFocused = false))
        assertEquals("Media", LauncherTab.MoviesTv.label)
        assertEquals("Agents", LauncherTab.Agents.label)
    }

    @Test fun initialHomeFocusAlwaysPrioritizesFirstAppOverAllApps() {
        val fakeApps = listOf(
            app.flick.tv.apps.AppEntry("com.example.first", "First", null, system = false),
            app.flick.tv.apps.AppEntry("com.example.second", "Second", null, system = false),
        )
        val candidates = resolveInitialHomeFocusCandidates(
            returnFocus = "all-apps",
            visibleAppKeys = emptyList(),
            displayedApps = fakeApps,
            continueItems = emptyList(),
            smartFeed = emptyList(),
        )
        assertEquals("app:com.example.first", candidates.first())
        assertEquals("all-apps", candidates.last())
    }

    @Test fun rowVisualStyleKeepsConstantDimensionsAcrossFocusChanges() {
        val active = resolveRowVisualStyle(isActive = true, isIdle = false, compactTiles = false)
        val inactive = resolveRowVisualStyle(isActive = false, isIdle = false, compactTiles = false)
        assertEquals(active.appTileWidthDp, inactive.appTileWidthDp)
        assertEquals(active.mediaCardWidthDp, inactive.mediaCardWidthDp)
        assertEquals(active.verticalPaddingDp, inactive.verticalPaddingDp)
        assertEquals(active.headerSizeSp, inactive.headerSizeSp, 0.001f)
        assertTrue(active.alpha > inactive.alpha)
    }
}
