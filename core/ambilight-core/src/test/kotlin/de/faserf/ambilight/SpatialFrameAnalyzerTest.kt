// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.ambilight

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialFrameAnalyzerTest {
    @Test
    fun `extracts distinct left and right colors while skipping letterbox bars`() {
        val w = 20
        val h = 20
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val color = when {
                    y < 3 || y >= h - 3 -> 0x000000 // letterbox black bars
                    x < w / 2 -> 0xFF0000 // left red
                    else -> 0x0000FF // right blue
                }
                pixels[y * w + x] = color
            }
        }
        val analysis = SpatialFrameAnalyzer.analyze(pixels, w, h)
        assertFalse(analysis.isBlackFrame)
        val left = analysis.sampleFor(LampZone.LEFT)
        val right = analysis.sampleFor(LampZone.RIGHT)
        assertTrue("Left should be red-dominant: $left", left.rgb.r > 200 && left.rgb.b < 40)
        assertTrue("Right should be blue-dominant: $right", right.rgb.b > 200 && right.rgb.r < 40)
    }

    @Test
    fun `detects black frame and resolveTargets enforces min brightness`() {
        val pixels = IntArray(100) { 0x010101 }
        val analysis = SpatialFrameAnalyzer.analyze(pixels, 10, 10)
        assertTrue(analysis.isBlackFrame)
        val engine = DynamicBrightnessEngine()
        val targets = SpatialFrameAnalyzer.resolveTargets(
            analysis = analysis,
            lamps = RoomPresets.WOHNZIMMER,
            brightnessEngine = engine,
            dynamicBrightness = true,
            nightModeActive = false,
            nightMaxBrightnessPct = 45,
            saturationBoost = 1.0f,
            warmthBias = 0f,
            smoothing = 0f,
        )
        assertEquals(4, targets.size)
        targets.forEach { t ->
            assertTrue("${t.spec.entityId} dropped below min ${t.spec.minBrightnessPct}: ${t.brightnessPct}", t.brightnessPct >= t.spec.minBrightnessPct)
        }
    }
}
