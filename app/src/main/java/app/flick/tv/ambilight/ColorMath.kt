package app.flick.tv.ambilight

import kotlin.math.cbrt
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class RgbColor(val r: Int, val g: Int, val b: Int) {
    fun clamped(): RgbColor = RgbColor(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))
    fun toIntArray(): IntArray = intArrayOf(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))
}

data class LabColor(val l: Float, val a: Float, val b: Float)

data class HsColor(val hue: Float, val saturation: Float)

/**
 * Pure color conversion and perceptual distance utilities (sRGB <-> CIE Lab D65, ΔE76, EMA, boost).
 */
object ColorMath {
    private const val REF_X = 0.95047f
    private const val REF_Y = 1.00000f
    private const val REF_Z = 1.08883f

    private fun srgbToLinear(channel: Int): Float {
        val c = channel.coerceIn(0, 255) / 255f
        return if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    }

    private fun linearToSrgb(value: Float): Int {
        val c = value.coerceIn(0f, 1f)
        val s = if (c <= 0.0031308f) c * 12.92f else 1.055f * c.pow(1f / 2.4f) - 0.055f
        return (s * 255f).roundToInt().coerceIn(0, 255)
    }

    fun rgbToLab(rgb: RgbColor): LabColor {
        val r = srgbToLinear(rgb.r)
        val g = srgbToLinear(rgb.g)
        val b = srgbToLinear(rgb.b)

        val x = (r * 0.4124564f + g * 0.3575761f + b * 0.1804375f) / REF_X
        val y = (r * 0.2126729f + g * 0.7151522f + b * 0.0721750f) / REF_Y
        val z = (r * 0.0193339f + g * 0.1191920f + b * 0.9503041f) / REF_Z

        fun f(t: Float): Float = if (t > 0.008856f) cbrt(t) else (7.787f * t) + (16f / 116f)

        val fx = f(x)
        val fy = f(y)
        val fz = f(z)
        return LabColor(
            l = 116f * fy - 16f,
            a = 500f * (fx - fy),
            b = 200f * (fy - fz),
        )
    }

    fun deltaE76(c1: LabColor, c2: LabColor): Float {
        val dl = c1.l - c2.l
        val da = c1.a - c2.a
        val db = c1.b - c2.b
        return sqrt(dl * dl + da * da + db * db)
    }

    fun deltaE76(c1: RgbColor, c2: RgbColor): Float = deltaE76(rgbToLab(c1), rgbToLab(c2))

    /**
     * Exponential moving average in linear RGB so transitions stay perceptually smooth.
     * [smoothing] is the weight kept from [previous] (0 = instant, 0.95 = very slow).
     */
    fun ema(previous: RgbColor, current: RgbColor, smoothing: Float): RgbColor {
        val alpha = smoothing.coerceIn(0f, 0.95f)
        val keep = alpha
        val take = 1f - alpha
        return RgbColor(
            r = linearToSrgb(srgbToLinear(previous.r) * keep + srgbToLinear(current.r) * take),
            g = linearToSrgb(srgbToLinear(previous.g) * keep + srgbToLinear(current.g) * take),
            b = linearToSrgb(srgbToLinear(previous.b) * keep + srgbToLinear(current.b) * take),
        )
    }

    fun boostSaturation(rgb: RgbColor, multiplier: Float): RgbColor {
        val hsv = rgbToHsv(rgb)
        val boostedS = (hsv[1] * multiplier.coerceIn(0.5f, 2.0f)).coerceIn(0f, 1f)
        return hsvToRgb(hsv[0], boostedS, hsv[2])
    }

    fun rgbToHs(rgb: RgbColor): HsColor {
        val hsv = rgbToHsv(rgb)
        return HsColor(hue = hsv[0], saturation = hsv[1] * 100f)
    }

    fun rgbToHsv(rgb: RgbColor): FloatArray {
        val r = rgb.r.coerceIn(0, 255) / 255f
        val g = rgb.g.coerceIn(0, 255) / 255f
        val b = rgb.b.coerceIn(0, 255) / 255f
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        val hue = when {
            delta <= 1e-6f -> 0f
            maxC == r -> 60f * (((g - b) / delta).mod(6f))
            maxC == g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }
        val sat = if (maxC <= 1e-6f) 0f else delta / maxC
        return floatArrayOf(hue, sat, maxC)
    }

    fun hsvToRgb(hue: Float, saturation: Float, value: Float): RgbColor {
        val h = hue.mod(360f)
        val s = saturation.coerceIn(0f, 1f)
        val v = value.coerceIn(0f, 1f)
        val c = v * s
        val x = c * (1f - kotlin.math.abs((h / 60f).mod(2f) - 1f))
        val m = v - c
        val (rf, gf, bf) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return RgbColor(
            r = ((rf + m) * 255f).roundToInt().coerceIn(0, 255),
            g = ((gf + m) * 255f).roundToInt().coerceIn(0, 255),
            b = ((bf + m) * 255f).roundToInt().coerceIn(0, 255),
        )
    }

    fun average(colors: List<RgbColor>): RgbColor {
        if (colors.isEmpty()) return RgbColor(0, 0, 0)
        var rs = 0f
        var gs = 0f
        var bs = 0f
        for (c in colors) {
            rs += srgbToLinear(c.r)
            gs += srgbToLinear(c.g)
            bs += srgbToLinear(c.b)
        }
        val n = colors.size.toFloat()
        return RgbColor(
            r = linearToSrgb(rs / n),
            g = linearToSrgb(gs / n),
            b = linearToSrgb(bs / n),
        )
    }
}
