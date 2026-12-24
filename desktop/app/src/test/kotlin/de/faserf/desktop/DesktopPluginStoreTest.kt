package de.faserf.desktop

import de.faserf.desktop.secrets.DesktopPluginSecretVault
import de.faserf.desktop.secrets.InMemorySecretStore
import de.faserf.desktop.state.DesktopPluginHost
import de.faserf.desktop.state.DesktopPluginPersistence
import de.faserf.desktop.state.DesktopPluginSecretsCipher
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.plugin.PluginHook
import de.faserf.plugin.PluginUiDslCodec
import de.faserf.plugin.PluginYamlParser
import kotlinx.coroutines.test.runTest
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
            assertEquals(
                setOf(
                    "media-hub",
                    "jellyfin",
                    "seerr",
                    "homeassistant",
                    "antigravity",
                    "streaming-hub",
                    "messaging-hub",
                    "app-store",
                    "google-home",
                ),
                slugs,
            )
            assertTrue(state.audioExtensions.isNotEmpty())
            assertEquals("http://media.local:8080", state.configs["media-hub"]?.options?.get("server_url"))

            // Built-in official plugins must refuse uninstallation.
            slugs.forEach { slug ->
                assertTrue(host.uninstallPlugin(slug).isFailure, "Expected built-in '$slug' to refuse uninstall")
            }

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

    @Test
    fun persistsReloadsAndExecutesRhinoPluginHook() = runTest {
        val dir = Files.createTempDirectory("shl-plugin-rhino-test")
        try {
            val yaml = """
                name: "Demo Plugin"
                version: "1.2.3"
                slug: "demo-plugin"
                description: "Rhino JS test"
            """.trimIndent()
            val js = """
                function homeShelves(ctx) {
                    return { title: "Hello Rhino", count: 3 };
                }
            """.trimIndent()
            val manifest = PluginYamlParser.parseManifest(yaml, defaultSlug = "demo-plugin")
            DesktopPluginPersistence(dir).save(manifest, yaml, js, null, "https://example.com/repo", "github")

            val host = DesktopPluginHost(dataDir = dir, secretVault = DesktopPluginSecretVault(InMemorySecretStore()))
            host.initialize(DesktopPreferences())
            assertTrue(host.state.value.installedPlugins.any { it.slug == "demo-plugin" })

            val hookRes = host.runPluginHook("demo-plugin", PluginHook.ON_HOME_SHELVES)
            assertTrue(hookRes.isSuccess, "Expected Rhino hook success, got: ${hookRes.exceptionOrNull()}")
            assertEquals("Hello Rhino", hookRes.getOrThrow().optString("title"))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun e2eeSecretsCipherRoundtrips() {
        val secrets = mapOf("api_key" to "super-secret-value", "token" to "abc123")
        val blob = DesktopPluginSecretsCipher.encryptSecrets(secrets, "bearer-token-xyz")
        assertFalse(blob.contains("super-secret-value"))
        val decrypted = DesktopPluginSecretsCipher.decryptSecrets(blob, "bearer-token-xyz")
        assertEquals(secrets, decrypted)
    }
}
