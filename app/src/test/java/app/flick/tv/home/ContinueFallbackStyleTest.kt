package app.flick.tv.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContinueFallbackStyleTest {
    @Test
    fun selectionIsDeterministicForSameItem() {
        val first = ContinueFallbackStyles.selectVariantIndex("com.edde746.plezy", "Wednesday")
        val second = ContinueFallbackStyles.selectVariantIndex("com.edde746.plezy", "wednesday")
        assertEquals(first, second)
        assertTrue(first in ContinueFallbackStyles.palettes.indices)
    }

    @Test
    fun differentTitlesFromSameAppVaryAcrossPalettes() {
        val titles = listOf(
            "Wednesday",
            "Teach You a Lesson",
            "2 Broke Girls",
            "Magical Explorer",
            "Kaguya-sama: Love Is War",
        )
        val variants = titles.map { ContinueFallbackStyles.selectVariantIndex("com.edde746.plezy", it) }.toSet()
        assertTrue("Expected at least 3 distinct fallback palettes, got $variants", variants.size >= 3)
    }
}
