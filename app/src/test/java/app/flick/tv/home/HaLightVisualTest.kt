package app.flick.tv.home

import app.flick.tv.ambilight.HsColor
import app.flick.tv.ambilight.LightSnapshot
import app.flick.tv.ambilight.RgbColor
import de.faserf.ecosystem.ha.HaLiveEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HaLightVisualTest {
    @Test
    fun colorTempSnapshotResolvesWarmDisplayColorAndLabel() {
        val snap = LightSnapshot(
            entityId = "light.desk_strip",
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
            entityId = "light.floor_lamp",
            isOn = true,
            colorMode = "rgb",
            brightness = 255,
            rgbColor = RgbColor(255, 140, 40),
        )
        assertEquals(RgbColor(255, 140, 40), HaLightVisual.fromSnapshot(rgbSnap).displayRgb)
        assertEquals("100%", HaLightVisual.fromSnapshot(rgbSnap).detailLabel)

        val hsSnap = LightSnapshot(
            entityId = "light.floor_lamp",
            isOn = true,
            colorMode = "hs",
            hsColor = HsColor(240f, 100f),
        )
        assertEquals(RgbColor(0, 0, 255), HaLightVisual.fromSnapshot(hsSnap).displayRgb)
    }

    @Test
    fun adaptiveLightingSwitchRoutesDynamicallyFromLiveSwitches() {
        val switches = listOf(
            "switch.adaptive_lighting_bedroom",
            "switch.adaptive_lighting_lounge",
        )
        assertEquals(
            "switch.adaptive_lighting_bedroom",
            HaLightVisual.adaptiveLightingSwitchFor("light.bedroom_lamp", switches),
        )
        assertEquals(
            "switch.adaptive_lighting_lounge",
            HaLightVisual.adaptiveLightingSwitchFor("light.lounge_strip", switches),
        )
        assertNull(HaLightVisual.adaptiveLightingSwitchFor("light.kitchen_spot", switches))
        assertNull(HaLightVisual.adaptiveLightingSwitchFor("light.bedroom_lamp"))
    }

    @Test
    fun fromLiveEntityHydratesBrightnessWithoutHttpCalls() {
        val entity = HaLiveEntity(
            entityId = "light.office_lamp",
            domain = "light",
            name = "Office Lamp",
            state = "on",
            detail = "75%",
            brightness = 191,
        )
        val visual = HaLightVisual.fromLiveEntity(entity)
        assertTrue(visual.isOn)
        assertEquals(75, visual.brightnessPct)
        assertEquals("75%", visual.detailLabel)
    }

    @Test
    fun spatialMinBrightnessRespectsRoomPresetFloors() {
        val wz = de.faserf.ambilight.RoomPresets.LIVING_ROOM
        assertEquals(25, de.faserf.ambilight.RoomPresets.minBrightnessFor("light.tv_backlight", wz))
        assertEquals(20, de.faserf.ambilight.RoomPresets.minBrightnessFor("light.floor_lamp_left", wz))
        assertEquals(20, de.faserf.ambilight.RoomPresets.minBrightnessFor("light.floor_lamp_right_near", wz))
        assertEquals(15, de.faserf.ambilight.RoomPresets.minBrightnessFor("light.floor_lamp_right_far", wz))
        assertEquals(10, de.faserf.ambilight.RoomPresets.minBrightnessFor("light.unknown", wz, fallbackMinPct = 10))
    }
}
