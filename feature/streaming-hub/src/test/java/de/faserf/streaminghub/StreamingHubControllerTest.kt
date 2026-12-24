// SPDX-License-Identifier: MIT
package de.faserf.streaminghub

import de.faserf.hamqtt.ActiveMediaSnapshot
import de.faserf.plugin.InMemoryPluginSecretVault
import de.faserf.plugin.PluginCapability
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginOptionSpec
import de.faserf.plugin.PluginOptionType
import de.faserf.streaming.StreamingConfig
import de.faserf.streaming.StreamingService
import de.faserf.streaming.StreamingSource
import de.faserf.streaming.TmdbWatchProviderClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class StreamingHubControllerTest {

    @Test
    fun `maps active media snapshot only for enabled streaming services`() {
        val netflix = ActiveMediaSnapshot(
            state = "playing",
            title = "Dark",
            artist = "Season 1",
            packageName = "com.netflix.ninja",
            durationMs = 3_600_000L,
            positionMs = 900_000L,
        )
        val mapped = StreamingHubController.mapMediaSnapshotToTitle(
            snapshot = netflix,
            enabledServices = setOf(StreamingService.NETFLIX),
            nowMs = 1000L,
        )
        assertNotNull(mapped)
        assertEquals(StreamingService.NETFLIX, mapped!!.service)
        assertEquals(0.25f, mapped.progressRatio!!, 0.001f)

        val disabled = StreamingHubController.mapMediaSnapshotToTitle(
            snapshot = netflix,
            enabledServices = setOf(StreamingService.DISNEY_PLUS),
            nowMs = 1000L,
        )
        assertNull(disabled)

        val otherApp = netflix.copy(packageName = "com.spotify.music")
        assertNull(
            StreamingHubController.mapMediaSnapshotToTitle(otherApp, StreamingService.entries.toSet(), 1000L),
        )
    }

    @Test
    fun `controller merges tv contract media session and tmdb then filters by service`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val movieBody = """
                {"results":[{"id":1,"mediaType":"movie","title":"Oppenheimer","watchProviderIds":[9]}]}
            """.trimIndent()
            val tvBody = """
                {"results":[{"id":2,"mediaType":"tv","name":"Andor","watchProviderIds":[337]}]}
            """.trimIndent()
            server.enqueue(MockResponse().setResponseCode(200).setBody(movieBody))
            server.enqueue(MockResponse().setResponseCode(200).setBody(tvBody))

            val baseUrl = server.url("").toString().trimEnd('/')
            val mediaFlow = MutableStateFlow(
                ActiveMediaSnapshot(
                    state = "paused",
                    title = "Stranger Things",
                    packageName = "com.netflix.mediaclient",
                    durationMs = 3000L,
                    positionMs = 1500L,
                ),
            )
            val watchNextRow = StreamingHubController.mapTvContractRow(
                rowId = 42L,
                packageName = "com.disney.disneyplus",
                title = "The Mandalorian",
                subtitle = "S3 E4",
                posterUri = "https://example.com/mando.jpg",
                backdropUri = null,
                intentUri = "https://www.disneyplus.com/video/42",
                positionMs = 1000L,
                durationMs = 2000L,
                lastEngagementMs = 5000L,
                source = StreamingSource.WATCH_NEXT,
                enabledServices = StreamingService.entries.toSet(),
                region = "DE",
            )!!
            val controller = StreamingHubController(
                context = null,
                configProvider = {
                    StreamingConfig(
                        seerrUrl = baseUrl,
                        seerrApiKey = "test-key",
                        useSeerrProxy = true,
                        enableTvContract = true,
                    )
                },
                client = TmdbWatchProviderClient(tmdbBaseUrl = "$baseUrl/tmdb"),
                mediaFlow = mediaFlow,
                tvContractReader = { listOf(watchNextRow) to emptyList() },
                clockMs = { 10_000L },
            )

            val refreshed = controller.refresh()
            assertEquals(2, refreshed.continueWatching.size)
            assertEquals(2, refreshed.trending.size)
            assertTrue(refreshed.shelves.any { it.id == "continue_watching" })

            controller.selectService(StreamingService.DISNEY_PLUS)
            val filtered = controller.state.value
            assertEquals(1, filtered.continueWatching.size)
            assertEquals("The Mandalorian", filtered.continueWatching[0].title)
            assertEquals(1, filtered.trending.size)
            assertEquals("Andor", filtered.trending[0].title)

            // Verify plugin SPI integration.
            val manifest = PluginManifest(
                slug = StreamingHubPlugin.SLUG,
                name = "Streaming Hub",
                version = "1.0.0",
                builtin = true,
                removable = false,
                capabilities = listOf(PluginCapability.HOME_SHELVES, PluginCapability.SEARCH_PROVIDER),
                options = mapOf("enabled" to true),
                schema = mapOf("enabled" to PluginOptionSpec("enabled", PluginOptionType.BOOL)),
            )
            val tempDir = Files.createTempDirectory("streaming-hub-test").toFile()
            val store = PluginConfigStore(tempDir, InMemoryPluginSecretVault())
            try {
                val plugin = StreamingHubPlugin(
                    manifest = manifest,
                    configStore = store,
                    controllerProvider = { controller },
                )
                assertEquals(PluginHealthStatus.HEALTHY, plugin.checkHealth().status)
                assertTrue(plugin.homeShelves().isNotEmpty())
                val action = plugin.executeAction(StreamingHubPlugin.ACTION_OPEN_SERVICE, mapOf("service" to "netflix"))
                assertTrue(action.success)
                assertEquals("https://www.netflix.com/browse", action.deepLink)
            } finally {
                controller.stopObserving()
                tempDir.deleteRecursively()
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `persists sessionHistory to disk across restarts`() = runTest {
        val tempDir = Files.createTempDirectory("streaming-hist-test").toFile()
        try {
            val histFile = java.io.File(tempDir, StreamingHubController.HISTORY_FILE_NAME)
            val mediaFlow = MutableStateFlow(
                ActiveMediaSnapshot(
                    state = "playing",
                    title = "Severance",
                    artist = "S2 E1",
                    packageName = "com.disney.disneyplus",
                    durationMs = 3_000L,
                    positionMs = 1_500L,
                ),
            )
            val first = StreamingHubController(
                context = null,
                configProvider = { StreamingConfig(enableTvContract = false, useSeerrProxy = false) },
                mediaFlow = mediaFlow,
                historyFile = histFile,
                observeMediaFlow = false,
                clockMs = { 5_000L },
            )
            first.refresh()
            assertTrue(histFile.isFile)
            assertEquals(1, first.persistedHistorySnapshot().size)

            val second = StreamingHubController(
                context = null,
                configProvider = { StreamingConfig(enableTvContract = false, useSeerrProxy = false) },
                mediaFlow = MutableStateFlow(ActiveMediaSnapshot()),
                historyFile = histFile,
                observeMediaFlow = false,
            )
            val reloaded = second.persistedHistorySnapshot()
            assertEquals(1, reloaded.size)
            assertEquals("Severance", reloaded.first().title)
            assertEquals(StreamingService.DISNEY_PLUS, reloaded.first().service)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
