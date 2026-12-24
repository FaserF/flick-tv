// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.ambilight

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicBrightnessEngineTest {
    @Test
    fun `hard min brightness floor is never violated on zero luma`() {
        val engine = DynamicBrightnessEngine()
        val lamp = SpatialLampSpec("light.floor_lamp_left", "Left", LampZone.LEFT, LampDistance.NEAR, minBrightnessPct = 20, maxBrightnessPct = 75)
        val bri = engine.computeTarget(lamp, zoneLuma = 0f, dynamicEnabled = true, nightModeActive = true, nightMaxBrightnessPct = 10, smoothing = 0f)
        assertEquals(20, bri)
    }

    @Test
    fun `night cap limits maximum without dropping below min`() {
        val engine = DynamicBrightnessEngine()
        val lamp = SpatialLampSpec("light.tv_backlight", "TV", LampZone.BEHIND_TV, LampDistance.NEAR, minBrightnessPct = 25, maxBrightnessPct = 90)
        val dayBri = engine.computeTarget(lamp, zoneLuma = 255f, dynamicEnabled = true, nightModeActive = false, nightMaxBrightnessPct = 45, smoothing = 0f)
        engine.reset()
        val nightBri = engine.computeTarget(lamp, zoneLuma = 255f, dynamicEnabled = true, nightModeActive = true, nightMaxBrightnessPct = 45, smoothing = 0f)
        assertEquals(90, dayBri)
        assertEquals(45, nightBri)
    }

    @Test
    fun `distance attenuation makes near lamp brighter than far lamp for same luma`() {
        val engine = DynamicBrightnessEngine()
        val near = SpatialLampSpec("light.near", "Near", LampZone.RIGHT, LampDistance.NEAR, minBrightnessPct = 20, maxBrightnessPct = 80)
        val far = SpatialLampSpec("light.far", "Far", LampZone.RIGHT, LampDistance.FAR, minBrightnessPct = 20, maxBrightnessPct = 80)
        val nearBri = engine.computeTarget(near, zoneLuma = 220f, dynamicEnabled = true, nightModeActive = false, nightMaxBrightnessPct = 45, smoothing = 0f)
        val farBri = engine.computeTarget(far, zoneLuma = 220f, dynamicEnabled = true, nightModeActive = false, nightMaxBrightnessPct = 45, smoothing = 0f)
        assertTrue("Expected near ($nearBri) > far ($farBri)", nearBri > farBri)
    }
}
