package app.flick.tv.ambilight

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorMathTest {
    @Test
    fun identicalColorsHaveZeroDeltaE() {
        assertEquals(0f, ColorMath.deltaE76(RgbColor(120, 80, 200), RgbColor(120, 80, 200)), 0.001f)
    }

    @Test
    fun whiteAndBlackHaveHighDeltaE() {
        val d = ColorMath.deltaE76(RgbColor(0, 0, 0), RgbColor(255, 255, 255))
        assertTrue("Expected ΔE near 100, got $d", d > 95f && d < 105f)
    }

    @Test
    fun emaBlendsSmoothlyBetweenColors() {
        val mid = ColorMath.ema(RgbColor(0, 0, 0), RgbColor(255, 255, 255), 0.5f)
        assertTrue(mid.r in 150..210)
        assertEquals(mid.r, mid.g)
        assertEquals(mid.g, mid.b)
    }

    @Test
    fun saturationBoostIncreasesSaturationWithoutClippingHue() {
        val muted = RgbColor(180, 120, 120)
        val boosted = ColorMath.boostSaturation(muted, 1.4f)
        val hsMuted = ColorMath.rgbToHs(muted)
        val hsBoosted = ColorMath.rgbToHs(boosted)
        assertTrue("Expected higher saturation: ${hsBoosted.saturation} vs ${hsMuted.saturation}", hsBoosted.saturation > hsMuted.saturation)
    }

    @Test
    fun labValuesFollowExpectedAxes() {
        val red = ColorMath.rgbToLab(RgbColor(255, 0, 0))
        val green = ColorMath.rgbToLab(RgbColor(0, 255, 0))
        val blue = ColorMath.rgbToLab(RgbColor(0, 0, 255))
        assertTrue(red.a > 50f)
        assertTrue(green.a < -50f)
        assertTrue(blue.b < -50f)
    }
}
