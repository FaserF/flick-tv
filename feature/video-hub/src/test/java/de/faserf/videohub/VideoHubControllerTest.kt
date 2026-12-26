package de.faserf.videohub

import de.faserf.videobridge.InstalledVideoBackend
import de.faserf.videobridge.VideoBackendTier
import de.faserf.videobridge.VideoFeedItem
import de.faserf.videobridge.VideoFeedKind
import de.faserf.videobridge.VideoFeedShelf
import de.faserf.videobridge.VideoSearchResult
import de.faserf.videobridge.VideoSessionSnapshot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoHubControllerTest {
    private class FakeGateway(
        var installed: List<InstalledVideoBackend> = emptyList(),
        var shelves: List<VideoFeedShelf> = emptyList(),
        var searchHits: List<VideoSearchResult> = emptyList(),
        var session: VideoSessionSnapshot? = null,
    ) : VideoHubBridgeGateway {
        var refreshBroadcastCount = 0
        var lastPlayCall: PlayCall? = null
        var lastSearchLaunched: String? = null
        var lastSectionLaunched: VideoFeedKind? = null
        var setupLaunchCount = 0
        var pauseCount = 0
        var playCount = 0
        var nextCount = 0
        var prevCount = 0

        data class PlayCall(
            val packageName: String,
            val urlOrId: String,
            val startSeconds: Long,
            val finishOnEnded: Boolean,
            val incognito: Boolean,
            val addToQueue: Boolean,
        )

        override fun discoverBackends(): List<InstalledVideoBackend> = installed

        override fun resolveBackend(preferredTierOrPkg: String): InstalledVideoBackend? {
            if (installed.isEmpty()) return null
            if (preferredTierOrPkg == "auto") return installed.minByOrNull { it.tier.priority }
            return installed.firstOrNull {
                it.packageName == preferredTierOrPkg || it.tier.name.equals(preferredTierOrPkg, ignoreCase = true)
            } ?: installed.minByOrNull { it.tier.priority }
        }

        override suspend fun loadShelves(backend: InstalledVideoBackend): List<VideoFeedShelf> = shelves

        override fun triggerSilentRefresh(backend: InstalledVideoBackend): Boolean {
            if (!backend.supportsChannelsRefresh) return false
            refreshBroadcastCount += 1
            return true
        }

        override suspend fun searchProvider(
            backend: InstalledVideoBackend,
            query: String,
        ): List<VideoSearchResult> = searchHits

        override fun launchPlayVideo(
            backend: InstalledVideoBackend,
            urlOrId: String,
            startSeconds: Long,
            finishOnEnded: Boolean,
            incognito: Boolean,
            addToQueue: Boolean,
        ): Boolean {
            lastPlayCall = PlayCall(backend.packageName, urlOrId, startSeconds, finishOnEnded, incognito, addToQueue)
            return true
        }

        override fun launchSearch(backend: InstalledVideoBackend, query: String): Boolean {
            lastSearchLaunched = query
            return true
        }

        override fun launchSection(backend: InstalledVideoBackend, kind: VideoFeedKind): Boolean {
            lastSectionLaunched = kind
            return true
        }

        override fun launchSetup(backend: InstalledVideoBackend): Boolean {
            setupLaunchCount += 1
            return true
        }

        override fun readSessionSnapshot(): VideoSessionSnapshot? = session
        override fun transportPlay(): Boolean {
            playCount += 1
            return true
        }

        override fun transportPause(): Boolean {
            pauseCount += 1
            return true
        }

        override fun transportNext(): Boolean {
            nextCount += 1
            return true
        }

        override fun transportPrevious(): Boolean {
            prevCount += 1
            return true
        }
    }

    private val tier1 = InstalledVideoBackend(
        tier = VideoBackendTier.SMARTTUBE,
        packageName = "org.smarttube.stable",
        displayLabel = "Tier 1",
        searchAuthority = "org.smarttube.stable.search",
        supportsFinishOnEnded = true,
        supportsChannelsRefresh = true,
        isTvVariant = true,
    )

    private val tier2 = InstalledVideoBackend(
        tier = VideoBackendTier.MORPHE_YOUTUBE,
        packageName = "app.morphe.android.youtube",
        displayLabel = "Tier 2",
        searchAuthority = null,
        supportsFinishOnEnded = false,
        supportsChannelsRefresh = false,
        isTvVariant = false,
    )

    @Test
    fun loadFeedsMapsShelvesAndSessionSnapshot() = runTest {
        val gateway = FakeGateway(
            installed = listOf(tier2, tier1),
            shelves = listOf(
                VideoFeedShelf(
                    id = "s1",
                    title = "Recommended",
                    kind = VideoFeedKind.RECOMMENDED,
                    sourcePackage = tier1.packageName,
                    items = listOf(
                        VideoFeedItem("r1", "Alpha", playbackUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ", videoId = "dQw4w9WgXcQ", kind = VideoFeedKind.RECOMMENDED),
                    ),
                ),
                VideoFeedShelf(
                    id = "s2",
                    title = "Subscriptions",
                    kind = VideoFeedKind.SUBSCRIPTIONS,
                    sourcePackage = tier1.packageName,
                    items = listOf(
                        VideoFeedItem("u1", "Beta", playbackUrl = "https://www.youtube.com/watch?v=abcdefghijk", videoId = "abcdefghijk", kind = VideoFeedKind.SUBSCRIPTIONS),
                    ),
                ),
                VideoFeedShelf(
                    id = "s3",
                    title = "History",
                    kind = VideoFeedKind.HISTORY,
                    sourcePackage = tier1.packageName,
                    items = listOf(
                        VideoFeedItem("h1", "Gamma", playbackUrl = "https://www.youtube.com/watch?v=12345678901", videoId = "12345678901", kind = VideoFeedKind.HISTORY),
                    ),
                ),
            ),
            session = VideoSessionSnapshot(
                packageName = tier1.packageName,
                title = "Playing Now",
                artistOrChannel = "Creator",
                positionMs = 10_000L,
                durationMs = 100_000L,
                isPlaying = true,
            ),
        )
        val controller = VideoHubController(gateway)
        controller.loadFeeds()

        val state = controller.uiState.value
        assertEquals(tier1.packageName, state.activeBackend?.packageName)
        assertEquals(2, state.installedBackends.size)
        assertEquals(1, state.recommendedItems.size)
        assertEquals(1, state.subscriptionItems.size)
        assertEquals(1, state.historyItems.size)
        assertEquals("Playing Now", state.nowPlayingSnapshot?.title)
        assertTrue(state.nowPlayingSnapshot?.isPlaying == true)
        assertFalse(state.isLoading)
    }

    @Test
    fun refreshFeedsSilentlyTriggersBroadcastAndReloads() = runTest {
        val gateway = FakeGateway(installed = listOf(tier1))
        val controller = VideoHubController(gateway)

        val broadcastSent = controller.refreshFeedsSilently()
        assertTrue(broadcastSent)
        assertEquals(1, gateway.refreshBroadcastCount)
        assertFalse(controller.uiState.value.isRefreshing)
    }

    @Test
    fun searchUsesProviderWhenAvailableAndFallsBackToIntentOtherwise() = runTest {
        val tier1Gateway = FakeGateway(
            installed = listOf(tier1),
            searchHits = listOf(
                VideoSearchResult(
                    id = "q1",
                    videoId = "dQw4w9WgXcQ",
                    title = "Demo Hit",
                    description = "Demo Channel",
                    playbackUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                ),
            ),
        )
        val c1 = VideoHubController(tier1Gateway)
        val results = c1.search("demo")
        assertEquals(1, results.size)
        assertEquals("Demo Hit", c1.uiState.value.searchResults.first().title)
        assertEquals(VideoHubSection.SEARCH, c1.uiState.value.activeFilter)
        assertNull(tier1Gateway.lastSearchLaunched)

        val tier2Gateway = FakeGateway(installed = listOf(tier2))
        val c2 = VideoHubController(tier2Gateway)
        val fallbackResults = c2.search("kotlin tv")
        assertTrue(fallbackResults.isEmpty())
        assertEquals("kotlin tv", tier2Gateway.lastSearchLaunched)
    }

    @Test
    fun searchQuietlyNeverLaunchesExternalIntentOrMutatesUiState() = runTest {
        val tier2Gateway = FakeGateway(installed = listOf(tier2))
        val controller = VideoHubController(tier2Gateway)
        val before = controller.uiState.value

        val results = controller.searchQuietly("github")

        assertTrue(results.isEmpty())
        assertNull(tier2Gateway.lastSearchLaunched)
        assertEquals(before, controller.uiState.value)
    }

    @Test
    fun playTrailerAlwaysSetsFinishOnEndedAndSupportsIncognito() = runTest {
        val gateway = FakeGateway(installed = listOf(tier1))
        val controller = VideoHubController(gateway)

        controller.toggleIncognito()
        val result = controller.playTrailer("dQw4w9WgXcQ")
        assertTrue(result.launched)
        assertEquals(true, gateway.lastPlayCall?.finishOnEnded)
        assertEquals(true, gateway.lastPlayCall?.incognito)
        assertEquals("dQw4w9WgXcQ", gateway.lastPlayCall?.urlOrId)
    }

    @Test
    fun sectionSetupAndMissingBackendHandleCleanly() {
        val gateway = FakeGateway(installed = listOf(tier1), session = VideoSessionSnapshot(tier1.packageName, "Clip", isPlaying = true))
        val controller = VideoHubController(gateway)

        assertTrue(controller.openSection(VideoHubShortcutKind.PLAYLISTS).launched)
        assertEquals(VideoFeedKind.PLAYLISTS, gateway.lastSectionLaunched)
        assertTrue(controller.openBackendSetup().launched)
        assertEquals(1, gateway.setupLaunchCount)
        assertTrue(controller.togglePlayPause())
        assertEquals(1, gateway.pauseCount)
        assertTrue(controller.skipNext())
        assertEquals(1, gateway.nextCount)
        assertTrue(controller.skipPrevious())
        assertEquals(1, gateway.prevCount)

        val emptyController = VideoHubController(FakeGateway(installed = emptyList()))
        val missing = emptyController.playTrailer("dQw4w9WgXcQ")
        assertFalse(missing.launched)
    }
}
