// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedCarouselKitTest {
    @Test
    fun visibleRangeWindowsCorrectly() {
        assertEquals(0 until 3, visibleCarouselDotRange(count = 3, activeIndex = 1, maxVisible = 7))
        assertEquals(0 until 7, visibleCarouselDotRange(count = 12, activeIndex = 0, maxVisible = 7))
        assertEquals(5 until 12, visibleCarouselDotRange(count = 12, activeIndex = 11, maxVisible = 7))
        assertEquals(2 until 9, visibleCarouselDotRange(count = 12, activeIndex = 5, maxVisible = 7))
    }

    @Test
    fun browseStateStepsWrapsAndPauses() {
        val state = CarouselBrowseState()
        state.step(-1, itemCount = 4, pauseSec = 10, nowMs = 1_000L)
        assertEquals(3, state.index)
        assertEquals(10_000L, state.remainingPauseMs(nowMs = 1_000L))
        assertEquals(0L, state.remainingPauseMs(nowMs = 12_000L))

        state.step(1, itemCount = 4, pauseSec = 0, nowMs = 12_000L)
        assertEquals(0, state.index)

        state.step(3, itemCount = 4, pauseSec = 0, nowMs = 12_000L)
        state.clampTo(2)
        assertTrue(state.index in 0 until 2)
    }

    @Test
    fun poolAsHeroItemsPrependsDistinctCurrentAsAmbient() {
        val items = de.faserf.common.UnifiedWallpaperStore.poolAsHeroItems(
            currentUrl = "https://example.com/custom.jpg",
            currentTitle = "Custom",
            currentCredit = "Credit",
        )
        assertTrue(items.isNotEmpty())
        assertEquals("https://example.com/custom.jpg", items.first().backdropUrl)
        assertEquals("Custom", items.first().title)
        assertEquals("Credit", items.first().overview)
        assertEquals("ambient", items.first().source)
    }
}
