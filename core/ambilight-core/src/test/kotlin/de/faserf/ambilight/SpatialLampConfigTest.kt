// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.ambilight

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialLampConfigTest {
    @Test
    fun `living room preset contains four generic template lamps with positions`() {
        val wz = RoomPresets.LIVING_ROOM
        assertEquals(4, wz.size)
        val byId = wz.associateBy { it.entityId }
        assertEquals(LampZone.BEHIND_TV, byId.getValue("light.tv_backlight").zone)
        assertEquals(LampZone.LEFT, byId.getValue("light.floor_lamp_left").zone)
        assertEquals(LampZone.RIGHT, byId.getValue("light.floor_lamp_right_near").zone)
        assertEquals(LampDistance.NEAR, byId.getValue("light.floor_lamp_right_near").distance)
        assertEquals(LampZone.RIGHT, byId.getValue("light.floor_lamp_right_far").zone)
        assertEquals(LampDistance.FAR, byId.getValue("light.floor_lamp_right_far").distance)
    }

    @Test
    fun `bedroom preset contains two generic template lamps`() {
        val sz = RoomPresets.BEDROOM
        assertEquals(listOf("light.bedroom_floor_lamp", "light.bedroom_nightstand_lamp"), sz.map { it.entityId })
        assertTrue(sz.all { it.minBrightnessPct == 10 })
    }

    @Test
    fun `enum labels default to English`() {
        assertEquals("Left", LampZone.LEFT.label)
        assertEquals("Behind TV", LampZone.BEHIND_TV.label)
        assertEquals("Room", LampZone.AMBIENT.label)
        assertEquals("Near", LampDistance.NEAR.label)
        assertEquals("Medium", LampDistance.MID.label)
        assertEquals("Far", LampDistance.FAR.label)
    }

    @Test
    fun `json round trip preserves all fields and normalizes bounds`() {
        val raw = listOf(
            SpatialLampSpec("light.a", "Lamp A", LampZone.LEFT, LampDistance.FAR, minBrightnessPct = 30, maxBrightnessPct = 10, dynamicBrightness = false),
        )
        val decoded = RoomPresets.decodeLamps(RoomPresets.encodeLamps(raw))
        assertEquals(1, decoded.size)
        assertEquals(30, decoded[0].minBrightnessPct)
        assertEquals(30, decoded[0].maxBrightnessPct)
        assertFalse(decoded[0].dynamicBrightness)
        assertEquals(LampZone.LEFT, decoded[0].zone)
        assertEquals(LampDistance.FAR, decoded[0].distance)
    }
}
