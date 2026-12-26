// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.configbackup.ConfigPlatform
import de.faserf.configbackup.ConfigSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopConfigBackupTest {
    @Test
    fun roundTripsDesktopPrefsJsonAndZipAndSecrets() {
        val prefs = DesktopPreferences(
            language = "de",
            forceTvMode = true,
            haUrl = "https://ha.example.com",
            mediaHubBaseUrl = "https://hub.example.com",
            omnideskEnabled = true,
        )
        val (doc, jsonBytes) = DesktopConfigBackupAdapter.exportBytes(prefs, asZip = false, passphrase = "test-passphrase")
        assertEquals(ConfigPlatform.WINDOWS_DESKTOP, doc.meta.platform)
        val parsed = DesktopConfigBackupAdapter.parseBytes(jsonBytes)
        val (restored, _) = DesktopConfigBackupAdapter.applyDocument(DesktopPreferences(), parsed, ConfigSection.ALL, "test-passphrase")
        assertEquals("de", restored.language)
        assertTrue(restored.forceTvMode)
        assertTrue(restored.omnideskEnabled)

        val (_, zipBytes) = DesktopConfigBackupAdapter.exportBytes(prefs, asZip = true)
        val zipParsed = DesktopConfigBackupAdapter.parseBytes(zipBytes)
        assertNotNull(zipParsed.meta.contentSha256)
    }

    @Test
    fun importsLegacyRawDesktopSettingsJson() {
        val raw = DesktopPreferences(language = "de", activePreset = "faserf_default").exportJson().toByteArray(Charsets.UTF_8)
        val parsed = DesktopConfigBackupAdapter.parseBytes(raw)
        val (restored, _) = DesktopConfigBackupAdapter.applyDocument(DesktopPreferences(), parsed)
        assertEquals("de", restored.language)
        assertEquals("faserf_default", restored.activePreset)
    }
}
