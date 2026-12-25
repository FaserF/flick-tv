// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub

import de.faserf.videobridge.InstalledVideoBackend
import de.faserf.videobridge.VideoFeedKind
import de.faserf.videobridge.VideoFeedShelf
import de.faserf.videobridge.VideoSearchResult
import de.faserf.videobridge.VideoSessionSnapshot
import de.faserf.videobridge.feeds.YouTubeRssAndImportParser
import de.faserf.videoengine.VideoAudioTrack
import de.faserf.videoengine.VideoAuthSession
import de.faserf.videoengine.VideoCaptionTrack
import de.faserf.videoengine.VideoComment
import de.faserf.videoengine.VideoFeedCard
import de.faserf.videoengine.VideoLibrarySnapshot
import de.faserf.videoengine.VideoLiveChatMessage
import de.faserf.videoengine.VideoPlaybackBundle
import de.faserf.videoengine.VideoPlaylistRef
import de.faserf.videoengine.VideoSettingsConfig
import de.faserf.videoengine.VideoStreamFormat
import de.faserf.videohub.offline.VideoDownloadValidator
import de.faserf.videohub.player.PlayerDragGestureAxis
import de.faserf.videohub.player.TranscriptParser
import de.faserf.videohub.player.VideoMedia3HardwareHelper
import de.faserf.videohub.player.VideoPlayerGestureZones
import de.faserf.videohub.player.VideoSourcePlan
import de.faserf.videohub.player.VideoStreamSelector
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Comprehensive Wave 4B pure-JVM unit tests covering all `:feature:video-hub` deliverables. */
class VideoHubWave4BTest {

    private class Wave4BFakeGateway : VideoHubBridgeGateway {
        var library = VideoLibrarySnapshot()
        var accounts = mutableListOf(
            VideoAuthSession("tok1", "ref1", 9999999999L, accountName = "Primary", accountEmail = "a@example.com", accountId = "acc_1"),
            VideoAuthSession("tok2", "ref2", 9999999999L, accountName = "Secondary", accountEmail = "b@example.com", accountId = "acc_2"),
        )
        var activeAccId = "acc_1"
        val feedPages = mutableMapOf<Pair<String, String>, Pair<List<VideoFeedCard>, String>>()
        val searchPages = mutableMapOf<Pair<String, String>, Pair<List<VideoFeedCard>, String>>()
        val channelMap = mutableMapOf<String, List<VideoFeedCard>>()
        val bundles = mutableMapOf<String, VideoPlaybackBundle>()
        val commentsMap = mutableMapOf<String, Pair<List<VideoComment>, String>>()
        val liveChatPages = mutableMapOf<String, Pair<List<VideoLiveChatMessage>, String>>()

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

        override suspend fun loadNativeFeedPage(browseId: String, continuation: String, settings: VideoSettingsConfig): Pair<List<VideoFeedCard>, String> =
            feedPages[browseId to continuation] ?: (emptyList<VideoFeedCard>() to "")

        override suspend fun searchNativePage(query: String, continuation: String, settings: VideoSettingsConfig): Pair<List<VideoFeedCard>, String> =
            searchPages[query to continuation] ?: (emptyList<VideoFeedCard>() to "")

        override suspend fun loadChannelVideos(channelId: String, settings: VideoSettingsConfig): List<VideoFeedCard> =
            channelMap[channelId].orEmpty()

        override suspend fun resolvePlayback(videoId: String, settings: VideoSettingsConfig): VideoPlaybackBundle? =
            bundles[videoId]

        override suspend fun fetchComments(videoId: String, continuation: String, settings: VideoSettingsConfig): Pair<List<VideoComment>, String> =
            commentsMap[continuation] ?: (emptyList<VideoComment>() to "")

        override suspend fun fetchLiveChat(continuation: String): Pair<List<VideoLiveChatMessage>, String> =
            liveChatPages[continuation] ?: (emptyList<VideoLiveChatMessage>() to "")

        override fun currentAuthSession(): VideoAuthSession? = accounts.firstOrNull { it.resolvedAccountId == activeAccId }
        override fun listAuthAccounts(): List<VideoAuthSession> = accounts.toList()
        override suspend fun switchAuthAccount(accountId: String, syncAcrossDevices: Boolean): VideoAuthSession? {
            val found = accounts.firstOrNull { it.resolvedAccountId == accountId } ?: return null
            activeAccId = found.resolvedAccountId
            return found
        }
        override suspend fun removeAuthAccount(accountId: String, syncAcrossDevices: Boolean): Boolean {
            val removed = accounts.removeAll { it.resolvedAccountId == accountId }
            if (activeAccId == accountId) activeAccId = accounts.firstOrNull()?.resolvedAccountId.orEmpty()
            return removed
        }
        override fun readLibrarySnapshot(): VideoLibrarySnapshot = library
        override fun upsertPlaylist(playlist: VideoPlaylistRef) {
            library = library.copy(playlists = library.playlists.filterNot { it.id == playlist.id } + playlist)
        }
        override fun toggleSubscription(channelId: String, channelName: String): Boolean {
            val exists = library.subscribedChannels.any { it.channelId == channelId }
            val next = if (exists) library.subscribedChannels.filterNot { it.channelId == channelId }
            else library.subscribedChannels + VideoFeedCard(id = channelId, title = channelName, channelName = channelName, channelId = channelId)
            library = library.copy(subscribedChannels = next)
            return !exists
        }
        override fun importSubscriptions(rawContent: String): Int {
            val imported = YouTubeRssAndImportParser.importSubscriptions(rawContent)
            val merged = (library.subscribedChannels + imported.map {
                VideoFeedCard(id = it.channelId, title = it.title, channelName = it.title, channelId = it.channelId)
            }).distinctBy { it.channelId }
            library = library.copy(subscribedChannels = merged)
            return imported.size
        }
    }

    @Test
    fun streamSelectorResolvesSyntheticDashMergingAdaptiveAndMpvAudioSubOptions() {
        val adaptive4k = VideoStreamFormat(313, "https://cdn.example/v2160.webm", "video/webm", 3840, 2160, 60, 18_000_000L, codecs = "vp9", isMuxed = false)
        val muxed360 = VideoStreamFormat(18, "https://cdn.example/v360.mp4", "video/mp4", 640, 360, 30, 600_000L, codecs = "avc1", isMuxed = true)
        val audioOrig = VideoAudioTrack("251", "English (Original)", "en", "https://cdn.example/a_orig.webm", 160_000L, isOriginal = true, isDrc = false)
        val audioDrc = VideoAudioTrack("251-drc", "English (DRC)", "en", "https://cdn.example/a_drc.webm", 192_000L, isOriginal = true, isDrc = true)
        val capEn = VideoCaptionTrack("en", "English", "https://www.youtube.com/api/timedtext?v=abc&lang=en")

        val bundleDash = VideoPlaybackBundle(
            videoId = "abc", title = "4K Demo", channelName = "Tech",
            dashManifestXml = "<MPD><Period/></MPD>",
            videoStreams = listOf(muxed360, adaptive4k),
            audioTracks = listOf(audioDrc, audioOrig),
            captions = listOf(capEn),
        )
        val dashPlan = VideoStreamSelector.selectSourcePlan(bundleDash, VideoSettingsConfig(maxResolution = "2160p"))
        assertTrue(dashPlan is VideoSourcePlan.SyntheticDash)
        assertEquals(audioOrig.url, (dashPlan as VideoSourcePlan.SyntheticDash).fallbackAudioUrl)
        // Live track switching on identical DASH MPD does NOT reload source (zero 0ms reset!)
        assertFalse(VideoStreamSelector.requiresSourceReload(dashPlan, dashPlan))

        val bundleAdaptive = bundleDash.copy(dashManifestXml = "")
        val mergePlan = VideoStreamSelector.selectSourcePlan(bundleAdaptive, VideoSettingsConfig(maxResolution = "2160p"))
        assertTrue(mergePlan is VideoSourcePlan.MergingAdaptive)
        assertEquals(2160, (mergePlan as VideoSourcePlan.MergingAdaptive).video.height)
        assertEquals(audioOrig.id, mergePlan.audio.id)

        val mpvOpts = VideoStreamSelector.buildMpvLoadOptions(
            sourcePlan = mergePlan,
            selectedAudioTrack = audioOrig,
            selectedCaption = capEn,
            allCaptions = listOf(capEn),
            translateToLang = "de",
            drcNormalization = true,
            volumeBoostDb = 6,
        )
        assertEquals(audioOrig.url, mpvOpts["audio-files"])
        assertTrue(mpvOpts["sub-files"].orEmpty().contains("fmt=vtt"))
        assertTrue(mpvOpts["sub-files"].orEmpty().contains("tlang=de"))
        assertTrue(mpvOpts["af"].orEmpty().contains("dynaudnorm"))
        assertTrue(mpvOpts["af"].orEmpty().contains("volume=6dB"))
    }

    @Test
    fun musicHandoffUriCarriesExactTimestampAndQueue() {
        val uri = VideoStreamSelector.buildMusicHandoffUri(
            videoId = "dQw4w9WgXcQ",
            positionMs = 74_250L,
            title = "Test Song",
            queueVideoIds = listOf("vid2", "vid3"),
            queueIndex = 1,
        )
        assertTrue(uri.startsWith("faserf-app://music?tab=player"))
        assertTrue(uri.contains("video_id=dQw4w9WgXcQ"))
        assertTrue(uri.contains("position_ms=74250"))
        assertTrue(uri.contains("queue=vid2%2Cvid3"))
        assertTrue(uri.contains("queue_index=1"))
    }

    @Test
    fun downloadValidatorRejectsM3u8AndHtmlAcceptsRealMp4Container() {
        assertTrue(VideoDownloadValidator.isManifestPlaylistUrl("https://cdn.example/master.m3u8?sig=1"))
        assertTrue(VideoDownloadValidator.isManifestPlaylistUrl("https://cdn.example/manifest/dash.mpd"))
        assertFalse(VideoDownloadValidator.isManifestPlaylistUrl("https://cdn.example/video_720p.mp4?expire=123"))

        assertTrue(VideoDownloadValidator.isPlaylistContentType("application/vnd.apple.mpegurl"))
        assertFalse(VideoDownloadValidator.isPlaylistContentType("video/mp4"))

        assertFalse(VideoDownloadValidator.isValidMediaHeader("#EXTM3U\n#EXT-X-VERSION:3".toByteArray()))
        assertFalse(VideoDownloadValidator.isValidMediaHeader("<?xml version=\"1.0\"?><MPD/>".toByteArray()))
        val mp4Header = byteArrayOf(0x00, 0x00, 0x00, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'm'.code.toByte(), 'p'.code.toByte(), '4'.code.toByte(), '2'.code.toByte())
        assertTrue(VideoDownloadValidator.isValidMediaHeader(mp4Header))

        val bundle = VideoPlaybackBundle(
            videoId = "dl1", title = "Downloadable", channelName = "Ch",
            hlsManifestUrl = "https://cdn.example/index.m3u8",
            videoStreams = listOf(
                VideoStreamFormat(95, "https://cdn.example/hls.m3u8", "application/x-mpegURL", 720, isHls = true, isMuxed = true),
                VideoStreamFormat(22, "https://cdn.example/video720.mp4", "video/mp4", 720, isMuxed = true),
            ),
        )
        assertEquals("https://cdn.example/video720.mp4", VideoDownloadValidator.selectDownloadUrl(bundle, audioOnly = false, maxRes = "1080p"))
    }

    @Test
    fun conflictFreeSwipeZonesAndZoomFillMathWorkReliably() {
        // Edge-to-edge system back gutter is ignored
        assertEquals(PlayerDragGestureAxis.NONE, VideoPlayerGestureZones.classifyDragAxis(10f, 400f, 30f, 0f, 1080f, 1920f))
        // Top status bar gutter is ignored
        assertEquals(PlayerDragGestureAxis.NONE, VideoPlayerGestureZones.classifyDragAxis(500f, 20f, 0f, 40f, 1080f, 1920f))
        // Safe interior drags classify cleanly
        assertEquals(PlayerDragGestureAxis.LEFT_BRIGHTNESS, VideoPlayerGestureZones.classifyDragAxis(240f, 500f, 2f, -40f, 1080f, 1920f))
        assertEquals(PlayerDragGestureAxis.RIGHT_VOLUME, VideoPlayerGestureZones.classifyDragAxis(840f, 500f, 2f, -40f, 1080f, 1920f))
        assertEquals(PlayerDragGestureAxis.HORIZONTAL_SEEK, VideoPlayerGestureZones.classifyDragAxis(540f, 500f, 60f, 8f, 1080f, 1920f))
        // Zoom-to-fill scale for 16:9 video on 21:9 ultrawide screen
        assertTrue(VideoMedia3HardwareHelper.computeZoomFillScale(1920, 1080, 2520, 1080) > 1.3f)
    }

    @Test
    fun transcriptParserParsesWebVttXmlAndFiltersByQuery() {
        val vtt = """
            WEBVTT

            00:00:01.000 --> 00:00:04.500
            Welcome to <b>SmartHome</b> Launcher

            00:00:05.000 --> 00:00:08.000
            Today we test adaptive DASH streaming
        """.trimIndent()
        val cues = TranscriptParser.parse(vtt)
        assertEquals(2, cues.size)
        assertEquals(1000L, cues[0].startMs)
        assertEquals("Welcome to SmartHome Launcher", cues[0].text)
        assertEquals(1, TranscriptParser.filterCues(cues, "dash").size)

        val xml = """<transcript><text start="2.5" dur="3.0">Hello &amp; welcome</text></transcript>"""
        val xmlCues = TranscriptParser.parse(xml)
        assertEquals(1, xmlCues.size)
        assertEquals(2500L, xmlCues[0].startMs)
        assertEquals("Hello & welcome", xmlCues[0].text)
    }

    @Test
    fun controllerHandlesMinimizeRestorePaginationChannelPlaylistsOfflineMultiAccountAndImport() = runTest {
        val gw = Wave4BFakeGateway()
        gw.feedPages["FEwhat_to_watch" to ""] = listOf(VideoFeedCard("v1", "First", "ChA", "UC12345678901234567890")) to "page2_tok"
        gw.feedPages["FEwhat_to_watch" to "page2_tok"] = listOf(VideoFeedCard("v2", "Second", "ChA", "UC12345678901234567890")) to ""
        gw.searchPages["kotlin" to ""] = listOf(VideoFeedCard("s1", "Kotlin 1", "Dev")) to "s_page2"
        gw.searchPages["kotlin" to "s_page2"] = listOf(VideoFeedCard("s2", "Kotlin 2", "Dev")) to ""
        gw.channelMap["UC12345678901234567890"] = listOf(
            VideoFeedCard("cv1", "Full Video", "ChA", "UC12345678901234567890"),
            VideoFeedCard("cs1", "Short Clip", "ChA", "UC12345678901234567890", isShort = true),
        )
        gw.bundles["v1"] = VideoPlaybackBundle("v1", "First", "ChA", "UC12345678901234567890", durationSec = 200L, commentsContinuation = "c_root", liveChatContinuation = "lc_1")
        gw.bundles["v2"] = VideoPlaybackBundle("v2", "Second", "ChA", "UC12345678901234567890", durationSec = 100L)
        gw.commentsMap["c_root"] = listOf(VideoComment("cm1", "Alice", text = "Top comment", replyCount = 1, continuationToken = "c_rep1")) to ""
        gw.commentsMap["c_rep1"] = listOf(VideoComment("cm1_r1", "Bob", text = "Nested reply")) to ""
        gw.liveChatPages["lc_1"] = listOf(VideoLiveChatMessage("m1", "Viewer", message = "Hi live!")) to "lc_2"

        val controller = VideoHubController(gw)
        controller.loadFeeds()
        assertEquals(listOf("v1"), controller.uiState.value.recommendedItems.map { it.videoId })
        assertTrue(controller.uiState.value.canLoadMoreActiveSection)

        assertEquals(1, controller.loadMoreActiveSection())
        assertEquals(listOf("v1", "v2"), controller.uiState.value.recommendedItems.map { it.videoId })
        assertFalse(controller.uiState.value.canLoadMoreActiveSection)

        controller.search("kotlin")
        assertEquals(1, controller.loadMoreActiveSection())
        assertEquals(listOf("s1", "s2"), controller.uiState.value.searchResults.map { it.videoId })

        // Minimize -> persistent Mini-PiP -> Restore
        controller.playVideoById("v1")
        controller.minimizePlayer(45_000L)
        assertTrue(controller.uiState.value.isPlayerMinimized)
        assertEquals(45_000L, controller.uiState.value.activePositionMs)
        assertNotNull(controller.uiState.value.activePlayback)
        controller.restorePlayer()
        assertFalse(controller.uiState.value.isPlayerMinimized)

        // Nested Comments & Live Chat polling
        controller.loadComments("v1")
        val parentComment = controller.uiState.value.comments.first()
        val replies = controller.loadCommentReplies("v1", parentComment)
        assertEquals(1, replies.size)
        assertEquals("Nested reply", controller.uiState.value.commentReplies[parentComment.id]?.first()?.text)
        controller.loadLiveChat()
        assertEquals(1, controller.uiState.value.liveChat.size)
        assertEquals("lc_2", controller.uiState.value.liveChatContinuation)

        // Channel page & SponsorBlock whitelist
        controller.openChannel("UC12345678901234567890", "ChA")
        assertEquals(2, controller.uiState.value.channelVideos.size)
        assertTrue(controller.toggleChannelWhitelist("UC12345678901234567890", "ChA"))
        assertTrue(controller.sponsorWhitelist.isWhitelisted("UC12345678901234567890", "ChA"))
        controller.closeChannel()
        assertNull(controller.uiState.value.activeChannelId)

        // Playable Playlists & Offline Downloads
        controller.addVideoToPlaylist("Favorites", "v1")
        controller.addVideoToPlaylist("Favorites", "v2")
        val pl = controller.uiState.value.playlists.first()
        assertTrue(controller.playPlaylist(pl).launched)
        assertEquals("v1", controller.uiState.value.activePlayback?.videoId)
        assertEquals(listOf("v2"), controller.uiState.value.queue.map { it.videoId })

        val offlineItem = VideoDownloadItem("off1", "Offline Movie", status = VideoDownloadStatus.COMPLETED, localPath = "/tmp/off1.mp4")
        assertTrue(controller.playOfflineDownload(offlineItem).launched)
        assertEquals("offline", controller.uiState.value.activePlayback?.sourceTier)

        // Multi-account switch & OPML/CSV subscription import
        assertTrue(controller.switchAccount("acc_2"))
        assertEquals("acc_2", controller.uiState.value.authSession?.resolvedAccountId)
        val csv = "Channel Id,Channel Url,Channel Title\nUC11111111111111111111,https://www.youtube.com/channel/UC11111111111111111111,Alpha Channel"
        assertEquals(1, controller.importSubscriptions(csv))
        assertTrue("UC11111111111111111111" in controller.uiState.value.subscribedChannelIds)
    }
}
