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

    @Test
    fun warmWhiteBalanceTrimsCoolBlueAndGreenCast() {
        val neutral = RgbColor(200, 200, 200)
        val warmed = ColorMath.applyWarmWhiteBalance(neutral, 0.30f)
        assertTrue("Expected red > green > blue after warming, got $warmed", warmed.r >= warmed.g && warmed.g > warmed.b)
        assertEquals(neutral, ColorMath.applyWarmWhiteBalance(neutral, 0f))
    }

    @Test
    fun kelvinToRgbRendersWarmCandleAndCoolDaylight() {
        val candle = ColorMath.kelvinToRgb(2200)
        val daylight = ColorMath.kelvinToRgb(6500)
        assertTrue("2200K should be strongly warm orange, got $candle", candle.r > candle.g && candle.g > candle.b)
        assertTrue("6500K should have balanced high blue, got $daylight", daylight.b >= 245 && daylight.r >= 245)
    }

    @Test
    fun hsToRgbMatchesPrimaryHues() {
        val red = ColorMath.hsToRgb(0f, 100f)
        val green = ColorMath.hsToRgb(120f, 100f)
        val blue = ColorMath.hsToRgb(240f, 100f)
        assertEquals(RgbColor(255, 0, 0), red)
        assertEquals(RgbColor(0, 255, 0), green)
        assertEquals(RgbColor(0, 0, 255), blue)
    }
}
