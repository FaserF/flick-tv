// SPDX-License-Identifier: MIT
package de.faserf.appstore

import de.faserf.common.minios.MiniOsProviderBridge
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MorpheAppStoreTabTest {
    @After
    fun tearDown() {
        MiniOsProviderBridge.resetForTests()
    }

    @Test
    fun pluginGateReflectsMiniOsProviderBridge() {
        MiniOsProviderBridge.bind(
            isPluginActive = { slug -> slug == "morphe" },
            mediaCatalogs = { emptyList() },
            audioSources = { emptyList() },
            smartHomeInterfaces = { emptyList() },
            connectorInterfaces = { emptyList() },
            automationProviders = { emptyList() },
        )
        assertTrue(MorpheAppStoreClient.isMorphePluginActive())

        MiniOsProviderBridge.bind(
            isPluginActive = { false },
            mediaCatalogs = { emptyList() },
            audioSources = { emptyList() },
            smartHomeInterfaces = { emptyList() },
            connectorInterfaces = { emptyList() },
            automationProviders = { emptyList() },
        )
        assertFalse(MorpheAppStoreClient.isMorphePluginActive())
    }

    @Test
    fun parseHubOrPortalCatalogExtractsPatchVersionAndAbsoluteUrls() {
        val raw = """
            {
              "repo": "owner/morphe-builds",
              "release_tag": "v2.4.0",
              "updated_at": "2026-12-26T00:00:00Z",
              "apps": [
                {
                  "app_name": "DemoVideo",
                  "package_name": "org.example.video",
                  "version_name": "19.50.40",
                  "patch_version": "5.12.0",
                  "arch": "arm64-v8a",
                  "download_url": "/downloads/demovideo.apk",
                  "size": 123456
                }
              ],
              "latest_runs": [
                { "id": 10, "run_number": 42, "status": "completed", "conclusion": "success" }
              ]
            }
        """.trimIndent()

        val snap = MorpheAppStoreClient.parseHubOrPortalCatalog(raw, "https://hub.example.org")
        assertEquals("v2.4.0", snap.releaseTag)
        assertEquals(1, snap.apps.size)
        val app = snap.apps.first()
        assertEquals("DemoVideo", app.appName)
        assertEquals("org.example.video", app.packageName)
        assertEquals("19.50.40", app.versionName)
        assertEquals("5.12.0", app.patchVersion)
        assertEquals("https://hub.example.org/downloads/demovideo.apk", app.downloadUrl)
        assertEquals(42, snap.latestRuns.first().runNumber)
    }

    @Test
    fun loadCatalogFailsGracefullyWhenUnconfigured() = runTest {
        val res = MorpheAppStoreClient.loadCatalog(baseUrl = "   ")
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()?.message.orEmpty().contains("not configured"))
    }
}
