package de.faserf.cinema.engine

import de.faserf.cinema.engine.output.DisplayMode
import de.faserf.cinema.engine.output.ModeSwitch
import de.faserf.cinema.engine.output.PauseSuppression
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class PauseSuppressionTest {
    @Test
    fun windowExtendsForSwitchDelayAndExpiresCleanly() {
        val clock = TestTimeSource()
        val suppression = PauseSuppression(clock)
        assertFalse(suppression.active)

        assertEquals(5.seconds, PauseSuppression.length(delaySeconds = 2))
        suppression.begin(delaySeconds = 2)
        assertTrue(suppression.active)

        clock += 4.seconds
        assertTrue(suppression.active)

        clock += 2.seconds
        assertFalse(suppression.active)
    }

    @Test
    fun clearImmediatelyDeactivatesWindow() {
        val clock = TestTimeSource()
        val suppression = PauseSuppression(clock)
        suppression.begin(delaySeconds = 3)
        assertTrue(suppression.active)

        suppression.clear()
        assertFalse(suppression.active)
    }

    @Test
    fun modeSwitchLandedDetectsExactAndEquivalentModes() {
        val mode60 = DisplayMode(1, 3840, 2160, 60.0)
        val mode24 = DisplayMode(2, 3840, 2160, 23.976)
        val mode48 = DisplayMode(3, 3840, 2160, 47.952)

        assertFalse(ModeSwitch.landed(mode60, mode24, startId = 1, fps = 23.976))
        assertTrue(ModeSwitch.landed(mode24, mode24, startId = 1, fps = 23.976))
        assertTrue(ModeSwitch.landed(mode48, mode24, startId = 1, fps = 23.976))
        assertFalse(ModeSwitch.landed(null, mode24, startId = 1, fps = 23.976))
    }
}
