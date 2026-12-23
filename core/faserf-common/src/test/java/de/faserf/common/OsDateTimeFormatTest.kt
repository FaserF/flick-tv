package de.faserf.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class OsDateTimeFormatTest {
    @Test
    fun timePatternRespects24And12HourModes() {
        val p24 = OsDateTimeFormat.timePattern(true, Locale.GERMANY)
        val p12 = OsDateTimeFormat.timePattern(false, Locale.US)
        assertTrue("Expected 24h pattern to contain H, got '$p24'", p24.contains('H'))
        assertTrue("Expected 12h pattern to contain h, got '$p12'", p12.contains('h'))
    }

    @Test
    fun cleanMediaTitleStripsEpisodesAndYears() {
        assertEquals("Wednesday", SeerrWallpaperEngine.cleanMediaTitle("Wednesday - S01E03"))
        assertEquals("2 Broke Girls", SeerrWallpaperEngine.cleanMediaTitle("2 Broke Girls (2011)"))
        assertEquals("Teach You a Lesson", SeerrWallpaperEngine.cleanMediaTitle("Teach You a Lesson S2E4 Pilot"))
        assertEquals("Kaguya-sama: Love Is War", SeerrWallpaperEngine.cleanMediaTitle("Kaguya-sama: Love Is War"))
    }
}
