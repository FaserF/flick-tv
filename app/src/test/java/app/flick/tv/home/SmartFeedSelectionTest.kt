package app.flick.tv.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartFeedSelectionTest {
    @Test fun clickingCollapsedCardExpandsItInPlace() {
        assertEquals(
            SmartFeedClickResult.Expand("deal"),
            resolveSmartFeedClick(activeCardId = "weather", clickedCardId = "deal"),
        )
    }

    @Test fun clickingAlreadyExpandedCardOpensPrimaryAction() {
        assertEquals(
            SmartFeedClickResult.Open("deal"),
            resolveSmartFeedClick(activeCardId = "deal", clickedCardId = "deal"),
        )
    }

    @Test fun focusingAnyCardAutoExpandsIt() {
        assertEquals("deal", resolveSmartFeedFocus("weather", "deal"))
        assertEquals("weather", resolveSmartFeedFocus("weather", ""))
    }

    @Test fun leftRightBoundariesNeverTrapNonEdgeCards() {
        assertTrue(resolveSmartFeedStartBoundary(index = 0, hasInlineGutter = false))
        assertFalse(resolveSmartFeedStartBoundary(index = 0, hasInlineGutter = true))
        assertFalse(resolveSmartFeedStartBoundary(index = 1, hasInlineGutter = false))
        assertFalse(resolveSmartFeedStartBoundary(index = 2, hasInlineGutter = false))

        assertTrue(resolveSmartFeedEndBoundary(index = 3, lastIndex = 3, hasQuickActions = false))
        assertFalse(resolveSmartFeedEndBoundary(index = 3, lastIndex = 3, hasQuickActions = true))
        assertFalse(resolveSmartFeedEndBoundary(index = 1, lastIndex = 3, hasQuickActions = false))
    }

    @Test fun activeIndexDefaultsSafelyToZeroWhenMissing() {
        val ids = listOf("weather", "ha", "deal")
        assertEquals(2, resolveActiveSmartFeedIndex(ids, "deal"))
        assertEquals(0, resolveActiveSmartFeedIndex(ids, "unknown"))
        assertEquals(0, resolveActiveSmartFeedIndex(ids, null))
        assertEquals(0, resolveActiveSmartFeedIndex(emptyList(), "deal"))
    }
}
