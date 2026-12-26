// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerBootstrapSyncClientTest {
    @Test
    fun applyServerBootstrapRespectsLocalOverridesAndIgnoresSecrets() {
        val current = FaserfRuntimeConfig(
            crossfadeSeconds = 8,
            haToken = "keep-my-secret",
            localOverrideKeysJson = ServerBootstrapSyncClient.encodeOverrideKeys(setOf("crossfade_s")),
        )
        val payload = JSONObject()
            .put("preset", "faserf_default")
            .put(
                "client_defaults",
                JSONObject()
                    .put("common", JSONObject().put("crossfade_s", 2).put("ha_token", "evil-overwrite").put("hide_unavailable_features", true))
                    .put("tv", JSONObject().put("home_top_spacer_dp", 120)),
            )
            .put("smarthome_entities", JSONObject().put("living_room_light", "light.living_main"))

        val res = ServerBootstrapSyncClient.applyServerBootstrap(current, payload, isTv = true, force = false, nowEpochMs = 42_000L)
        assertEquals("faserf_default", res.appliedPreset)
        assertEquals("keep-my-secret", res.config.haToken)
        assertEquals(8, res.config.crossfadeSeconds)
        assertTrue(res.skippedOverrideKeys.contains("crossfade_s"))
        assertTrue(res.config.hideUnavailableFeatures)
        assertEquals(120, res.config.homeTopSpacerDp)
        assertTrue(res.config.serverEntityMappingsJson.contains("light.living_main"))
        assertEquals(42_000L, res.config.lastServerBootstrapSyncAt)
    }

    @Test
    fun forceResyncOverwritesLocalOverridesAndClearsOverrideList() {
        val current = FaserfRuntimeConfig(
            activePreset = LauncherPreset.MINIMAL_STANDALONE.id,
            hideUnavailableFeatures = true,
            localOverrideKeysJson = ServerBootstrapSyncClient.encodeOverrideKeys(setOf("active_preset", "hide_unavailable_features")),
        )
        val payload = JSONObject()
            .put("preset", "default")
            .put("client_defaults", JSONObject().put("common", JSONObject().put("hide_unavailable_features", false)))

        val res = ServerBootstrapSyncClient.applyServerBootstrap(current, payload, isTv = false, force = true, nowEpochMs = 99L)
        assertEquals("default", res.config.activePreset)
        assertFalse(res.config.hideUnavailableFeatures)
        assertEquals("[]", res.config.localOverrideKeysJson)
        assertTrue(res.skippedOverrideKeys.isEmpty())
    }
}
