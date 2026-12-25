// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis

import de.faserf.tokens.SpatialDepthMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DreamSpatialStageControllerTest {
    @Test
    fun `resolveDreamSpatialFrame flattens on off nightClock reducedMotion deepSave oled and lowDim`() {
        assertTrue(resolveDreamSpatialFrame("off", "ambient", 1f, false, 1f).isFlat)
        assertTrue(resolveDreamSpatialFrame("cinema", "night-clock", 1f, false, 1f).isFlat)
        assertTrue(resolveDreamSpatialFrame("subtle", "ambient", 1f, false, 0f).isFlat)
        assertTrue(resolveDreamSpatialFrame("cinema", "media", 1f, true, 1f).isFlat)
        assertTrue(resolveDreamSpatialFrame("cinema", "ambient", 1f, false, 1f, isOled = true).isFlat)
        assertTrue(resolveDreamSpatialFrame("subtle", "ambient", 0.55f, false, 1f).isFlat)
        assertTrue(resolveDreamSpatialFrame("cinema", "ambient", 0.30f, false, 1f).isFlat)
    }

    @Test
    fun `resolveDreamSpatialFrame ramps intensity smoothly between 0_85 and 0_55`() {
        val full = resolveDreamSpatialFrame("subtle", "ambient", 1.0f, false, 1f)
        val mid = resolveDreamSpatialFrame("subtle", "ambient", 0.70f, false, 1f)
        val cinema = resolveDreamSpatialFrame("cinema", "media", 1.0f, false, 1f)

        assertFalse(full.isFlat)
        assertEquals(SpatialDepthMode.SUBTLE, full.mode)
        assertEquals(1.0f, full.intensity, 0.001f)
        assertEquals(0.5f, mid.intensity, 0.01f)
        assertEquals(full.swayDeg * 0.5f, mid.swayDeg, 0.02f)
        assertEquals(SpatialDepthMode.CINEMA, cinema.mode)
        assertTrue(cinema.coverTiltDeg > full.coverTiltDeg)
    }

    @Test
    fun `buildSetSpatialDepthJs emits valid bridge payload`() {
        val js = buildSetSpatialDepthJs("cinema", 0.72f, nightFlat = false)
        assertTrue(js.contains("faserf-spatial-depth-change"))
        assertTrue(js.contains("mode:'cinema'"))
        assertTrue(js.contains("dimFactor:0.72"))
        assertTrue(js.contains("nightFlat:false"))
        val flatJs = buildSetSpatialDepthJs("unknown", 0.2f, nightFlat = true)
        assertTrue(flatJs.contains("mode:'subtle'"))
        assertTrue(flatJs.contains("nightFlat:true"))
    }
}
