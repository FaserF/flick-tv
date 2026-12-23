package de.faserf.desktop

import de.faserf.desktop.secrets.DesktopPluginSecretVault
import de.faserf.desktop.secrets.InMemorySecretStore
import de.faserf.desktop.state.DesktopPluginHost
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.plugin.PluginUiDslCodec
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopPluginStoreTest {
    @Test
    fun loadsOfficialBuiltinsAndRejectsUninstall() {
        val dir = Files.createTempDirectory("shl-plugin-host-test")
        try {
            val vault = DesktopPluginSecretVault(InMemorySecretStore())
            val host = DesktopPluginHost(dataDir = dir, secretVault = vault)
            val prefs = DesktopPreferences(mediaHubBaseUrl = "http://media.local:8080")
            host.initialize(prefs)

            val state = host.state.value
            val slugs = state.officialPlugins.map { it.slug }.toSet()
            assertEquals(setOf("media-hub", "jellyfin", "seerr", "homeassistant"), slugs)
            assertTrue(state.audioExtensions.isNotEmpty())
            assertEquals("http://media.local:8080", state.configs["media-hub"]?.options?.get("server_url"))

            // Built-in official plugins must refuse uninstallation.
            assertTrue(host.uninstallPlugin("media-hub").isFailure)
            assertTrue(host.uninstallPlugin("jellyfin").isFailure)
            assertTrue(host.uninstallPlugin("seerr").isFailure)
            assertTrue(host.uninstallPlugin("homeassistant").isFailure)

            // Updating an option syncs back cleanly to DesktopPreferences.
            var syncedUrl = ""
            val errs = host.updatePluginOptions("media-hub", mapOf("server_url" to "http://media2.local:8080")) { transform ->
                val updated = transform(prefs)
                syncedUrl = updated.mediaHubBaseUrl
                updated
            }
            assertTrue(errs.isEmpty(), "Expected no validation errors, got: $errs")
            assertEquals("http://media2.local:8080", syncedUrl)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun dpapiBackedSecretVaultStoresAndRemovesSecrets() {
        val vault = DesktopPluginSecretVault(InMemorySecretStore())
        vault.putSecret("seerr", "api_key", "tok-12345")
        assertEquals("tok-12345", vault.getSecret("seerr", "api_key"))
        assertTrue("api_key" in vault.listSecretKeys("seerr"))
        vault.removeSecret("seerr", "api_key")
        assertNull(vault.getSecret("seerr", "api_key"))
        assertFalse("api_key" in vault.listSecretKeys("seerr"))
    }

    @Test
    fun parsesPluginUiDslPreviewSafely() {
        val doc = PluginUiDslCodec.parse(
            """
            {
              "schemaVersion": "1.0",
              "nodes": [
                {"type": "badge", "text": "Preview"},
                {"type": "markdown_block", "markdown": "Generated UI"}
              ]
            }
            """.trimIndent(),
        )
        assertEquals(2, doc.nodes.size)
    }
}
