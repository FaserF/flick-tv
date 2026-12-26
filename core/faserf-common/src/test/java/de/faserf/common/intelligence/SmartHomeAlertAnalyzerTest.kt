// SPDX-License-Identifier: MIT
package de.faserf.common.intelligence

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SmartHomeAlertAnalyzerTest {
    @Test
    fun detectsAlertsEnergyAndFiltersNoisyEntities() {
        val entities = listOf(
            HaEntitySnapshot("binary_sensor.kitchen_window", "binary_sensor", "Kitchen Window", "on", deviceClass = "window"),
            HaEntitySnapshot("sensor.washer", "sensor", "Washer", "done"),
            HaEntitySnapshot("lock.front_door", "lock", "Front Door", "unlocked"),
            HaEntitySnapshot("light.living_room", "light", "Living Room", "on"),
            HaEntitySnapshot("light.router_status_led", "light", "Router Status LED", "on"),
            HaEntitySnapshot("light.xiaomi_ax3600_led_blue_network", "light", "Xiaomi AX3600 LED blue:network", "on"),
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
        assertTrue(snap.recommendedEntityIds.none { it.contains("router") || it.contains("ax3600") })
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

    @Test
    fun extractsSentinelAdvisoriesAndCorrelatesOracleVmSiblings() {
        val arr = JSONArray()
            .put(
                JSONObject()
                    .put("entity_id", "binary_sensor.ha_sentinel_security_advisory_alert")
                    .put("state", "on")
                    .put(
                        "attributes",
                        JSONObject()
                            .put("friendly_name", "HA Sentinel Security Advisory Alert")
                            .put("device_class", "problem")
                            .put("critical_or_high_count", 2)
                            .put(
                                "advisories",
                                JSONArray().put(
                                    JSONObject()
                                        .put("finding_id", "6bee8b1989bf67")
                                        .put("integration_name", "Google Find My Device"),
                                ),
                            ),
                    ),
            )
            .put(
                JSONObject()
                    .put("entity_id", "binary_sensor.oracle_vm_warnhinweise")
                    .put("state", "on")
                    .put(
                        "attributes",
                        JSONObject()
                            .put("friendly_name", "Oracle VM Warnhinweise")
                            .put("device_class", "problem"),
                    ),
            )
            .put(
                JSONObject()
                    .put("entity_id", "sensor.oracle_vm_freier_speicherplatz")
                    .put("state", "27.80")
                    .put("attributes", JSONObject().put("unit_of_measurement", "GB")),
            )
            .put(
                JSONObject()
                    .put("entity_id", "sensor.oracle_vm_status")
                    .put("state", "Idle"),
            )

        val snaps = SmartHomeAlertAnalyzer.fromHaStatesJson(arr)
        val result = SmartHomeAlertAnalyzer.analyze(snaps, german = true)
        val sentinel = result.alerts.first { it.entityId.contains("ha_sentinel") }
        val oracle = result.alerts.first { it.entityId.contains("oracle_vm") }

        assertEquals("2 kritisch: Google Find My Device", sentinel.detail)
        assertTrue(sentinel.detail.none { it.isDigit() && sentinel.detail.contains("6bee8b1989bf67") })
        assertTrue(oracle.detail.contains("27.80 GB"))
        assertTrue(oracle.detail.contains("Idle"))
    }

    @Test
    fun rejectsIdleProgramsAutomationsAndStaleDoneAppliances() {
        val now = Instant.parse("2026-12-26T06:00:00Z").toEpochMilli()
        val stale = Instant.parse("2026-12-26T04:00:00Z").toEpochMilli()
        val fresh = Instant.parse("2026-12-26T05:50:00Z").toEpochMilli()
        val entities = listOf(
            HaEntitySnapshot("input_select.rice_cooker_program", "input_select", "Reiskocher Programm", "schnelles Kochen"),
            HaEntitySnapshot("automation.remind_for_finished_airfryer", "automation", "Airfryer Assistent", "on"),
            HaEntitySnapshot("sensor.airfryer_state", "sensor", "Heißluftfritteuse", "fertig", lastChangedMs = stale),
            HaEntitySnapshot("sensor.washer_state", "sensor", "Waschmaschine", "fertig", lastChangedMs = fresh),
        )
        val result = SmartHomeAlertAnalyzer.analyze(entities, german = true, nowMs = now)
        assertEquals(1, result.alerts.size)
        assertEquals("Fertig: Waschmaschine", result.alerts.first().title)
    }
}
