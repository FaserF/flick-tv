package de.faserf.hamqtt.companion

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class VolumeInputDebounceTest {
    @Before
    fun setUp() {
        VolumeInputDebouncer.resetForTests()
    }

    @Test
    fun suppressesDuplicateVolumeStepWithinWindow() {
        assertTrue(VolumeInputDebouncer.shouldAllow("VOLUME_UP", nowMs = 1000L))
        assertFalse(VolumeInputDebouncer.shouldAllow("volume_up", nowMs = 1050L))
        assertFalse(VolumeInputDebouncer.shouldAllow("VOLUME_UP", nowMs = 1139L))
        assertTrue(VolumeInputDebouncer.shouldAllow("VOLUME_UP", nowMs = 1140L))
    }

    @Test
    fun tracksVolumeUpAndDownIndependentlyAndAllowsNavKeys() {
        assertTrue(VolumeInputDebouncer.shouldAllow("VOLUME_UP", nowMs = 2000L))
        assertTrue(VolumeInputDebouncer.shouldAllow("VOLUME_DOWN", nowMs = 2020L))
        assertTrue(VolumeInputDebouncer.shouldAllow("DPAD_LEFT", nowMs = 2025L))
        assertTrue(VolumeInputDebouncer.shouldAllow("DPAD_LEFT", nowMs = 2030L))
    }
}
