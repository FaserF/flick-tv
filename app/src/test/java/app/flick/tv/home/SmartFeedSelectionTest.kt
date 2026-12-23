package app.flick.tv.home

import org.junit.Assert.assertEquals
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

    @Test fun activeIndexDefaultsSafelyToZeroWhenMissing() {
        val ids = listOf("weather", "ha", "deal")
        assertEquals(2, resolveActiveSmartFeedIndex(ids, "deal"))
        assertEquals(0, resolveActiveSmartFeedIndex(ids, "unknown"))
        assertEquals(0, resolveActiveSmartFeedIndex(ids, null))
        assertEquals(0, resolveActiveSmartFeedIndex(emptyList(), "deal"))
    }
}
