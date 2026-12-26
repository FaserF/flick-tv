package de.faserf.desktop

import de.faserf.desktop.secrets.DesktopPluginSecretVault
import de.faserf.desktop.secrets.InMemorySecretStore
import de.faserf.desktop.state.DesktopPluginFilter
import de.faserf.desktop.state.DesktopPluginHost
import de.faserf.desktop.state.DesktopPluginPersistence
import de.faserf.desktop.state.DesktopPluginSecretsCipher
import de.faserf.desktop.state.DesktopPluginV2Support
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.plugin.PluginHook
import de.faserf.plugin.PluginPlatform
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
            assertTrue(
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
                    "pwa-apps",
                    "omnidesk-peripherals",
                ).all { it in slugs },
                "Expected core v2 catalog slugs in $slugs",
            )
            assertTrue(state.audioExtensions.isNotEmpty())
            assertEquals("http://media.local:8080", state.configs["media-hub"]?.options?.get("server_url"))

            // Mini-OS kernel targets Windows platform and enforces Core OS lock on app-store.
            assertEquals(PluginPlatform.WINDOWS, host.miniOsKernel.platform)
            assertTrue(host.miniOsKernel.state.value.booted)
            assertTrue(host.uninstallPlugin("app-store").isFailure, "Expected core-protected 'app-store' to refuse hard uninstall")
            assertTrue(host.softUninstallPlugin("app-store").isFailure, "Expected core-protected 'app-store' to refuse soft uninstall")

            // Removable official plugin supports soft-uninstall + reinstall while preserving options.
            assertTrue(host.isPluginActive("pwa-apps"))
            assertTrue(host.softUninstallPlugin("pwa-apps").isSuccess)
            assertFalse(host.isPluginActive("pwa-apps"))
            assertTrue(host.reinstallPlugin("pwa-apps").isSuccess)
            assertTrue(host.isPluginActive("pwa-apps"))

            // Platform gating: OmniDesk is Windows-supported (opt-in by default), Android-only plugins are filtered out.
            val omni = host.registry.get("omnidesk-peripherals")!!.manifest
            assertTrue(host.supportsWindows(omni))
            assertFalse(host.isPluginActive("omnidesk-peripherals"))
            host.setPluginEnabled("omnidesk-peripherals", true)
            assertTrue(host.isPluginActive("omnidesk-peripherals"))
            val kids = host.registry.get("kids-profiles")!!.manifest
            assertFalse(host.supportsWindows(kids))
            assertFalse(host.isPluginActive("kids-profiles"))
            val notifBlocker = host.registry.get("notification-blocker")!!.manifest
            assertFalse(host.supportsWindows(notifBlocker))
            assertFalse(host.isPluginActive("notification-blocker"))

            // Category filtering helper recognizes v2 kinds/facets.
            assertTrue(DesktopPluginV2Support.matchesFilter(omni, DesktopPluginFilter.INTERFACES))
            assertTrue(DesktopPluginV2Support.matchesFilter(host.registry.get("app-store")!!.manifest, DesktopPluginFilter.VIRTUAL_APPS))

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
