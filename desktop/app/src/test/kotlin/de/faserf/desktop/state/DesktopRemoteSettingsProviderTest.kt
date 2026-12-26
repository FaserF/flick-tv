// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.remotesettings.RemoteDevicePlatform
import de.faserf.remotesettings.RemoteSettingsEntryKind
import de.faserf.remotesettings.RemoteSettingsMutationRequest
import de.faserf.remotesettings.RemoteSettingsPillar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopRemoteSettingsProviderTest {
    @Test
    fun exportsFivePillarsAndMutatesPreferencesAndGatesShutdown() {
        var prefs = DesktopPreferences()
        val provider = DesktopRemoteSettingsProvider(
            deviceId = "pc-test",
            deviceName = "Test Notebook",
            preferencesProvider = { prefs },
            onUpdatePreferences = { fn -> prefs = fn(prefs) },
            onSystemAction = { _, _ -> org.json.JSONObject().put("ok", true) },
            onOpenMsSettings = { true },
        )
        val schema = provider.buildSchema()
        assertEquals(RemoteDevicePlatform.WINDOWS_DESKTOP, schema.platform)
        assertEquals(
            RemoteSettingsPillar.entries.toSet(),
            schema.sections.map { it.pillar }.toSet(),
        )

        // Destructive shutdown requires confirmation
        val gated = provider.applyMutation(
            RemoteSettingsMutationRequest("r1", "pc-test", "win_shutdown", RemoteSettingsEntryKind.OS_ACTION),
        )
        assertFalse(gated.ok)
        assertTrue(gated.requiresConfirmation)

        // Confirmed shutdown executes and bumps revision
        val shutdownOk = provider.applyMutation(
            RemoteSettingsMutationRequest("r2", "pc-test", "win_shutdown", RemoteSettingsEntryKind.OS_ACTION, confirmed = true),
        )
        assertTrue(shutdownOk.ok)
        assertEquals(2L, shutdownOk.revision)

        // Preference toggle mutates live
        val toggled = provider.applyMutation(
            RemoteSettingsMutationRequest("r3", "pc-test", "hide_unavailable_features", RemoteSettingsEntryKind.TOGGLE, boolValue = true),
        )
        assertTrue(toggled.ok)
        assertTrue(prefs.hideUnavailableFeatures)
        assertEquals(3L, toggled.revision)
    }
}
