package de.faserf.pluginstore

import de.faserf.common.FaserfRuntimeConfig
import de.faserf.plugin.InMemoryPluginSecretVault
import de.faserf.plugin.NormalizedGitHubRepo
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginPermission
import de.faserf.plugin.PluginRegistry
import de.faserf.plugin.PluginRepositoryEntry
import de.faserf.plugin.RemotePluginPackage
import de.faserf.plugin.sync.PluginFleetSyncEngine
import de.faserf.plugin.sync.PluginSecretCrypto
import de.faserf.plugin.sync.PluginSyncKind
import de.faserf.plugin.sync.PluginSyncLedger
import de.faserf.plugin.sync.PluginSyncRecord
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PluginStorePersistenceAndSyncTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sampleRemotePkg(slug: String = "demo-rhino", js: String): RemotePluginPackage {
        val manifest = PluginManifest(
            slug = slug,
            name = "Demo Rhino",
            version = "1.2.0",
            builtin = false,
            removable = true,
            permissions = listOf(PluginPermission.NETWORK),
            allowedDomains = listOf("api.example.org"),
        )
        return RemotePluginPackage(
            repo = NormalizedGitHubRepo(
                owner = "example",
                repo = "demo",
                branch = "main",
                subPath = slug,
                rawBaseUrl = "https://raw.githubusercontent.com/example/demo/main",
                repositoryJsonUrl = "https://raw.githubusercontent.com/example/demo/main/repository.json",
                htmlUrl = "https://github.com/example/demo",
            ),
            entry = PluginRepositoryEntry(slug = slug, name = "Demo Rhino", version = "1.2.0"),
            manifest = manifest,
            uiDocument = null,
            pluginJs = js,
            docsMd = "# Demo Rhino",
            translations = emptyMap(),
        )
    }

    @Test
    fun persistsInstalledBundleToDiskAndReloadsExecutingRhinoHooks() = runTest {
        val cfgDir = tempFolder.newFolder("cfg")
        val tpDir = tempFolder.newFolder("third_party")
        val js = """
            function homeShelves(ctx) {
              return { shelves: [{ id: "demo", title: "Demo Shelf", items: [{ id: "1", title: "Hello Rhino" }] }] };
            }
            function search(query, ctx) {
              return { hits: [{ id: "h1", title: "Match: " + query, score: 0.9 }] };
            }
            function executeAction(actionId, params, ctx) {
              return { success: true, message: "Ran " + actionId };
            }
            function healthCheck(ctx) {
              return { status: "healthy", message: "Rhino OK" };
            }
        """.trimIndent()

        val first = PluginStoreController(
            registry = PluginRegistry(),
            configStore = PluginConfigStore(cfgDir, InMemoryPluginSecretVault()),
            thirdPartyStorageDir = tpDir,
        )
        assertTrue(first.installRemotePackage(sampleRemotePkg(js = js)))

        val bundleDir = File(tpDir, "demo-rhino")
        assertTrue(File(bundleDir, "manifest.json").isFile)
        assertTrue(File(bundleDir, "plugin.js").isFile)
        assertTrue(File(bundleDir, "DOCS.md").isFile)
        assertTrue(File(bundleDir, "meta.json").isFile)

        // Fresh controller reloads persisted bundle from disk.
        val second = PluginStoreController(
            registry = PluginRegistry(),
            configStore = PluginConfigStore(cfgDir, InMemoryPluginSecretVault()),
            thirdPartyStorageDir = tpDir,
        )
        assertEquals(1, second.loadInstalledThirdPartyPlugins())
        val plugin = second.registry.get("demo-rhino")
        assertNotNull(plugin)

        val shelves = plugin!!.homeShelves()
        assertEquals(1, shelves.size)
        assertEquals("Hello Rhino", shelves.first().items.first().title)

        val hits = plugin.search("test")
        assertEquals(1, hits.size)
        assertEquals("Match: test", hits.first().title)

        val action = plugin.executeAction("ping", emptyMap())
        assertTrue(action.success)
        assertEquals("Ran ping", action.message)

        assertTrue(second.uninstallPlugin("demo-rhino").isSuccess)
        assertFalse(bundleDir.exists())
        assertTrue(PluginStoreSyncHelper.loadTombstones(tpDir).containsKey("demo-rhino"))
    }

    @Test
    fun syncLedgerEncryptsAndDecryptsSecretsPerSlug() = runTest {
        val cfgDir = tempFolder.newFolder("sync_cfg")
        val tpDir = tempFolder.newFolder("sync_tp")
        val vault = InMemoryPluginSecretVault()
        val store = PluginConfigStore(cfgDir, vault)
        val registry = PluginRegistry()
        val manifest = PluginManifest(
            slug = "media-hub",
            name = "Media Hub",
            version = "1.0.0",
            builtin = true,
            removable = false,
            secrets = listOf("api_token"),
        )
        registry.register(BuiltinPluginConfigBridge.createBuiltinPlugin(manifest, store) { FaserfRuntimeConfig() })
        store.putSecret("media-hub", "api_token", "super_secret_token")

        val ledger = PluginStoreSyncHelper.buildLocalLedger(
            registry = registry,
            configStore = store,
            storageDir = tpDir,
            audioExtensions = listOf(LiveAudioExtension("ytmusic", "YT Music", "1.0.0", enabled = true)),
            loginToken = "launcher_login_tok_123",
            deviceId = "phone-1",
        )
        val rec = ledger.records["media-hub"]!!
        assertNotNull(rec.encryptedSecrets)
        assertFalse(rec.encryptedSecrets!!.contains("super_secret_token"))
        assertEquals("super_secret_token", PluginSecretCrypto.decryptCompact("launcher_login_tok_123", "media-hub", rec.encryptedSecrets!!)["api_token"])
        assertEquals(PluginSyncKind.AUDIO_EXTENSION, ledger.records["audio:ytmusic"]?.kind)

        val decisions = PluginFleetSyncEngine().reconcile(
            local = ledger,
            remote = PluginSyncLedger(records = mapOf("media-hub" to PluginSyncRecord("media-hub", PluginSyncKind.BUILTIN, "1.0.0", updatedAtEpochMs = 0L))),
        )
        assertTrue(decisions.any { it.slug == "media-hub" })
    }
}
