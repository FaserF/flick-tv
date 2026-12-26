package de.faserf.pluginstore

import de.faserf.common.FaserfRuntimeConfig
import de.faserf.plugin.InMemoryPluginSecretVault
import de.faserf.plugin.NormalizedGitHubRepo
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginOptionSpec
import de.faserf.plugin.PluginOptionType
import de.faserf.plugin.PluginPermission
import de.faserf.plugin.PluginRegistry
import de.faserf.plugin.PluginRepositoryEntry
import de.faserf.plugin.RemotePluginPackage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginStoreControllerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sampleBuiltin() = PluginManifest(
        slug = "media-hub",
        name = "Media Hub",
        version = "1.0.0",
        schemaVersion = "2.0",
        builtin = true,
        removable = true,
        coreProtected = false,
        engine = "native:media-hub",
        options = mapOf("enabled" to true, "server_url" to "https://media.example.org"),
        schema = mapOf(
            "enabled" to PluginOptionSpec("enabled", PluginOptionType.BOOL),
            "server_url" to PluginOptionSpec("server_url", PluginOptionType.URL),
        ),
        secrets = listOf("api_token"),
    )

    private fun sampleCoreStore() = PluginManifest(
        slug = "app-store",
        name = "Native App Store",
        version = "1.0.0",
        schemaVersion = "2.0",
        builtin = true,
        removable = false,
        coreProtected = true,
        engine = "native:app-store",
    )

    private fun newController(runtimeRef: Array<FaserfRuntimeConfig>): PluginStoreController {
        val store = PluginConfigStore(tempFolder.newFolder("cfg"), InMemoryPluginSecretVault())
        return PluginStoreController(
            registry = PluginRegistry(),
            configStore = store,
            runtimeConfigProvider = { runtimeRef[0] },
            runtimeConfigUpdater = { transform -> runtimeRef[0] = transform(runtimeRef[0]) },
            thirdPartyStorageDir = tempFolder.newFolder("third_party"),
        )
    }

    @Test
    fun coreProtectedCannotBeUninstalledAndRemovableBuiltinSoftUninstallsAndSyncs() = runTest {
        val runtime = arrayOf(FaserfRuntimeConfig())
        val controller = newController(runtime)
        controller.registry.register(
            BuiltinPluginConfigBridge.createBuiltinPlugin(sampleBuiltin(), controller.configStore) { runtime[0] },
        )
        controller.registry.register(
            BuiltinPluginConfigBridge.createBuiltinPlugin(sampleCoreStore(), controller.configStore) { runtime[0] },
        )

        val coreUninstall = controller.uninstallPlugin("app-store")
        assertTrue(coreUninstall.isFailure)
        assertNotNull(controller.registry.get("app-store"))

        val softUninstall = controller.softUninstallPlugin("media-hub")
        assertTrue(softUninstall.isSuccess)
        assertNotNull(controller.registry.get("media-hub"))
        assertFalse(controller.isPluginActive("media-hub"))

        val reinstall = controller.reinstallPlugin("media-hub")
        assertTrue(reinstall.isSuccess)
        assertTrue(controller.isPluginActive("media-hub"))

        val saved = controller.savePluginConfig(
            slug = "media-hub",
            options = mapOf("enabled" to true, "server_url" to "https://audio.example.org/"),
            secrets = mapOf("api_token" to "tok_secret_123"),
        )
        assertTrue(saved)
        assertEquals("https://audio.example.org", runtime[0].mediaHubUrl)
        assertEquals("tok_secret_123", runtime[0].mediaHubToken)

        val exported = controller.exportPluginConfigJson("media-hub", includeSecrets = false)
        assertNotNull(exported)
        assertFalse(exported!!.contains("tok_secret_123"))
        assertTrue(controller.resetPluginToDefaults("media-hub"))
    }

    @Test
    fun schemaValidationRejectsInvalidUrl() {
        val runtime = arrayOf(FaserfRuntimeConfig())
        val controller = newController(runtime)
        controller.registry.register(
            BuiltinPluginConfigBridge.createBuiltinPlugin(sampleBuiltin(), controller.configStore) { runtime[0] },
        )
        val saved = controller.savePluginConfig(
            slug = "media-hub",
            options = mapOf("enabled" to true, "server_url" to "not-a-valid-url"),
        )
        assertFalse(saved)
        assertTrue(controller.uiState.value.validationErrors.isNotEmpty())
    }

    @Test
    fun thirdPartyGitHubPluginRequiresApprovalOnEscalatedPermissionsAndCanUninstall() {
        val runtime = arrayOf(FaserfRuntimeConfig())
        val controller = newController(runtime)
        val manifest = PluginManifest(
            slug = "community-shelf",
            name = "Community Shelf",
            version = "1.0.0",
            builtin = false,
            removable = true,
            permissions = listOf(PluginPermission.NETWORK),
            allowedDomains = listOf("api.example.org"),
        )
        val remote = RemotePluginPackage(
            repo = NormalizedGitHubRepo(
                owner = "example",
                repo = "plugin",
                branch = "main",
                subPath = "community-shelf",
                rawBaseUrl = "https://raw.githubusercontent.com/example/plugin/main",
                repositoryJsonUrl = "https://raw.githubusercontent.com/example/plugin/main/repository.json",
                htmlUrl = "https://github.com/example/plugin",
            ),
            entry = PluginRepositoryEntry(
                slug = "community-shelf",
                name = "Community Shelf",
                version = "1.0.0",
            ),
            manifest = manifest,
            uiDocument = null,
            pluginJs = "function onHomeShelves() { return []; }",
            docsMd = "# Community Shelf",
            translations = emptyMap(),
        )

        controller.requestInstallRemotePackage("https://github.com/example/plugin", remote)
        assertNotNull(controller.uiState.value.pendingApproval)
        controller.confirmPendingInstall()
        assertNull(controller.uiState.value.pendingApproval)
        assertNotNull(controller.registry.get("community-shelf"))

        val removed = controller.uninstallPlugin("community-shelf")
        assertTrue(removed.isSuccess)
        assertNull(controller.registry.get("community-shelf"))
    }

    @Test
    fun tabParsingHandlesDeepLinkAliases() {
        assertEquals(PluginStoreTab.OFFICIAL, PluginStoreTab.fromId("official"))
        assertEquals(PluginStoreTab.AUDIO_EXTENSIONS, PluginStoreTab.fromId("audio"))
        assertEquals(PluginStoreTab.GITHUB_PLUGINS, PluginStoreTab.fromId("github"))
        assertEquals(PluginStoreTab.AI_STUDIO, PluginStoreTab.fromId("ai-studio"))
        assertEquals(PluginStoreTab.OFFICIAL, PluginStoreTab.fromId("unknown"))
    }
}
