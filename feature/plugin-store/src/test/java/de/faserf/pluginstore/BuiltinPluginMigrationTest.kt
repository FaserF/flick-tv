package de.faserf.pluginstore

import de.faserf.common.FaserfRuntimeConfig
import de.faserf.plugin.InMemoryPluginSecretVault
import de.faserf.plugin.PluginConfigStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BuiltinPluginMigrationTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun resolveRepoPluginsDir(): File {
        val candidates = listOf(
            File("plugins"),
            File("../plugins"),
            File("../../plugins"),
        )
        return candidates.first { it.isDirectory && File(it, "repository.json").isFile }
    }

    @Test
    fun loadsOfficialPluginsMonorepoAndMigratesLegacyCredentialsOnce() {
        val pluginsDir = resolveRepoPluginsDir()
        val catalog = BundledOfficialPluginsLoader.loadFromDirectory(pluginsDir)
        assertNotNull(catalog)
        assertEquals(37, catalog!!.officialPlugins.size)
        assertTrue(catalog.audioExtensions.size >= 4)

        val slugs = catalog.officialPlugins.map { it.manifest.slug }.toSet()
        assertEquals(BuiltinPluginConfigMappings.ALL_OFFICIAL_SLUGS, slugs)

        val agyManifest = catalog.officialPlugins.first { it.manifest.slug == "antigravity" }.manifest
        assertEquals(listOf("homeassistant"), agyManifest.requiresPlugins)
        assertEquals(false, agyManifest.options["enabled"])
        assertEquals(true, agyManifest.options["agy_skin_mascot_enabled"])
        assertEquals(false, agyManifest.options["global_companion_enabled"])

        catalog.officialPlugins.forEach { asset ->
            assertTrue("${asset.manifest.slug} must be builtin", asset.manifest.builtin)
            assertEquals("${asset.manifest.slug} schema_version must be 2.0", "2.0", asset.manifest.schemaVersion)
            if (asset.manifest.slug == BuiltinPluginConfigBridge.SLUG_APP_STORE) {
                assertTrue("app-store must be coreProtected", asset.manifest.coreProtected)
                assertFalse("app-store must not be removable", asset.manifest.removable)
            } else {
                assertFalse("${asset.manifest.slug} must not be coreProtected", asset.manifest.coreProtected)
                assertTrue("${asset.manifest.slug} must be removable (soft-uninstall)", asset.manifest.removable)
            }
        }

        val vault = InMemoryPluginSecretVault()
        val configStore = PluginConfigStore(tempFolder.newFolder("plugin_cfg"), vault)
        val legacyRuntime = FaserfRuntimeConfig(
            mediaHubUrl = "https://hub.example.org",
            mediaHubToken = "media_tok_abc",
            seerrUrl = "https://seerr.example.org",
            seerrApiKey = "seerr_key_xyz",
            haUrl = "https://ha.example.org",
            haToken = "ha_tok_999",
            mqttPassword = "mqtt_pass_888",
        )

        val mediaHubManifest = catalog.officialPlugins.first { it.manifest.slug == "media-hub" }.manifest
        val firstRun = BuiltinPluginConfigBridge.migrateFromRuntimeConfig(mediaHubManifest, configStore, legacyRuntime)
        assertTrue(firstRun)
        assertEquals("https://hub.example.org", configStore.load(mediaHubManifest).options["server_url"])
        assertEquals("media_tok_abc", configStore.getSecret("media-hub", "api_token"))

        // Second migration must be a strict idempotent no-op.
        val secondRun = BuiltinPluginConfigBridge.migrateFromRuntimeConfig(
            mediaHubManifest,
            configStore,
            legacyRuntime.copy(mediaHubUrl = "https://should-not-overwrite.example.org"),
        )
        assertFalse(secondRun)
        assertEquals("https://hub.example.org", configStore.load(mediaHubManifest).options["server_url"])
    }
}
