// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.ambilight

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialLampConfigTest {
    @Test
    fun `wohnzimmer preset contains all four lamps with confirmed positions`() {
        val wz = RoomPresets.WOHNZIMMER
        assertEquals(4, wz.size)
        val byId = wz.associateBy { it.entityId }
        assertEquals(LampZone.BEHIND_TV, byId.getValue("light.fernseher_leds").zone)
        assertEquals(LampZone.LEFT, byId.getValue("light.led_stehlampe").zone)
        assertEquals(LampZone.RIGHT, byId.getValue("light.stehlampe_esstisch").zone)
        assertEquals(LampDistance.NEAR, byId.getValue("light.stehlampe_esstisch").distance)
        assertEquals(LampZone.RIGHT, byId.getValue("light.stehlampe").zone)
        assertEquals(LampDistance.FAR, byId.getValue("light.stehlampe").distance)
    }

    @Test
    fun `schlafzimmer preset contains only confirmed two lamps`() {
        val sz = RoomPresets.SCHLAFZIMMER
        assertEquals(listOf("light.stehlampe_schlafzimmer", "light.yeelink_bslamp2_22e2_light"), sz.map { it.entityId })
        assertTrue(sz.all { it.minBrightnessPct == 10 })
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
