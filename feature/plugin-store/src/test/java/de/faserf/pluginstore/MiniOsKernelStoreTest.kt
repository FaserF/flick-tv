// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.pluginstore

import de.faserf.common.FaserfRuntimeConfig
import de.faserf.plugin.InMemoryPluginSecretVault
import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.PluginAvailability
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginKind
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginPlatform
import de.faserf.plugin.PluginPlatformMode
import de.faserf.plugin.PluginRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MiniOsKernelStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun resolveRepoPluginsDir(): File {
        val candidates = listOf(File("plugins"), File("../plugins"), File("../../plugins"))
        return candidates.first { it.isDirectory && File(it, "repository.json").isFile }
    }

    private fun createBootstrappedController(platform: PluginPlatform): PluginStoreController {
        val store = PluginConfigStore(tempFolder.newFolder("cfg_${platform.wireName}_${System.nanoTime()}"), InMemoryPluginSecretVault())
        val runtime = arrayOf(FaserfRuntimeConfig())
        val controller = PluginStoreController(
            registry = PluginRegistry(),
            configStore = store,
            runtimeConfigProvider = { runtime[0] },
            runtimeConfigUpdater = { transform -> runtime[0] = transform(runtime[0]) },
            thirdPartyStorageDir = tempFolder.newFolder("tp_${platform.wireName}_${System.nanoTime()}"),
            currentPlatform = platform,
        )
        val catalog = BundledOfficialPluginsLoader.loadFromDirectory(resolveRepoPluginsDir())
        assertNotNull(catalog)
        controller.bootstrapCatalog(catalog!!)
        return controller
    }

    @Test
    fun loadsAll36V2PluginsAndReportsPlatformSupport() {
        val tv = createBootstrappedController(PluginPlatform.ANDROID_TV)
        assertEquals(54, tv.uiState.value.officialPlugins.size)
        assertTrue(tv.uiState.value.officialPlugins.all { it.manifest.schemaVersion == "2.0" })

        val omnideskTv = tv.uiState.value.officialPlugins.first { it.slug == "omnidesk-peripherals" }
        assertFalse(omnideskTv.isSupportedOnCurrentPlatform)
        assertEquals("Available on: Win, Web", omnideskTv.unsupportedPlatformHint())
        assertTrue(omnideskTv.isOptIn)
        assertFalse(tv.isPluginActive("omnidesk-peripherals"))

        val scTv = tv.uiState.value.officialPlugins.first { it.slug == "switchcraft" }
        assertFalse(scTv.isSupportedOnCurrentPlatform)
        assertTrue(scTv.isOptIn)
        assertEquals(listOf("local_windows_agent"), scTv.companionRequirements)
        assertFalse(tv.isPluginActive("switchcraft"))

        val phone = createBootstrappedController(PluginPlatform.ANDROID_PHONE)
        val omnideskPhone = phone.uiState.value.officialPlugins.first { it.slug == "omnidesk-peripherals" }
        assertFalse(omnideskPhone.isSupportedOnCurrentPlatform)
        assertFalse(phone.isPluginActive("omnidesk-peripherals"))
    }

    @Test
    fun softUninstallAndReinstallJellyfinAndPwaAppsRetainManifestAndFlipState() {
        val controller = createBootstrappedController(PluginPlatform.ANDROID_PHONE)

        for (slug in listOf("jellyfin", "pwa-apps")) {
            assertTrue("$slug should start active", controller.isPluginActive(slug))
            val removed = controller.softUninstallPlugin(slug)
            assertTrue("$slug soft-uninstall must succeed", removed.isSuccess)

            // Manifest remains in registry and in officialPlugins for 1-tap reinstall.
            assertNotNull(controller.registry.get(slug))
            val cardAfterUninstall = controller.uiState.value.officialPlugins.first { it.slug == slug }
            assertFalse("$slug installed should be false", cardAfterUninstall.installed)
            assertFalse("$slug should not be active", controller.isPluginActive(slug))

            val reinstalled = controller.reinstallPlugin(slug)
            assertTrue("$slug reinstall must succeed", reinstalled.isSuccess)
            val cardAfterReinstall = controller.uiState.value.officialPlugins.first { it.slug == slug }
            assertTrue("$slug installed should be true", cardAfterReinstall.installed)
            assertTrue("$slug enabled should be true", cardAfterReinstall.isEnabled)
            assertTrue("$slug should be active again", controller.isPluginActive(slug))
        }
    }

    @Test
    fun appStoreIsCoreProtectedAndCannotBeUninstalledOrDisabled() {
        val controller = createBootstrappedController(PluginPlatform.ANDROID_TV)
        val appStoreCard = controller.uiState.value.officialPlugins.first { it.slug == "app-store" }
        assertTrue(appStoreCard.coreProtected)
        assertFalse(appStoreCard.removable)

        assertTrue(controller.softUninstallPlugin("app-store").isFailure)
        assertTrue(controller.uninstallPlugin("app-store").isFailure)
        assertFalse(controller.setEnabled("app-store", false))
        assertTrue(controller.isPluginActive("app-store"))
    }

    @Test
    fun categoryFiltersPartitionOfficialCatalog() {
        val controller = createBootstrappedController(PluginPlatform.ANDROID_PHONE)
        controller.selectCategory(PluginStoreCategoryFilter.INTERFACES)
        assertTrue(controller.uiState.value.filteredOfficialPlugins.isNotEmpty())
        assertTrue(controller.uiState.value.filteredOfficialPlugins.any { it.slug == "paperless" })

        controller.selectCategory(PluginStoreCategoryFilter.VIRTUAL_APPS)
        assertTrue(controller.uiState.value.filteredOfficialPlugins.any { it.slug == "app-store" })

        controller.selectCategory(PluginStoreCategoryFilter.SYSTEM)
        assertTrue(controller.uiState.value.filteredOfficialPlugins.any { it.slug == "pwa-apps" })

        controller.selectCategory(PluginStoreCategoryFilter.MEDIA_AUDIO)
        assertTrue(controller.uiState.value.filteredOfficialPlugins.any { it.slug == "jellyfin" })

        controller.selectCategory(PluginStoreCategoryFilter.COMMUNITY_AI)
        assertTrue(controller.uiState.value.filteredOfficialPlugins.any { it.slug == "hermes-ai" })
    }

    @Test
    fun declarativeOptInAndPlatformModesPropagateToCards() {
        val tv = createBootstrappedController(PluginPlatform.ANDROID_TV)
        val manifest = PluginManifest(
            slug = "relay-demo",
            name = "Relay Demo",
            version = "1.0.0",
            schemaVersion = "2.0",
            builtin = true,
            defaultEnabled = false,
            availability = PluginAvailability.OPT_IN,
            kind = PluginKind.VIRTUAL_APP,
            platforms = listOf(PluginPlatform.WINDOWS, PluginPlatform.ANDROID_TV),
            platformCapabilities = mapOf(
                PluginPlatform.WINDOWS to PluginPlatformMode.NATIVE,
                PluginPlatform.ANDROID_TV to PluginPlatformMode.REMOTE_RELAY,
                PluginPlatform.ANDROID_PHONE to PluginPlatformMode.UNSUPPORTED,
            ),
            companionRequirements = listOf("windows_desktop"),
        )
        tv.registry.register(object : LauncherPlugin {
            override val manifest: PluginManifest = manifest
            override suspend fun checkHealth(): PluginHealthReport =
                PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY, "test")
        })
        tv.refreshPluginCards()

        val tvCard = tv.uiState.value.officialPlugins.first { it.slug == "relay-demo" }
        assertTrue(tvCard.isOptIn)
        assertEquals(PluginAvailability.OPT_IN, tvCard.availability)
        assertEquals(PluginPlatformMode.REMOTE_RELAY, tvCard.platformMode)
        assertTrue(tvCard.isRemoteRelay)
        assertTrue(tvCard.isSupportedOnCurrentPlatform)
        assertEquals(listOf("windows_desktop"), tvCard.companionRequirements)

        val phone = createBootstrappedController(PluginPlatform.ANDROID_PHONE)
        phone.registry.register(object : LauncherPlugin {
            override val manifest: PluginManifest = manifest
            override suspend fun checkHealth(): PluginHealthReport =
                PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY, "test")
        })
        phone.refreshPluginCards()

        val phoneCard = phone.uiState.value.officialPlugins.first { it.slug == "relay-demo" }
        assertEquals(PluginPlatformMode.UNSUPPORTED, phoneCard.platformMode)
        assertFalse(phoneCard.isSupportedOnCurrentPlatform)
        assertEquals("Available on: TV, Win", phoneCard.unsupportedPlatformHint())
    }
}
