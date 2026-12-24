// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.ambilight

import kotlin.math.floor
import kotlin.math.roundToInt

/** Averaged color and luminance for a single normalized region of a frame. */
data class ZoneSample(
    val rgb: RgbColor,
    val meanLuma: Float,
)

/** Per-lamp resolved output ready to send to Home Assistant. */
data class LampTarget(
    val spec: SpatialLampSpec,
    val rgb: RgbColor,
    val brightnessPct: Int,
)

/** Full spatial analysis result for one video/screen frame. */
data class SpatialFrameAnalysis(
    val zones: Map<LampZone, ZoneSample>,
    val dominant: ZoneSample,
    val isBlackFrame: Boolean,
    val meanLuma: Float,
) {
    fun sampleFor(zone: LampZone): ZoneSample = zones[zone] ?: dominant
}

/**
 * Pure-JVM frame analyzer extracting per-zone colors & luma (LEFT, RIGHT, TOP, BOTTOM, BEHIND_TV, AMBIENT)
 * while automatically excluding cinema letterbox bars.
 */
object SpatialFrameAnalyzer {
    private const val BLACK_LUMA_THRESHOLD = 6f
    private const val LETTERBOX_LUMA_THRESHOLD = 10f
    private const val EDGE_DEPTH = 0.18f
    private const val HUE_BINS = 36

    fun analyze(pixels: IntArray, width: Int, height: Int): SpatialFrameAnalysis {
        if (width <= 0 || height <= 0 || pixels.size < width * height) {
            val zero = ZoneSample(RgbColor(0, 0, 0), 0f)
            return SpatialFrameAnalysis(emptyMap(), zero, isBlackFrame = true, meanLuma = 0f)
        }

        val total = width * height
        var lumaSum = 0.0
        for (i in 0 until total) {
            val p = pixels[i]
            lumaSum += 0.2126 * ((p shr 16) and 0xFF) + 0.7152 * ((p shr 8) and 0xFF) + 0.0722 * (p and 0xFF)
        }
        val meanLuma = (lumaSum / total).toFloat()
        if (meanLuma < BLACK_LUMA_THRESHOLD) {
            val zero = ZoneSample(RgbColor(0, 0, 0), meanLuma)
            return SpatialFrameAnalysis(emptyMap(), zero, isBlackFrame = true, meanLuma = meanLuma)
        }

        // Exclude top/bottom letterbox bars up to 25% of frame height.
        var activeTop = 0
        var activeBottom = height - 1
        val maxBar = height / 4
        while (activeTop < maxBar && rowMeanLuma(pixels, width, activeTop) < LETTERBOX_LUMA_THRESHOLD) activeTop++
        while (activeBottom > height - 1 - maxBar && rowMeanLuma(pixels, width, activeBottom) < LETTERBOX_LUMA_THRESHOLD) activeBottom--
        val activeH = (activeBottom - activeTop + 1).coerceAtLeast(1)

        val edgeX = (width * EDGE_DEPTH).roundToInt().coerceIn(1, width)
        val edgeY = (activeH * EDGE_DEPTH).roundToInt().coerceIn(1, activeH)

        val left = sampleRect(pixels, width, 0, activeTop, edgeX, activeBottom + 1)
        val right = sampleRect(pixels, width, width - edgeX, activeTop, width, activeBottom + 1)
        val top = sampleRect(pixels, width, 0, activeTop, width, activeTop + edgeY)
        val bottom = sampleRect(pixels, width, 0, activeBottom - edgeY + 1, width, activeBottom + 1)
        val domRgb = computeDominantColor(pixels, width, activeTop, activeBottom)
        val behindRgb = averageLinear(listOf(left.rgb, top.rgb, right.rgb))
        val behindLuma = (left.meanLuma + top.meanLuma + right.meanLuma) / 3f

        val dominant = ZoneSample(domRgb, meanLuma)
        val zones = mapOf(
            LampZone.LEFT to left,
            LampZone.RIGHT to right,
            LampZone.TOP to top,
            LampZone.BOTTOM to bottom,
            LampZone.BEHIND_TV to ZoneSample(behindRgb, behindLuma),
            LampZone.AMBIENT to dominant,
        )
        return SpatialFrameAnalysis(zones, dominant, isBlackFrame = false, meanLuma = meanLuma)
    }

    /** Resolves calibrated RGB color and dynamic brightness for every enabled lamp. */
    fun resolveTargets(
        analysis: SpatialFrameAnalysis,
        lamps: List<SpatialLampSpec>,
        brightnessEngine: DynamicBrightnessEngine,
        dynamicBrightness: Boolean,
        nightModeActive: Boolean,
        nightMaxBrightnessPct: Int,
        saturationBoost: Float,
        warmthBias: Float,
        smoothing: Float,
    ): List<LampTarget> = lamps.filter { it.enabled }.map { spec ->
        val sample = analysis.sampleFor(spec.zone)
        val blended = if (spec.distance.dominantBlend > 0.001f) {
            ColorMathCore.blend(sample.rgb, analysis.dominant.rgb, spec.distance.dominantBlend)
        } else {
            sample.rgb
        }
        val calibrated = ColorMathCore.applyWarmWhiteBalance(
            ColorMathCore.boostSaturation(blended, saturationBoost),
            warmthBias,
        )
        val bri = brightnessEngine.computeTarget(
            spec = spec,
            zoneLuma = sample.meanLuma,
            dynamicEnabled = dynamicBrightness,
            nightModeActive = nightModeActive,
            nightMaxBrightnessPct = nightMaxBrightnessPct,
            smoothing = smoothing,
        )
        LampTarget(spec = spec, rgb = calibrated, brightnessPct = bri)
    }

    private fun rowMeanLuma(pixels: IntArray, width: Int, y: Int): Float {
        val row = y * width
        var sum = 0.0
        for (x in 0 until width) {
            val p = pixels[row + x]
            sum += 0.2126 * ((p shr 16) and 0xFF) + 0.7152 * ((p shr 8) and 0xFF) + 0.0722 * (p and 0xFF)
        }
        return (sum / width).toFloat()
    }

    private fun sampleRect(pixels: IntArray, width: Int, x0: Int, y0: Int, x1: Int, y1: Int): ZoneSample {
        var rLin = 0.0
        var gLin = 0.0
        var bLin = 0.0
        var lumaSum = 0.0
        var count = 0L
        var fbR = 0.0
        var fbG = 0.0
        var fbB = 0.0
        var fbL = 0.0
        var fbCount = 0L

        for (y in y0 until y1) {
            val row = y * width
            for (x in x0 until x1) {
                val p = pixels[row + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val rl = ColorMathCore.srgbToLinear(r)
                val gl = ColorMathCore.srgbToLinear(g)
                val bl = ColorMathCore.srgbToLinear(b)
                val lum = 0.2126 * r + 0.7152 * g + 0.0722 * b
                fbR += rl; fbG += gl; fbB += bl; fbL += lum; fbCount++
                if (lum >= LETTERBOX_LUMA_THRESHOLD) {
                    rLin += rl; gLin += gl; bLin += bl; lumaSum += lum; count++
                }
            }
        }
        return when {
            count > 0L -> ZoneSample(
                RgbColor(
                    ColorMathCore.linearToSrgb((rLin / count).toFloat()),
                    ColorMathCore.linearToSrgb((gLin / count).toFloat()),
                    ColorMathCore.linearToSrgb((bLin / count).toFloat()),
                ),
                (lumaSum / count).toFloat(),
            )
            fbCount > 0L -> ZoneSample(
                RgbColor(
                    ColorMathCore.linearToSrgb((fbR / fbCount).toFloat()),
                    ColorMathCore.linearToSrgb((fbG / fbCount).toFloat()),
                    ColorMathCore.linearToSrgb((fbB / fbCount).toFloat()),
                ),
                (fbL / fbCount).toFloat(),
            )
            else -> ZoneSample(RgbColor(0, 0, 0), 0f)
        }
    }

    private fun averageLinear(colors: List<RgbColor>): RgbColor {
        if (colors.isEmpty()) return RgbColor(0, 0, 0)
        var r = 0f; var g = 0f; var b = 0f
        colors.forEach {
            r += ColorMathCore.srgbToLinear(it.r)
            g += ColorMathCore.srgbToLinear(it.g)
            b += ColorMathCore.srgbToLinear(it.b)
        }
        val n = colors.size.toFloat()
        return RgbColor(ColorMathCore.linearToSrgb(r / n), ColorMathCore.linearToSrgb(g / n), ColorMathCore.linearToSrgb(b / n))
    }

    private fun computeDominantColor(pixels: IntArray, width: Int, y0: Int, y1: Int): RgbColor {
        val weights = FloatArray(HUE_BINS)
        val rAcc = FloatArray(HUE_BINS)
        val gAcc = FloatArray(HUE_BINS)
        val bAcc = FloatArray(HUE_BINS)
        var neutR = 0.0; var neutG = 0.0; var neutB = 0.0; var neutN = 0L

        for (y in y0..y1) {
            val row = y * width
            for (x in 0 until width) {
                val p = pixels[row + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                neutR += ColorMathCore.srgbToLinear(r)
                neutG += ColorMathCore.srgbToLinear(g)
                neutB += ColorMathCore.srgbToLinear(b)
                neutN++
                val hsv = ColorMathCore.rgbToHsv(RgbColor(r, g, b))
                if (hsv[1] > 0.18f && hsv[2] > 0.12f) {
                    val bin = floor(hsv[0] / 10f).toInt().coerceIn(0, HUE_BINS - 1)
                    val w = hsv[1] * hsv[2]
                    weights[bin] += w
                    rAcc[bin] += ColorMathCore.srgbToLinear(r) * w
                    gAcc[bin] += ColorMathCore.srgbToLinear(g) * w
                    bAcc[bin] += ColorMathCore.srgbToLinear(b) * w
                }
            }
        }
        var best = -1
        var bestW = 0f
        for (i in 0 until HUE_BINS) {
            if (weights[i] > bestW) {
                bestW = weights[i]; best = i
            }
        }
        if (best >= 0 && bestW > 0f) {
            return RgbColor(
                ColorMathCore.linearToSrgb(rAcc[best] / bestW),
                ColorMathCore.linearToSrgb(gAcc[best] / bestW),
                ColorMathCore.linearToSrgb(bAcc[best] / bestW),
            )
        }
        if (neutN == 0L) return RgbColor(0, 0, 0)
        return RgbColor(
            ColorMathCore.linearToSrgb((neutR / neutN).toFloat()),
            ColorMathCore.linearToSrgb((neutG / neutN).toFloat()),
            ColorMathCore.linearToSrgb((neutB / neutN).toFloat()),
        )
    }
}
