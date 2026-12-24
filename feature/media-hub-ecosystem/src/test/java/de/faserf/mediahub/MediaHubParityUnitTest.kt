package de.faserf.mediahub

import de.faserf.mediahub.controller.AbLoopRange
import de.faserf.mediahub.controller.AudioLabDspConfig
import de.faserf.mediahub.controller.AutoEqParser
import de.faserf.mediahub.controller.MidSideVocalProcessor
import de.faserf.mediahub.controller.SpectralAndBeatAnalyzer
import de.faserf.mediahub.controller.SpectralVerdict
import de.faserf.mediahub.controller.TogetherDriftMath
import de.faserf.mediahub.controller.UiLookThemeEngine
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaHubParityUnitTest {
    @Test
    fun `autoEq parses ParametricEQ lines and clamps gain`() {
        val parsed = AutoEqParser.parse(
            "Filter 1: ON PK Fc 62 Hz Gain 18.0 dB Q 1.4\nFilter 2: ON PK Fc 1000 Hz Gain -4.5 dB Q 2.0",
        )
        assertEquals(2, parsed.size)
        assertEquals(12f, parsed[0].gainDb, 0.01f)
        assertEquals(-4.5f, parsed[1].gainDb, 0.01f)
        val fitted = AutoEqParser.fitToTenBands(parsed)
        assertEquals(10, fitted.size)
    }

    @Test
    fun `abLoop and vocal suppression behave accurately`() {
        val loop = AbLoopRange(startMs = 10_000L, endMs = 20_000L)
        assertTrue(loop.isActive)
        assertNull(loop.loopJumpTarget(15_000L))
        assertEquals(10_000L, loop.loopJumpTarget(20_500L))

        val (outL, outR) = MidSideVocalProcessor.applyFrame(0.8f, 0.8f, vocalSuppress = true, stereoWidth = 1f)
        assertEquals(0f, outL, 0.001f)
        assertEquals(0f, outR, 0.001f)

        val cfg = AudioLabDspConfig().withBandGain(0, 20f)
        assertEquals(12f, cfg.bands[0].gainDb, 0.01f)
    }

    @Test
    fun `together drift nudges speed smoothly before hard seek`() {
        val dead = TogetherDriftMath.compute(15L)
        assertEquals(1.0f, dead.speedMultiplier, 0.0001f)
        assertFalse(dead.hardSeek)

        val nudge = TogetherDriftMath.compute(175L)
        assertTrue(nudge.speedMultiplier in 1.001f..1.01f)
        assertFalse(nudge.hardSeek)

        val hard = TogetherDriftMath.compute(500L)
        assertTrue(hard.hardSeek)
    }

    @Test
    fun `spectral classifier identifies lossless vs upsampled lossy`() {
        val lossless = FloatArray(256) { -100f }.also { it[250] = -40f }
        assertEquals(SpectralVerdict.LOSSLESS_VERIFIED, SpectralAndBeatAnalyzer.classifyShelf(lossless, 48_000).verdict)

        val lossy = FloatArray(256) { -100f }.also { it[160] = -40f }
        assertEquals(SpectralVerdict.UPSAMPLED_LOSSY_WARNING, SpectralAndBeatAnalyzer.classifyShelf(lossy, 44_100).verdict)
    }

    @Test
    fun `uiLook parser enforces dark luminance and valid nav order`() {
        val json = JSONObject().apply {
            put("colors", JSONObject().apply {
                put("accent", "#FF9E3D")
                put("background", "#140C08")
                put("surface", "#FFFFFF") // too bright, must be rejected
            })
            put("hide", JSONArray().put("home.dj"))
            put("styles", JSONObject().put("text", JSONObject().put("scale", 1.5)))
            put("order", JSONObject().put("nav", JSONArray().put("library").put("home").put("search")))
        }
        val look = UiLookThemeEngine.parseManifestUi(json)
        assertEquals("#FF9E3D", look.accentHex)
        assertEquals("#140C08", look.backgroundHex)
        assertNull(look.surfaceHex)
        assertTrue("home.dj" in look.hiddenParts)
        assertEquals(1.30f, look.textScale, 0.001f)
        assertEquals(listOf("library", "home", "search"), look.navOrder)
    }
}
