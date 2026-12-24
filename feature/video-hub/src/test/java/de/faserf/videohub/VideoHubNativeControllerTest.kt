// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub

import de.faserf.videobridge.InstalledVideoBackend
import de.faserf.videobridge.VideoFeedKind
import de.faserf.videobridge.VideoFeedShelf
import de.faserf.videobridge.VideoSearchResult
import de.faserf.videobridge.VideoSessionSnapshot
import de.faserf.videoengine.DeviceCodeChallenge
import de.faserf.videoengine.VideoAuthSession
import de.faserf.videoengine.VideoBookmark
import de.faserf.videoengine.VideoComment
import de.faserf.videoengine.VideoFeedCard
import de.faserf.videoengine.VideoLibrarySnapshot
import de.faserf.videoengine.VideoPlaybackBundle
import de.faserf.videoengine.VideoPlayerEngineMode
import de.faserf.videoengine.VideoSettingsConfig
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoHubNativeControllerTest {
    private class NativeFakeGateway : VideoHubBridgeGateway {
        var settings: VideoSettingsConfig = VideoSettingsConfig.DEFAULT
        var recCards: List<VideoFeedCard> = emptyList()
        var subsCards: List<VideoFeedCard> = emptyList()
        var liveCards: List<VideoFeedCard> = emptyList()
        var searchCards: List<VideoFeedCard> = emptyList()
        var playbackBundle: VideoPlaybackBundle? = null
        var commentList: List<VideoComment> = emptyList()
        var challenge: DeviceCodeChallenge? = DeviceCodeChallenge("dev-1", "ABCD-EFGH", "https://www.google.com/device", 1800, 5)
        var session: VideoAuthSession? = null
        var downloadsList = mutableListOf<VideoDownloadItem>()
        var library = VideoLibrarySnapshot()
        var feedCallCount = 0
        var signOutCount = 0
        var lastSyncedFlag: Boolean? = null

        override fun discoverBackends(): List<InstalledVideoBackend> = emptyList()
        override fun resolveBackend(preferredTierOrPkg: String): InstalledVideoBackend? = null
        override suspend fun loadShelves(backend: InstalledVideoBackend): List<VideoFeedShelf> = emptyList()
        override fun triggerSilentRefresh(backend: InstalledVideoBackend): Boolean = false
        override suspend fun searchProvider(backend: InstalledVideoBackend, query: String): List<VideoSearchResult> = emptyList()
        override fun launchPlayVideo(backend: InstalledVideoBackend, urlOrId: String, startSeconds: Long, finishOnEnded: Boolean, incognito: Boolean, addToQueue: Boolean): Boolean = false
        override fun launchSearch(backend: InstalledVideoBackend, query: String): Boolean = false
        override fun launchSection(backend: InstalledVideoBackend, kind: VideoFeedKind): Boolean = false
        override fun launchSetup(backend: InstalledVideoBackend): Boolean = false
        override fun readSessionSnapshot(): VideoSessionSnapshot? = null
        override fun transportPlay(): Boolean = true
        override fun transportPause(): Boolean = true
        override fun transportNext(): Boolean = true
        override fun transportPrevious(): Boolean = true

        override fun loadSettings(): VideoSettingsConfig = settings
        override fun saveSettings(settings: VideoSettingsConfig) { this.settings = settings }
        override fun getRuntimeConfigVersion(): String = "v2"
        override suspend fun refreshRuntimeConfig(settings: VideoSettingsConfig): String = "v3"
        override suspend fun checkHealthStatus(): String = "innertube: 42ms"

        override suspend fun loadNativeFeed(browseId: String, settings: VideoSettingsConfig): List<VideoFeedCard> {
            feedCallCount += 1
            return when (browseId) {
                "FEwhat_to_watch" -> recCards
                "FEsubscriptions" -> subsCards
                "FEtrending" -> liveCards
                else -> emptyList()
            }
        }

        override suspend fun searchNative(query: String, settings: VideoSettingsConfig): List<VideoFeedCard> = searchCards
        override suspend fun resolvePlayback(videoId: String, settings: VideoSettingsConfig): VideoPlaybackBundle? = playbackBundle
        override suspend fun fetchComments(videoId: String, continuation: String, settings: VideoSettingsConfig): Pair<List<VideoComment>, String> = commentList to ""
        override fun currentAuthSession(): VideoAuthSession? = session
        override suspend fun startDeviceCodeSignIn(): DeviceCodeChallenge? = challenge
        override suspend fun pollDeviceCodeSignIn(challenge: DeviceCodeChallenge, syncAcrossDevices: Boolean): VideoAuthSession? {
            lastSyncedFlag = syncAcrossDevices
            return VideoAuthSession("tok", "ref", System.currentTimeMillis() / 1000L + 3600L, accountEmail = "u@example.com").also { session = it }
        }
        override suspend fun signOutEverywhere(syncAcrossDevices: Boolean): Boolean {
            signOutCount += 1
            lastSyncedFlag = syncAcrossDevices
            session = null
            return true
        }
        override suspend fun syncYouTubeAuthFromHub(syncAcrossDevices: Boolean): VideoAuthSession? {
            lastSyncedFlag = syncAcrossDevices
            return session
        }

        override fun readLibrarySnapshot(): VideoLibrarySnapshot = library
        override fun recordHistory(card: VideoFeedCard) {
            library = library.copy(watchHistory = listOf(card) + library.watchHistory.filterNot { it.id == card.id })
        }
        override fun toggleWatchLater(card: VideoFeedCard): Boolean {
            val exists = library.watchLater.any { it.id == card.id }
            library = library.copy(watchLater = if (exists) library.watchLater.filterNot { it.id == card.id } else listOf(card) + library.watchLater)
            return !exists
        }
        override fun toggleSubscription(channelId: String, channelName: String): Boolean {
            val exists = library.subscribedChannels.any { it.id == channelId }
            val card = VideoFeedCard(id = channelId, title = channelName, channelName = channelName, channelId = channelId)
            library = library.copy(subscribedChannels = if (exists) library.subscribedChannels.filterNot { it.id == channelId } else listOf(card) + library.subscribedChannels)
            return !exists
        }
        override fun upsertBookmark(bookmark: VideoBookmark) {
            library = library.copy(bookmarks = listOf(bookmark) + library.bookmarks.filterNot { it.videoId == bookmark.videoId && it.positionMs == bookmark.positionMs })
        }
        override fun deleteBookmark(videoId: String, positionMs: Long) {
            library = library.copy(bookmarks = library.bookmarks.filterNot { it.videoId == videoId && it.positionMs == positionMs })
        }
        override fun listDownloads(): List<VideoDownloadItem> = downloadsList.toList()
        override fun requestDownload(item: VideoHubItem, audioOnly: Boolean, settings: VideoSettingsConfig): VideoDownloadItem {
            return VideoDownloadItem(item.videoId.ifBlank { item.id }, item.title, audioOnly = audioOnly, status = VideoDownloadStatus.QUEUED).also {
                downloadsList.add(it)
            }
        }
        override fun deleteDownload(videoId: String) {
            downloadsList.removeAll { it.videoId == videoId }
        }
    }

    @Test
    fun contentFilterAndDisableAutoRefreshAreHonored() = runTest {
        val gw = NativeFakeGateway()
        gw.settings = VideoSettingsConfig(hideShorts = true, keywordFilters = listOf("spoiler"), disableAutoFeedRefresh = true)
        gw.recCards = listOf(
            VideoFeedCard(id = "v1", title = "Keep Me", channelName = "Tech"),
            VideoFeedCard(id = "v2", title = "Short Clip", channelName = "Tech", isShort = true),
            VideoFeedCard(id = "v3", title = "Big Spoiler Inside", channelName = "Movies"),
        )
        val controller = VideoHubController(gw)
        controller.loadFeeds(isAutoLoad = true)

        assertEquals(listOf("v1"), controller.uiState.value.recommendedItems.map { it.videoId })
        val callsAfterFirst = gw.feedCallCount

        controller.loadFeeds(isAutoLoad = true)
        assertEquals(callsAfterFirst, gw.feedCallCount)
    }

    @Test
    fun settingsAndRuntimeConfigUpdateState() = runTest {
        val gw = NativeFakeGateway()
        val controller = VideoHubController(gw)

        controller.updateSettings { it.copy(playerEngine = VideoPlayerEngineMode.LIBMPV, statsForNerds = true) }
        assertEquals(VideoPlayerEngineMode.LIBMPV, controller.uiState.value.videoSettings.playerEngine)
        assertTrue(controller.uiState.value.videoSettings.statsForNerds)

        val version = controller.refreshRuntimeConfig()
        assertEquals("v3", version)
        assertEquals("innertube: 42ms", controller.uiState.value.healthStatus)
    }

    @Test
    fun deviceCodeAuthAndSignOutEverywhereRespectSyncSetting() = runTest {
        val gw = NativeFakeGateway()
        val controller = VideoHubController(gw)
        controller.loadSettings()

        controller.startDeviceCodeSignIn()
        assertNotNull(controller.uiState.value.deviceCodeChallenge)
        assertTrue(controller.uiState.value.isAuthModalVisible)

        assertTrue(controller.pollDeviceCodeSignIn())
        assertTrue(controller.uiState.value.isSignedIn)
        assertEquals(true, gw.lastSyncedFlag)

        assertTrue(controller.signOutEverywhere())
        assertFalse(controller.uiState.value.isSignedIn)
        assertEquals(1, gw.signOutCount)
        assertEquals(true, gw.lastSyncedFlag)
    }

    @Test
    fun playbackQueueBookmarksCommentsAndDownloadsFlowCleanly() = runTest {
        val gw = NativeFakeGateway()
        gw.playbackBundle = VideoPlaybackBundle(videoId = "vid1", title = "Demo", channelName = "Creator", durationSec = 120L, commentsContinuation = "c1")
        gw.commentList = listOf(VideoComment(id = "cm1", author = "Alice", text = "Great video!"))
        val controller = VideoHubController(gw)

        val res = controller.playVideoById("vid1", startSeconds = 15L, finishOnEnded = true)
        assertTrue(res.launched)
        assertEquals("vid1", controller.uiState.value.activePlayback?.videoId)
        assertEquals(15L, controller.uiState.value.activeStartSeconds)
        assertTrue(controller.uiState.value.activeFinishOnEnded)
        assertEquals(1, controller.uiState.value.historyItems.size)

        controller.loadComments("vid1")
        assertEquals(1, controller.uiState.value.comments.size)

        val itemA = VideoHubItem(id = "a", videoId = "a", title = "A")
        val itemB = VideoHubItem(id = "b", videoId = "b", title = "B")
        controller.enqueueVideo(itemA)
        controller.enqueueVideo(itemB, playNext = true)
        assertEquals(listOf("b", "a"), controller.uiState.value.queue.map { it.videoId })
        controller.removeFromQueue(0)
        assertEquals(listOf("a"), controller.uiState.value.queue.map { it.videoId })

        assertTrue(controller.toggleWatchLater(itemA))
        assertEquals(1, controller.uiState.value.watchLaterItems.size)
        assertTrue(controller.toggleSubscription("ch1", "Channel One"))
        assertTrue("ch1" in controller.uiState.value.subscribedChannelIds)

        controller.addBookmark("vid1", "Demo", 42_000L, "Key moment")
        assertEquals(1, controller.uiState.value.bookmarks.size)
        controller.deleteBookmark("vid1@42000")
        assertTrue(controller.uiState.value.bookmarks.isEmpty())

        assertNotNull(controller.requestDownload(itemA, audioOnly = true))
        assertEquals(1, controller.uiState.value.downloads.size)
        assertTrue(controller.uiState.value.downloads.first().audioOnly)

        controller.dismissPlayer()
        assertNull(controller.uiState.value.activePlayback)
    }
}
