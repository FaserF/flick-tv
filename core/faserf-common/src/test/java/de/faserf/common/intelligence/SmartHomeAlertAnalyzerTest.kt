// SPDX-License-Identifier: MIT
package de.faserf.common.intelligence

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartHomeAlertAnalyzerTest {
    @Test
    fun detectsAlertsEnergyAndFiltersNoisyEntities() {
        val entities = listOf(
            HaEntitySnapshot("binary_sensor.kitchen_window", "binary_sensor", "Kitchen Window", "on", deviceClass = "window"),
            HaEntitySnapshot("sensor.washer", "sensor", "Washer", "done"),
            HaEntitySnapshot("lock.front_door", "lock", "Front Door", "unlocked"),
            HaEntitySnapshot("light.living_room", "light", "Living Room", "on"),
            HaEntitySnapshot("light.router_status_led", "light", "Router Status LED", "on"),
            HaEntitySnapshot("sensor.pv_power", "sensor", "Solar PV", "2450", unit = "W"),
            HaEntitySnapshot("sensor.grid_power", "sensor", "House Consumption", "610", unit = "W"),
            HaEntitySnapshot("sensor.solar_battery_soc", "sensor", "Home Battery SoC", "78", unit = "%"),
            HaEntitySnapshot("climate.office", "climate", "Office", "heat", currentTemp = "21.5"),
        )
        val snap = SmartHomeAlertAnalyzer.analyze(entities, hourOfDay = 20, german = false)
        assertEquals(3, snap.alerts.size)
        assertEquals(SmartHomeAlertSeverity.CRITICAL, snap.alerts[0].severity)
        assertEquals(1, snap.lightsOnCount)
        assertEquals(listOf("Living Room"), snap.activeLights)
        assertEquals(2450, snap.pvWatts)
        assertEquals(610, snap.powerWatts)
        assertEquals(78, snap.batterySocPct)
        assertEquals(21.5, snap.avgClimateTemp!!, 0.01)
        assertTrue(snap.recommendedEntityIds.none { it.contains("router") })
    }

    @Test
    fun parsesRawHaStatesJsonArray() {
        val arr = JSONArray().put(
            JSONObject()
                .put("entity_id", "binary_sensor.balcony_door")
                .put("state", "on")
                .put("attributes", JSONObject().put("friendly_name", "Balcony Door").put("device_class", "door")),
        )
        val snaps = SmartHomeAlertAnalyzer.fromHaStatesJson(arr)
        assertEquals(1, snaps.size)
        val result = SmartHomeAlertAnalyzer.analyze(snaps, german = true)
        assertEquals("Offen: Balcony Door", result.alerts.first().title)
    }
}
