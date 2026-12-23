package app.flick.tv.ambilight

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class AmbilightEdge { Left, Top, Right, Bottom }

data class NormalizedRect(val left: Float, val top: Float, val right: Float, val bottom: Float)

data class AmbilightLayoutSpec(
    val start: String = "bottom_left",
    val clockwise: Boolean = true,
    val left: Int = 3,
    val top: Int = 5,
    val right: Int = 3,
    val bottom: Int = 0,
) {
    val totalSegments: Int get() = left + top + right + bottom

    /**
     * Returns ordered sampling rects (0..totalSegments-1) along the edges of the normalized 0..1 frame.
     * Sample depth is ~15% of the frame width/height.
     */
    fun segmentRects(depth: Float = 0.15f): List<NormalizedRect> {
        val cwEdges = when (start.lowercase()) {
            "top_left" -> listOf(AmbilightEdge.Top, AmbilightEdge.Right, AmbilightEdge.Bottom, AmbilightEdge.Left)
            "top_right" -> listOf(AmbilightEdge.Right, AmbilightEdge.Bottom, AmbilightEdge.Left, AmbilightEdge.Top)
            "bottom_right" -> listOf(AmbilightEdge.Bottom, AmbilightEdge.Left, AmbilightEdge.Top, AmbilightEdge.Right)
            else -> listOf(AmbilightEdge.Left, AmbilightEdge.Top, AmbilightEdge.Right, AmbilightEdge.Bottom) // bottom_left
        }
        val edges = if (clockwise) cwEdges else cwEdges.reversed()
        val out = mutableListOf<NormalizedRect>()
        for (edge in edges) {
            val count = when (edge) {
                AmbilightEdge.Left -> left
                AmbilightEdge.Top -> top
                AmbilightEdge.Right -> right
                AmbilightEdge.Bottom -> bottom
            }
            if (count <= 0) continue
            for (i in 0 until count) {
                // Reverse segment traversal on CCW or on edges naturally running opposite axis direction.
                val forward = when (edge) {
                    AmbilightEdge.Left -> !clockwise // CW travels bottom->top, CCW top->bottom
                    AmbilightEdge.Top -> clockwise   // CW left->right
                    AmbilightEdge.Right -> clockwise // CW top->bottom
                    AmbilightEdge.Bottom -> !clockwise // CW right->left
                }
                val idx = if (forward) i else (count - 1 - i)
                val s0 = idx.toFloat() / count
                val s1 = (idx + 1).toFloat() / count
                val rect = when (edge) {
                    AmbilightEdge.Left -> NormalizedRect(0f, s0, depth, s1)
                    AmbilightEdge.Right -> NormalizedRect(1f - depth, s0, 1f, s1)
                    AmbilightEdge.Top -> NormalizedRect(s0, 0f, s1, depth)
                    AmbilightEdge.Bottom -> NormalizedRect(s0, 1f - depth, s1, 1f)
                }
                out.add(rect)
            }
        }
        return out
    }

    companion object {
        fun parse(raw: String): AmbilightLayoutSpec {
            var start = "bottom_left"
            var clockwise = true
            var left = 3
            var top = 5
            var right = 3
            var bottom = 0
            for (part in raw.split(',')) {
                val kv = part.split('=', limit = 2)
                if (kv.size != 2) continue
                val k = kv[0].trim().lowercase()
                val v = kv[1].trim()
                when (k) {
                    "start" -> start = v.lowercase()
                    "dir" -> clockwise = !v.equals("ccw", ignoreCase = true)
                    "left" -> left = v.toIntOrNull()?.coerceIn(0, 32) ?: left
                    "top" -> top = v.toIntOrNull()?.coerceIn(0, 32) ?: top
                    "right" -> right = v.toIntOrNull()?.coerceIn(0, 32) ?: right
                    "bottom" -> bottom = v.toIntOrNull()?.coerceIn(0, 32) ?: bottom
                }
            }
            return AmbilightLayoutSpec(start, clockwise, left, top, right, bottom)
        }
    }
}

data class FrameAnalysis(
    val segmentColors: List<RgbColor>,
    val dominantColor: RgbColor,
    val isBlackFrame: Boolean,
    val meanLuma: Float,
)

/**
 * Pure ARGB frame analyzer:
 * - Detects black/DRM frames (mean luma < ~6/255)
 * - Detects horizontal letterbox bars and excludes them from edge sampling
 * - Computes per-segment edge averages matching [AmbilightLayoutSpec]
 * - Computes dominant room color using a saturation*value weighted hue histogram
 */
object FrameAnalyzer {
    private const val BLACK_LUMA_THRESHOLD = 6f
    private const val LETTERBOX_LUMA_THRESHOLD = 10f
    private const val HUE_BINS = 36

    fun analyze(
        pixels: IntArray,
        width: Int,
        height: Int,
        layout: AmbilightLayoutSpec,
        expectedSegments: Int = layout.totalSegments,
    ): FrameAnalysis {
        if (width <= 0 || height <= 0 || pixels.size < width * height) {
            return FrameAnalysis(emptyList(), RgbColor(0, 0, 0), isBlackFrame = true, meanLuma = 0f)
        }

        // Mean frame luma for DRM/black detection.
        var lumaSum = 0.0
        val total = width * height
        for (i in 0 until total) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            lumaSum += 0.2126 * r + 0.7152 * g + 0.0722 * b
        }
        val meanLuma = (lumaSum / total).toFloat()
        if (meanLuma < BLACK_LUMA_THRESHOLD) {
            val segs = List(expectedSegments.coerceAtLeast(0)) { RgbColor(0, 0, 0) }
            return FrameAnalysis(segs, RgbColor(0, 0, 0), isBlackFrame = true, meanLuma = meanLuma)
        }

        // Detect top/bottom letterbox bars (up to 25% each side) so cinema bars don't wash out top/bottom segments.
        var activeTop = 0
        var activeBottom = height - 1
        val maxBar = height / 4
        while (activeTop < maxBar && rowMeanLuma(pixels, width, activeTop) < LETTERBOX_LUMA_THRESHOLD) {
            activeTop++
        }
        while (activeBottom > height - 1 - maxBar && rowMeanLuma(pixels, width, activeBottom) < LETTERBOX_LUMA_THRESHOLD) {
            activeBottom--
        }
        val activeHeight = (activeBottom - activeTop + 1).coerceAtLeast(1)

        val rects = layout.segmentRects()
        val rawSegments = rects.map { rect ->
            val x0 = (rect.left * width).roundToInt().coerceIn(0, width - 1)
            val x1 = (rect.right * width).roundToInt().coerceIn(x0 + 1, width)
            val y0 = (activeTop + rect.top * activeHeight).roundToInt().coerceIn(activeTop, activeBottom)
            val y1 = (activeTop + rect.bottom * activeHeight).roundToInt().coerceIn(y0 + 1, activeBottom + 1)
            sampleRegionAverage(pixels, width, x0, y0, x1, y1)
        }
        val segments = if (expectedSegments > 0 && rawSegments.size != expectedSegments) {
            List(expectedSegments) { i ->
                val mapped = ((i.toFloat() / expectedSegments) * rawSegments.size).toInt()
                    .coerceIn(0, (rawSegments.size - 1).coerceAtLeast(0))
                rawSegments.getOrElse(mapped) { RgbColor(0, 0, 0) }
            }
        } else {
            rawSegments
        }

        val dominant = computeDominantColor(pixels, width, activeTop, activeBottom)
        return FrameAnalysis(segments, dominant, isBlackFrame = false, meanLuma = meanLuma)
    }

    private fun rowMeanLuma(pixels: IntArray, width: Int, y: Int): Float {
        val rowStart = y * width
        var sum = 0.0
        for (x in 0 until width) {
            val p = pixels[rowStart + x]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            sum += 0.2126 * r + 0.7152 * g + 0.0722 * b
        }
        return (sum / width).toFloat()
    }

    private fun sampleRegionAverage(pixels: IntArray, width: Int, x0: Int, y0: Int, x1: Int, y1: Int): RgbColor {
        var rLinSum = 0.0
        var gLinSum = 0.0
        var bLinSum = 0.0
        var count = 0L
        var fallbackRLin = 0.0
        var fallbackGLin = 0.0
        var fallbackBLin = 0.0
        var fallbackCount = 0L
        for (y in y0 until y1) {
            val rowStart = y * width
            for (x in x0 until x1) {
                val p = pixels[rowStart + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val rLin = ColorMath.srgbToLinear(r)
                val gLin = ColorMath.srgbToLinear(g)
                val bLin = ColorMath.srgbToLinear(b)
                fallbackRLin += rLin; fallbackGLin += gLin; fallbackBLin += bLin; fallbackCount++
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                if (luma >= LETTERBOX_LUMA_THRESHOLD) {
                    rLinSum += rLin; gLinSum += gLin; bLinSum += bLin; count++
                }
            }
        }
        return if (count > 0L) {
            RgbColor(
                r = ColorMath.linearToSrgb((rLinSum / count).toFloat()),
                g = ColorMath.linearToSrgb((gLinSum / count).toFloat()),
                b = ColorMath.linearToSrgb((bLinSum / count).toFloat()),
            )
        } else if (fallbackCount > 0L) {
            RgbColor(
                r = ColorMath.linearToSrgb((fallbackRLin / fallbackCount).toFloat()),
                g = ColorMath.linearToSrgb((fallbackGLin / fallbackCount).toFloat()),
                b = ColorMath.linearToSrgb((fallbackBLin / fallbackCount).toFloat()),
            )
        } else {
            RgbColor(0, 0, 0)
        }
    }

    private fun computeDominantColor(pixels: IntArray, width: Int, y0: Int, y1: Int): RgbColor {
        val rawWeights = FloatArray(HUE_BINS)
        val cyanWeights = FloatArray(HUE_BINS)
        val rAccum = FloatArray(HUE_BINS)
        val gAccum = FloatArray(HUE_BINS)
        val bAccum = FloatArray(HUE_BINS)
        var neutralRLin = 0.0
        var neutralGLin = 0.0
        var neutralBLin = 0.0
        var neutralCount = 0
        var chromaticPixels = 0
        var cyanUiPixels = 0

        for (y in y0..y1) {
            val rowStart = y * width
            for (x in 0 until width) {
                val p = pixels[rowStart + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                neutralRLin += ColorMath.srgbToLinear(r)
                neutralGLin += ColorMath.srgbToLinear(g)
                neutralBLin += ColorMath.srgbToLinear(b)
                neutralCount++
                val hsv = ColorMath.rgbToHsv(RgbColor(r, g, b))
                val h = hsv[0]
                val s = hsv[1]
                val v = hsv[2]
                // Ignore near-black and near-white pixels for dominant hue selection.
                if (v < 0.08f || (v > 0.94f && s < 0.12f) || s < 0.15f) continue
                chromaticPixels++
                val isLauncherCyan = h in 190f..215f && s > 0.45f
                if (isLauncherCyan) cyanUiPixels++
                val w = s * v
                val bin = floor(h / (360f / HUE_BINS)).toInt().coerceIn(0, HUE_BINS - 1)
                rawWeights[bin] += w
                if (isLauncherCyan) cyanWeights[bin] += w
                rAccum[bin] += ColorMath.srgbToLinear(r) * w
                gAccum[bin] += ColorMath.srgbToLinear(g) * w
                bAccum[bin] += ColorMath.srgbToLinear(b) * w
            }
        }

        // Down-weight Launcher UI cyan (#38BDF8) accent buttons unless cyan truly dominates (>40%).
        val dampCyan = chromaticPixels > 0 && cyanUiPixels.toFloat() / chromaticPixels <= 0.40f
        var bestBin = -1
        var bestWeight = 0f
        for (i in 0 until HUE_BINS) {
            val effective = if (dampCyan) (rawWeights[i] - cyanWeights[i] * 0.75f).coerceAtLeast(0f) else rawWeights[i]
            if (effective > bestWeight) {
                bestWeight = effective
                bestBin = i
            }
        }
        return if (bestBin >= 0 && rawWeights[bestBin] > 0f) {
            val totalW = rawWeights[bestBin]
            RgbColor(
                r = ColorMath.linearToSrgb((rAccum[bestBin] / totalW)),
                g = ColorMath.linearToSrgb((gAccum[bestBin] / totalW)),
                b = ColorMath.linearToSrgb((bAccum[bestBin] / totalW)),
            )
        } else if (neutralCount > 0) {
            RgbColor(
                r = ColorMath.linearToSrgb((neutralRLin / neutralCount).toFloat()),
                g = ColorMath.linearToSrgb((neutralGLin / neutralCount).toFloat()),
                b = ColorMath.linearToSrgb((neutralBLin / neutralCount).toFloat()),
            )
        } else {
            RgbColor(0, 0, 0)
        }
    }
}
