package app.flick.tv.ambilight

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameAnalyzerTest {
    private fun solidFrame(w: Int, h: Int, r: Int, g: Int, b: Int): IntArray {
        val argb = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        return IntArray(w * h) { argb }
    }

    @Test
    fun layoutParsesElevenSegmentsInExpectedOrder() {
        val spec = AmbilightLayoutSpec.parse("start=bottom_left,dir=cw,left=3,top=5,right=3,bottom=0")
        assertEquals(11, spec.totalSegments)
        val rects = spec.segmentRects()
        assertEquals(11, rects.size)
        // First segment is bottom-left going up (left edge, high bottom value).
        assertEquals(0f, rects[0].left, 0.001f)
        assertEquals(1f, rects[0].bottom, 0.001f)
        // Segment index 3..7 are top edge left->right.
        assertEquals(0f, rects[3].top, 0.001f)
        assertEquals(0f, rects[3].left, 0.001f)
        assertEquals(1f, rects[7].right, 0.001f)
        // Last segment is bottom-right.
        assertEquals(1f, rects[10].right, 0.001f)
        assertEquals(1f, rects[10].bottom, 0.001f)
    }

    @Test
    fun blackFrameIsDetected() {
        val spec = AmbilightLayoutSpec.parse("start=bottom_left,dir=cw,left=3,top=5,right=3,bottom=0")
        val analysis = FrameAnalyzer.analyze(solidFrame(64, 36, 2, 2, 2), 64, 36, spec)
        assertTrue(analysis.isBlackFrame)
    }

    @Test
    fun letterboxBarsAreIgnoredForTopEdgeColor() {
        val w = 64
        val h = 36
        val px = solidFrame(w, h, 0, 180, 255)
        // Paint black cinema bars on top and bottom 6 rows (~16%).
        val black = (0xFF shl 24)
        for (y in 0 until 6) {
            for (x in 0 until w) {
                px[y * w + x] = black
                px[(h - 1 - y) * w + x] = black
            }
        }
        val spec = AmbilightLayoutSpec.parse("start=bottom_left,dir=cw,left=3,top=5,right=3,bottom=0")
        val analysis = FrameAnalyzer.analyze(px, w, h, spec)
        assertFalse(analysis.isBlackFrame)
        val topMid = analysis.segmentColors[5]
        assertTrue("Expected cyan-blue top color instead of letterbox black, got $topMid", topMid.b > 200 && topMid.g > 140)
    }

    @Test
    fun dominantColorPrefersSaturatedHueOverGrayBackground() {
        val w = 64
        val h = 36
        val px = solidFrame(w, h, 140, 140, 140)
        val orange = (0xFF shl 24) or (255 shl 16) or (120 shl 8) or 0
        for (y in 10 until 26) {
            for (x in 20 until 44) {
                px[y * w + x] = orange
            }
        }
        val spec = AmbilightLayoutSpec.parse("start=bottom_left,dir=cw,left=3,top=5,right=3,bottom=0")
        val analysis = FrameAnalyzer.analyze(px, w, h, spec)
        assertTrue("Expected orange dominant color, got ${analysis.dominantColor}", analysis.dominantColor.r > 220 && analysis.dominantColor.b < 40)
    }

    @Test
    fun dominantColorDownweightsSmallLauncherCyanAccent() {
        val w = 64
        val h = 36
        // Warm amber scene fills most of the frame.
        val px = solidFrame(w, h, 195, 130, 75)
        // Small cyan (#38BDF8) Launcher UI pill/button (~12% of pixels).
        val cyan = (0xFF shl 24) or (0x38 shl 16) or (0xBD shl 8) or 0xF8
        for (y in 2 until 8) {
            for (x in 2 until 28) {
                px[y * w + x] = cyan
            }
        }
        val spec = AmbilightLayoutSpec.parse("start=bottom_left,dir=cw,left=3,top=5,right=3,bottom=0")
        val analysis = FrameAnalyzer.analyze(px, w, h, spec)
        assertTrue(
            "Expected warm amber to win over small cyan UI button, got ${analysis.dominantColor}",
            analysis.dominantColor.r > analysis.dominantColor.b,
        )
    }

    @Test
    fun regionAverageUsesLinearRgbNotSrgb() {
        val w = 32
        val h = 32
        val px = IntArray(w * h) { i ->
            if ((i % 2) == 0) (0xFF shl 24) or (255 shl 16) else (0xFF shl 24)
        }
        val spec = AmbilightLayoutSpec.parse("start=bottom_left,dir=cw,left=1,top=0,right=0,bottom=0")
        val analysis = FrameAnalyzer.analyze(px, w, h, spec)
        val r = analysis.segmentColors[0].r
        // Linear average of 0 and 1.0 -> 0.5 linear -> ~188 sRGB (naive sRGB gives ~127).
        assertTrue("Expected linear RGB red average > 165, got $r", r > 165)
    }
}
