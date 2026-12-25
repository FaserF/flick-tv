// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ambilight

import de.faserf.ambilight.ColorMathCore
import de.faserf.ambilight.HsColor as CoreHsColor
import de.faserf.ambilight.LabColor as CoreLabColor
import de.faserf.ambilight.RgbColor as CoreRgbColor

data class RgbColor(val r: Int, val g: Int, val b: Int) {
    fun clamped(): RgbColor = RgbColor(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))
    fun toIntArray(): IntArray = intArrayOf(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))
    internal fun toCore(): CoreRgbColor = CoreRgbColor(r, g, b)
}

data class LabColor(val l: Float, val a: Float, val b: Float) {
    internal fun toCore(): CoreLabColor = CoreLabColor(l, a, b)
}

data class HsColor(val hue: Float, val saturation: Float) {
    internal fun toCore(): CoreHsColor = CoreHsColor(hue, saturation)
}

internal fun CoreRgbColor.toLocal(): RgbColor = RgbColor(r, g, b)
internal fun CoreLabColor.toLocal(): LabColor = LabColor(l, a, b)
internal fun CoreHsColor.toLocal(): HsColor = HsColor(hue, saturation)

/**
 * Pure color conversion and perceptual distance utilities delegating directly to
 * `:core:ambilight-core`'s [ColorMathCore] to avoid duplicate math forks.
 */
object ColorMath {
    internal fun srgbToLinear(channel: Int): Float = ColorMathCore.srgbToLinear(channel)
    internal fun linearToSrgb(value: Float): Int = ColorMathCore.linearToSrgb(value)
    fun rgbToLab(rgb: RgbColor): LabColor = ColorMathCore.rgbToLab(rgb.toCore()).toLocal()
    fun deltaE76(c1: LabColor, c2: LabColor): Float = ColorMathCore.deltaE76(c1.toCore(), c2.toCore())
    fun deltaE76(c1: RgbColor, c2: RgbColor): Float = ColorMathCore.deltaE76(c1.toCore(), c2.toCore())
    fun ema(previous: RgbColor, current: RgbColor, smoothing: Float): RgbColor =
        ColorMathCore.ema(previous.toCore(), current.toCore(), smoothing).toLocal()
    fun boostSaturation(rgb: RgbColor, multiplier: Float): RgbColor =
        ColorMathCore.boostSaturation(rgb.toCore(), multiplier).toLocal()
    fun rgbToHs(rgb: RgbColor): HsColor = ColorMathCore.rgbToHs(rgb.toCore()).toLocal()
    fun rgbToHsv(rgb: RgbColor): FloatArray = ColorMathCore.rgbToHsv(rgb.toCore())
    fun hsvToRgb(hue: Float, saturation: Float, value: Float): RgbColor =
        ColorMathCore.hsvToRgb(hue, saturation, value).toLocal()
    fun applyWarmWhiteBalance(rgb: RgbColor, warmth: Float): RgbColor =
        ColorMathCore.applyWarmWhiteBalance(rgb.toCore(), warmth).toLocal()
    fun hsToRgb(hue: Float, saturation: Float): RgbColor =
        ColorMathCore.hsToRgb(hue, saturation).toLocal()
    fun kelvinToRgb(kelvin: Int): RgbColor = ColorMathCore.kelvinToRgb(kelvin).toLocal()

    fun average(colors: List<RgbColor>): RgbColor {
        if (colors.isEmpty()) return RgbColor(0, 0, 0)
        var rs = 0f
        var gs = 0f
        var bs = 0f
        for (c in colors) {
            rs += ColorMathCore.srgbToLinear(c.r)
            gs += ColorMathCore.srgbToLinear(c.g)
            bs += ColorMathCore.srgbToLinear(c.b)
        }
        val n = colors.size.toFloat()
        return RgbColor(
            r = ColorMathCore.linearToSrgb(rs / n),
            g = ColorMathCore.linearToSrgb(gs / n),
            b = ColorMathCore.linearToSrgb(bs / n),
        )
    }
}
