// SPDX-License-Identifier: MIT
package de.faserf.appstore

import de.faserf.hamqtt.PluginRelayRouter
import de.faserf.plugin.PluginHealthStatus
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppStoreTest {
    @After
    fun tearDown() {
        PluginRelayRouter.clearForTest()
    }

    @Test
    fun gplayDriverStrictlyBlocksWithoutBothEnableAndTosFlags() = runTest {
        val bridge = FakeGPlayBridge()
        val onlyEnable = GPlayApiPowerUserDriver(
            configProvider = { AppStoreConfig(enableGplayApi = true, gplayApiTosAccepted = false) },
            bridge = bridge,
        )
        assertTrue(onlyEnable.isTosBlocked())
        assertTrue(onlyEnable.search("netflix").isEmpty())
        val res1 = onlyEnable.requestInstall(InstallRequest("com.netflix.ninja", StoreBackend.GPLAY_API))
        assertEquals(InstallState.BLOCKED_TOS, res1.state)
        assertFalse(bridge.authCalled)

        val onlyTos = GPlayApiPowerUserDriver(
            configProvider = { AppStoreConfig(enableGplayApi = false, gplayApiTosAccepted = true) },
            bridge = bridge,
        )
        assertTrue(onlyTos.isTosBlocked())
        assertEquals(InstallState.BLOCKED_TOS, onlyTos.requestInstall(InstallRequest("com.netflix.ninja", StoreBackend.GPLAY_API)).state)
        assertFalse(bridge.authCalled)
    }

    @Test
    fun gplayDriverAuthenticatesWhenBothFlagsEnabled() = runTest {
        val bridge = FakeGPlayBridge()
        val driver = GPlayApiPowerUserDriver(
            configProvider = { AppStoreConfig(enableGplayApi = true, gplayApiTosAccepted = true) },
            bridge = bridge,
        )
        assertFalse(driver.isTosBlocked())
        val results = driver.search("vlc")
        assertTrue(bridge.authCalled)
        assertEquals(1, results.size)
        assertEquals("org.videolan.vlc", results.first().id)
    }

    @Test
    fun pluginReportsHealthShelvesAndSearchHits() = runTest {
        val plugin = AppStorePlugin(
            configOverride = { AppStoreConfig(enablePlayIntents = true, enableFdroid = false, enableGithubReleases = false) },
        )
        val health = plugin.checkHealth()
        assertEquals(PluginHealthStatus.HEALTHY, health.status)
        assertTrue(health.message.contains("play_intents"))

        val shelves = plugin.homeShelves()
        assertTrue(shelves.isNotEmpty())
        assertTrue(shelves.first().items.isNotEmpty())
        assertTrue(shelves.first().items.all { it.deepLink?.startsWith("faserf-app://store/app?id=") == true })

        val hits = plugin.search("jellyfin")
        assertTrue(hits.any { it.id == "org.jellyfin.androidtv" })
        assertTrue(hits.all { it.deepLink?.startsWith("faserf-app://store/app?id=") == true })
    }

    @Test
    fun safeExtractBundleBlocksZipSlipAndExtractsSplits() {
        val dir = java.nio.file.Files.createTempDirectory("appstore-zip-test").toFile()
        try {
            val badZip = java.io.File(dir, "evil.apks")
            java.util.zip.ZipOutputStream(badZip.outputStream()).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("../evil.apk"))
                zos.write("x".toByteArray())
                zos.closeEntry()
            }
            val failed = runCatching {
                StorePackageInstallerBridge.safeExtractBundle(badZip, java.io.File(dir, "out_bad"))
            }
            assertTrue(failed.exceptionOrNull() is SecurityException)

            val goodZip = java.io.File(dir, "ok.apks")
            java.util.zip.ZipOutputStream(goodZip.outputStream()).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("base.apk"))
                zos.write("base".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(java.util.zip.ZipEntry("split_config.arm64_v8a.apk"))
                zos.write("arm64".toByteArray())
                zos.closeEntry()
            }
            val extracted = StorePackageInstallerBridge.safeExtractBundle(goodZip, java.io.File(dir, "out_ok"))
            assertEquals(listOf("base.apk", "split_config.arm64_v8a.apk"), extracted.map { it.name })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun pluginHandlesRemoteRelayMessageAndFiltersTargetDevice() = runTest {
        val plugin = AppStorePlugin(
            deviceIdProvider = { "tv-living" },
            configOverride = { AppStoreConfig(enablePlayIntents = true, enableFdroid = false, enableGithubReleases = false) },
        )
        val ignored = plugin.handleRelayMessage(
            topic = "homeassistant/synergy/appstore/install",
            payload = RemoteInstallProtocol.encodeCommand(
                RemoteInstallProtocol.RemoteInstallCommand(
                    commandId = "cmd-1",
                    action = RemoteInstallProtocol.ACTION_INSTALL,
                    appId = "com.netflix.ninja",
                    backend = StoreBackend.GPLAY_API,
                    targetDeviceId = "other-tv",
                ),
            ),
        )
        assertEquals(null, ignored)

        val ack = plugin.handleRelayMessage(
            topic = "homeassistant/synergy/appstore/install",
            payload = RemoteInstallProtocol.encodeCommand(
                RemoteInstallProtocol.RemoteInstallCommand(
                    commandId = "cmd-2",
                    action = RemoteInstallProtocol.ACTION_INSTALL,
                    appId = "com.netflix.ninja",
                    backend = StoreBackend.GPLAY_API,
                    targetDeviceId = "tv-living",
                ),
            ),
        )
        assertEquals("cmd-2", ack?.commandId)
        assertEquals(InstallState.BLOCKED_TOS, ack?.state)
    }

    @Test
    fun installerEscalationRespectsSilentPreference() {
        assertEquals(
            listOf("shizuku", "root", "loopback_adb", "session_installer"),
            StorePackageInstallerBridge.installEscalationOrder(preferSilent = true),
        )
        assertEquals(
            listOf("session_installer"),
            StorePackageInstallerBridge.installEscalationOrder(preferSilent = false),
        )
    }

    private class FakeGPlayBridge : GPlayApiBridge {
        override val compiledIn: Boolean = true
        var authCalled: Boolean = false

        override suspend fun authenticateAnonymous(dispenserUrl: String): Result<GPlayApiSession> {
            authCalled = true
            return Result.success(GPlayApiSession("anon@example.invalid", StoreAuthMode.ANONYMOUS_DISPENSER, Any()))
        }

        override suspend fun authenticateAccount(email: String, aasToken: String): Result<GPlayApiSession> {
            authCalled = true
            return Result.success(GPlayApiSession(email, StoreAuthMode.GOOGLE_ACCOUNT, Any()))
        }

        override suspend fun search(session: GPlayApiSession, query: String, limit: Int): Result<List<StoreAppListing>> =
            Result.success(
                listOf(
                    StoreAppListing(
                        id = "org.videolan.vlc",
                        title = "VLC",
                        backend = StoreBackend.GPLAY_API,
                        versionCode = 100L,
                    ),
                ),
            )

        override suspend fun details(session: GPlayApiSession, packageName: String): Result<StoreAppListing?> =
            Result.success(null)

        override suspend fun resolveDownloadUrls(
            session: GPlayApiSession,
            packageName: String,
            versionCode: Long,
            offerType: Int,
        ): Result<List<String>> = Result.success(emptyList())
    }
}
