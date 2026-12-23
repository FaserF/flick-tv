package de.faserf.cinema.engine

import de.faserf.cinema.engine.output.DisplayMode
import de.faserf.cinema.engine.output.DisplayModeSelector
import de.faserf.cinema.engine.output.OutputPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DisplayModeSelectorTest {
    private val m4k60 = DisplayMode(1, 3840, 2160, 60.0)
    private val m4k5994 = DisplayMode(2, 3840, 2160, 59.94)
    private val m4k24 = DisplayMode(3, 3840, 2160, 24.0)
    private val m4k23976 = DisplayMode(4, 3840, 2160, 23.976)
    private val m1080p23976 = DisplayMode(5, 1920, 1080, 23.976)
    private val m480p60 = DisplayMode(6, 720, 480, 60.0)
    private val allModes = listOf(m4k60, m4k5994, m4k24, m4k23976, m1080p23976, m480p60)

    @Test
    fun prefersExactNtscMatchOverIntegerFilmRate() {
        val selected = DisplayModeSelector.findBestMode(
            fps = 23.976,
            current = m4k60,
            modes = allModes,
            videoWidth = 3840,
            videoHeight = 2160,
            matchResolution = false,
        )
        assertNotNull(selected)
        assertEquals(m4k23976.id, selected?.mode?.id)
    }

    @Test
    fun halfRate2997Prefers5994Over60() {
        val selected = DisplayModeSelector.findBestMode(
            fps = 29.97,
            current = m4k60,
            modes = allModes,
            videoWidth = 3840,
            videoHeight = 2160,
            matchResolution = false,
        )
        assertEquals(m4k5994.id, selected?.mode?.id)
    }

    @Test
    fun resolutionMatchingPicksSmallestContainingModeAbove720p() {
        val selected = DisplayModeSelector.findBestMode(
            fps = 23.976,
            current = m4k60,
            modes = allModes,
            videoWidth = 1920,
            videoHeight = 1080,
            matchResolution = true,
        )
        assertEquals(m1080p23976.id, selected?.mode?.id)

        val sdSelected = DisplayModeSelector.findBestMode(
            fps = 23.976,
            current = m4k60,
            modes = allModes,
            videoWidth = 640,
            videoHeight = 480,
            matchResolution = true,
        )
        assertEquals(m1080p23976.id, sdSelected?.mode?.id)
    }

    @Test
    fun windowsRefreshRateConvertsNtscIntegerReports() {
        assertEquals(24000.0 / 1001.0, OutputPolicy.windowsRefreshRate(23), 0.0001)
        assertEquals(60000.0 / 1001.0, OutputPolicy.windowsRefreshRate(59), 0.0001)
        assertEquals(60.0, OutputPolicy.windowsRefreshRate(60), 0.0001)
    }

    @Test
    fun matchRefreshRateRejectsNonPositiveInputs() {
        assertNull(DisplayModeSelector.matchRefreshRate(0.0, 24.0))
        assertNull(DisplayModeSelector.matchRefreshRate(60.0, -1.0))
    }
}
