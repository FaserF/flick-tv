package de.faserf.cinema

import de.faserf.cinema.player.CinemaPlayerStateLogic
import de.faserf.cinemaproto.api.MediaSegment
import de.faserf.cinemaproto.api.MediaSegmentType
import de.faserf.cinemaproto.settings.SkipSegmentMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaPlayerStateTest {
    private val intro = MediaSegment("seg-intro", MediaSegmentType.INTRO, 10_000L, 60_000L)
    private val outro = MediaSegment("seg-outro", MediaSegmentType.OUTRO, 1_200_000L, 1_290_000L)

    @Test
    fun clampsSpeedZoomAndFormatsTime() {
        assertEquals(0.25, CinemaPlayerStateLogic.clampSpeed(0.1), 0.001)
        assertEquals(8.0, CinemaPlayerStateLogic.clampSpeed(12.0), 0.001)
        assertEquals(50, CinemaPlayerStateLogic.clampZoomPercent(10))
        assertEquals(200, CinemaPlayerStateLogic.clampZoomPercent(350))
        assertEquals(0.0, CinemaPlayerStateLogic.zoomPercentToMpvZoom(100), 0.001)
        assertEquals(1.0, CinemaPlayerStateLogic.zoomPercentToMpvZoom(200), 0.001)
        assertEquals(-1.0, CinemaPlayerStateLogic.zoomPercentToMpvZoom(50), 0.001)
        assertEquals("01:05", CinemaPlayerStateLogic.formatTimeMs(65_000L))
        assertEquals("1:02:03", CinemaPlayerStateLogic.formatTimeMs(3_723_000L))
    }

    @Test
    fun evaluatesSkipIntroPromptAndAutoSkipCountdown() {
        val prompt = CinemaPlayerStateLogic.activeSkipPrompt(
            positionMs = 15_000L,
            segments = listOf(intro, outro),
            dismissedIds = emptySet(),
            introMode = SkipSegmentMode.PROMPT,
            creditsMode = SkipSegmentMode.OFF,
        )
        assertNotNull(prompt)
        assertEquals("Skip Intro", prompt?.label)
        assertNull(prompt?.autoSkipRemainingSeconds)
        assertFalse(CinemaPlayerStateLogic.shouldAutoSkipNow(prompt))

        val autoTick = CinemaPlayerStateLogic.activeSkipPrompt(
            positionMs = 13_000L,
            segments = listOf(intro, outro),
            dismissedIds = emptySet(),
            introMode = SkipSegmentMode.AUTO_SKIP,
            creditsMode = SkipSegmentMode.PROMPT,
        )
        assertEquals(0, autoTick?.autoSkipRemainingSeconds)
        assertTrue(CinemaPlayerStateLogic.shouldAutoSkipNow(autoTick))

        val dismissed = CinemaPlayerStateLogic.activeSkipPrompt(
            positionMs = 15_000L,
            segments = listOf(intro),
            dismissedIds = setOf("seg-intro"),
            introMode = SkipSegmentMode.AUTO_SKIP,
            creditsMode = SkipSegmentMode.AUTO_SKIP,
        )
        assertNull(dismissed)

        val disabledCredits = CinemaPlayerStateLogic.activeSkipPrompt(
            positionMs = 1_210_000L,
            segments = listOf(outro),
            dismissedIds = emptySet(),
            introMode = SkipSegmentMode.PROMPT,
            creditsMode = SkipSegmentMode.OFF,
        )
        assertNull(disabledCredits)
    }
}
