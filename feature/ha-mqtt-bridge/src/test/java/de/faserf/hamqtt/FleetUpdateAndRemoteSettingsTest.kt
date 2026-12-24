// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import de.faserf.common.FaserfRuntimeConfig
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FleetUpdateAndRemoteSettingsTest {
    @Test
    fun haStatesParsesDeduplicatesAndGroups() {
        val raw = """
            [
              {
                "entity_id": "update.home_assistant_core_update",
                "state": "on",
                "attributes": {"friendly_name": "HA Core", "installed_version": "2026.12.2", "latest_version": "2026.12.3"}
              },
              {
                "entity_id": "update.tv_abc_launcher",
                "state": "on",
                "attributes": {"friendly_name": "TV Launcher"}
              },
              {
                "entity_id": "update.dell_komodo_runner",
                "state": "off",
                "attributes": {"friendly_name": "Dell Runner"}
              }
            ]
        """.trimIndent()
        val parsed = HaFleetUpdateClient.parseStatesJson(raw, excludedDeviceIds = setOf("tv_abc"))
        assertEquals(2, parsed.size)
        assertEquals("HA Core & OS", parsed[0].fleetGroup)
        assertTrue(parsed[0].hasUpdate)
        assertEquals("Servers & Komodo", parsed[1].fleetGroup)
        assertFalse(parsed[1].hasUpdate)
    }

    @Test
    fun remoteSettingsRedactsSecretsAndFiltersPatches() {
        val cfg = FaserfRuntimeConfig(
            deviceId = "pixel_1",
            deviceName = "Pixel",
            haToken = "super-secret-ha-token",
            mqttPassword = "super-secret-password",
            morphePortalToken = "super-secret-morphe-token",
            updateChannel = "beta",
        )
        val snap = RemoteSettingsSyncBridge.buildRedactedSnapshot(cfg, "android").toString()
        assertFalse(snap.contains("super-secret"))
        assertTrue(snap.contains("beta"))

        val patch = JSONObject()
            .put("update_channel", "dev")
            .put("ambilight_room_profile", "custom")
            .put("ambilight_whole_entities", "light.example_a,light.example_b")
            .put("ambilight_lamps_json", "[{\"entity_id\":\"light.example_b\",\"zone\":\"ambient\",\"distance\":\"far\"}]")
            .put("ha_token", "evil")
            .put("mqtt_password", "evil")
        val safe = RemoteSettingsSyncBridge.filterSafePatch(patch)
        assertEquals("dev", safe.optString("update_channel"))
        assertEquals("custom", safe.optString("ambilight_room_profile"))
        assertEquals("light.example_a,light.example_b", safe.optString("ambilight_whole_entities"))
        assertTrue(safe.optString("ambilight_lamps_json").contains("light.example_b"))
        assertFalse(safe.has("ha_token"))
        assertFalse(safe.has("mqtt_password"))
    }
}
