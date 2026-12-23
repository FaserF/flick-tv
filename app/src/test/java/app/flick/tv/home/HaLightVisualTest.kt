package app.flick.tv.home

import app.flick.tv.ambilight.HsColor
import app.flick.tv.ambilight.LightSnapshot
import app.flick.tv.ambilight.RgbColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HaLightVisualTest {
    @Test
    fun colorTempSnapshotResolvesWarmDisplayColorAndLabel() {
        val snap = LightSnapshot(
            entityId = "light.fernseher_leds",
            isOn = true,
            colorMode = "color_temp",
            brightness = 128,
            colorTempKelvin = 2200,
        )
        val visual = HaLightVisual.fromSnapshot(snap)
        assertTrue(visual.displayRgb.r > visual.displayRgb.g && visual.displayRgb.g > visual.displayRgb.b)
        assertEquals("50% · 2200K", visual.detailLabel)
    }

    @Test
    fun rgbAndHsSnapshotsPreserveExpectedColors() {
        val rgbSnap = LightSnapshot(
            entityId = "light.led_stehlampe",
            isOn = true,
            colorMode = "rgb",
            brightness = 255,
            rgbColor = RgbColor(255, 140, 40),
        )
        assertEquals(RgbColor(255, 140, 40), HaLightVisual.fromSnapshot(rgbSnap).displayRgb)
        assertEquals("100%", HaLightVisual.fromSnapshot(rgbSnap).detailLabel)

        val hsSnap = LightSnapshot(
            entityId = "light.led_stehlampe",
            isOn = true,
            colorMode = "hs",
            hsColor = HsColor(240f, 100f),
        )
        assertEquals(RgbColor(0, 0, 255), HaLightVisual.fromSnapshot(hsSnap).displayRgb)
    }

    @Test
    fun adaptiveLightingSwitchRoutesByRoom() {
        assertEquals(
            "switch.adaptive_lighting_schlafzimmer",
            HaLightVisual.adaptiveLightingSwitchFor("light.yeelink_bslamp2_22e2_light"),
        )
        assertEquals(
            "switch.adaptive_lighting_schlafzimmer",
            HaLightVisual.adaptiveLightingSwitchFor("light.stehlampe_schlafzimmer"),
        )
        assertEquals(
            "switch.adaptive_lighting_wohnzimmer",
            HaLightVisual.adaptiveLightingSwitchFor("light.led_stehlampe"),
        )
        assertEquals(
            "switch.adaptive_lighting_wohnzimmer",
            HaLightVisual.adaptiveLightingSwitchFor("light.fernseher_leds"),
        )
    }
}
