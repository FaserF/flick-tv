package de.faserf.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TuningConfigSpecTest {
    @Test
    fun parsesValidBoolIntFloatAndRejectsOutOfRange() {
        val boolSpec = TuningConfig.specFor("ambilight_enabled")!!
        assertEquals(ParsedSettingValue.BoolVal(true), SettingParser.parse(boolSpec, "true").getOrThrow())
        assertEquals(ParsedSettingValue.BoolVal(false), SettingParser.parse(boolSpec, "off").getOrThrow())
        assertTrue(SettingParser.parse(boolSpec, "maybe").isFailure)

        val intervalSpec = TuningConfig.specFor("ambilight_min_interval_ms")!!
        assertEquals(ParsedSettingValue.IntVal(4000), SettingParser.parse(intervalSpec, "4000").getOrThrow())
        assertTrue(SettingParser.parse(intervalSpec, "100").isFailure)
        assertTrue(SettingParser.parse(intervalSpec, "999999").isFailure)

        val scaleSpec = TuningConfig.specFor("ui_text_scale")!!
        assertEquals(ParsedSettingValue.FloatVal(1.25f), SettingParser.parse(scaleSpec, "1.25").getOrThrow())
        assertTrue(SettingParser.parse(scaleSpec, "0.2").isFailure)
        assertTrue(SettingParser.parse(scaleSpec, "3.0").isFailure)
    }

    @Test
    fun defaultsIncludeAllElevenSegments() {
        val defaults = TuningConfig()
        assertEquals(11, defaults.segmentEntityList().size)
        assertEquals("light.fernseher_leds_segment_1", defaults.segmentEntityList().first())
        assertEquals("light.fernseher_leds_segment_11", defaults.segmentEntityList().last())
        assertEquals(1.2f, defaults.uiTextScale, 0.001f)
    }
}
