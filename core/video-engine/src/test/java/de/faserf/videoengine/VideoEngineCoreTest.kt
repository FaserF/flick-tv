// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine

import de.faserf.videoengine.auth.InMemoryVideoKeyValueStore
import de.faserf.videoengine.auth.LocalVideoLibraryStore
import de.faserf.videoengine.auth.VideoAuthVault
import de.faserf.videoengine.config.RuntimeExtractorConfig
import de.faserf.videoengine.config.RuntimeExtractorConfigStore
import de.faserf.videoengine.enhancements.ContentFilterEngine
import de.faserf.videoengine.enhancements.DeArrowClient
import de.faserf.videoengine.enhancements.ReturnYouTubeDislikeClient
import de.faserf.videoengine.enhancements.SponsorBlockClient
import de.faserf.videoengine.innertube.InnerTubeParsers
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoEngineCoreTest {
    @Test
    fun videoSettingsSmartDefaultsAndJsonRoundTrip() {
        val def = VideoSettingsConfig.DEFAULT
        assertEquals(VideoBackendMode.NATIVE_AUTO, def.backendMode)
        assertEquals(VideoPlayerEngineMode.MEDIA3, def.playerEngine)
        assertTrue(def.forceOriginalAudio)
        assertTrue(def.sponsorBlockEnabled)
        assertEquals(SponsorAction.AUTO_SKIP, def.sponsorActionFor(SponsorCategory.SPONSOR))
        assertEquals(SponsorAction.AUTO_SKIP, def.sponsorActionFor(SponsorCategory.MUSIC_OFFTOPIC))
        assertEquals(SponsorAction.TOAST, def.sponsorActionFor(SponsorCategory.SELFPROMO))
        assertEquals(SponsorAction.TOAST, def.sponsorActionFor(SponsorCategory.INTERACTION))
        assertEquals(SponsorAction.MARKER, def.sponsorActionFor(SponsorCategory.INTRO))
        assertEquals(SponsorAction.MARKER, def.sponsorActionFor(SponsorCategory.OUTRO))
        assertEquals(SponsorAction.MARKER, def.sponsorActionFor(SponsorCategory.PREVIEW))
        assertEquals(SponsorAction.MARKER, def.sponsorActionFor(SponsorCategory.FILLER))
        assertEquals(SponsorAction.MARKER, def.sponsorActionFor(SponsorCategory.POI_HIGHLIGHT))

        val custom = def.copy(
            backendMode = VideoBackendMode.SERVER_ONLY,
            playerEngine = VideoPlayerEngineMode.LIBMPV,
            force4k = true,
            forceHdr = true,
            defaultSpeed = 1.5f,
            hideShorts = true,
            keywordFilters = listOf("reaction", "clickbait"),
            channelFilters = listOf("UC12345"),
            sponsorPolicy = def.sponsorPolicy + (SponsorCategory.INTRO to SponsorAction.AUTO_SKIP),
        )
        val restored = VideoSettingsConfig.fromJson(custom.toJson())
        assertEquals(custom, restored)
        assertEquals(SponsorAction.OFF, custom.copy(sponsorBlockEnabled = false).sponsorActionFor(SponsorCategory.SPONSOR))
    }

    @Test
    fun sponsorBlockNineCategoryParsingAndEvaluator() {
        val raw = JSONArray().apply {
            put(JSONObject().put("UUID", "s1").put("category", "sponsor").put("segment", JSONArray(listOf(10.0, 25.0))))
            put(JSONObject().put("UUID", "s2").put("category", "selfpromo").put("segment", JSONArray(listOf(40.0, 50.0))))
            put(JSONObject().put("UUID", "s3").put("category", "poi_highlight").put("actionType", "poi").put("segment", JSONArray(listOf(60.0, 60.0))))
            put(JSONObject().put("UUID", "s4").put("category", "music_offtopic").put("segment", JSONArray(listOf(70.0, 80.0))))
        }.toString()
        val segments = SponsorBlockClient.parseSegmentsJson(raw)
        assertEquals(4, segments.size)

        val activeSponsor = SponsorBlockClient.findActiveSegment(segments, 15.0)
        assertNotNull(activeSponsor)
        assertEquals("s1", activeSponsor!!.first.uuid)
        assertEquals(SponsorAction.AUTO_SKIP, activeSponsor.second)
        assertTrue(SponsorBlockClient.shouldAutoSkip(activeSponsor.first))

        val activePromo = SponsorBlockClient.findActiveSegment(segments, 45.0)
        assertNotNull(activePromo)
        assertEquals(SponsorAction.TOAST, activePromo!!.second)
        assertFalse(SponsorBlockClient.shouldAutoSkip(activePromo.first))

        assertNull(SponsorBlockClient.findActiveSegment(segments, 60.0))
        assertNull(SponsorBlockClient.findActiveSegment(segments, 15.0, mapOf(SponsorCategory.SPONSOR to SponsorAction.OFF)))
    }

    @Test
    fun deArrowAndRydParsing() {
        val deArrowRaw = JSONObject()
            .put("titles", JSONArray().put(JSONObject().put("title", "Actual Honest Title").put("original", false)))
            .put("thumbnails", JSONArray().put(JSONObject().put("timestamp", 123.5)))
            .toString()
        val da = DeArrowClient.parseDeArrowJson("abc123", deArrowRaw, "https://dearrow-thumb.ajay.app")
        assertNotNull(da)
        assertEquals("Actual Honest Title", da!!.title)
        assertEquals(123.5, da.thumbnailTimestampSec!!, 0.01)
        assertTrue(da.thumbnailUrl!!.contains("videoID=abc123&time=123.5"))

        val rydRaw = JSONObject()
            .put("id", "abc123")
            .put("likes", 12000L)
            .put("dislikes", 450L)
            .put("rating", 4.85)
            .put("viewCount", 500000L)
            .toString()
        val ryd = ReturnYouTubeDislikeClient.parseRydJson("abc123", rydRaw)
        assertNotNull(ryd)
        assertEquals(12000L, ryd!!.likes)
        assertEquals(450L, ryd.dislikes)
        assertEquals(500000L, ryd.viewCount)
    }

    @Test
    fun contentFilterEngineFiltersShortsLiveKeywordsAndChannels() {
        val cards = listOf(
            VideoFeedCard(id = "v1", title = "Deep Dive Kotlin", channelName = "GoodDev", channelId = "UC1"),
            VideoFeedCard(id = "v2", title = "Quick Tip", channelName = "Shorty", isShort = true, badge = "SHORTS"),
            VideoFeedCard(id = "v3", title = "24/7 LoFi", channelName = "Beats", isLive = true),
            VideoFeedCard(id = "v4", title = "Shocking REACTION video", channelName = "ReactGuy"),
            VideoFeedCard(id = "v5", title = "Normal Title", channelName = "Spam Channel", channelId = "UC_SPAM"),
        )
        val settings = VideoSettingsConfig(
            hideShorts = true,
            hideLive = true,
            keywordFilters = listOf("reaction"),
            channelFilters = listOf("UC_SPAM"),
        )
        val filtered = ContentFilterEngine.filter(cards, settings)
        assertEquals(listOf("v1"), filtered.map { it.id })
    }

    @Test
    fun runtimeExtractorConfigSha256VerificationAndFallback() {
        val store = RuntimeExtractorConfigStore()
        assertEquals(24, store.current().profiles.size)

        val payloadObj = JSONObject()
            .put("version", 2)
            .put("innertubeBaseUrl", "https://example.com/youtubei/v1")
            .put("profiles", JSONArray().put(RuntimeExtractorConfig.DEFAULT_PROFILES.first().toJson()))
        val payloadStr = payloadObj.toString()
        val goodSha = RuntimeExtractorConfigStore.sha256Hex(payloadStr)

        val envelope = JSONObject().put("sha256", goodSha).put("payload", payloadObj).toString()
        val parsed = store.parseAndVerify(envelope)
        assertNotNull(parsed)
        assertEquals(2, parsed!!.version)
        assertEquals("https://example.com/youtubei/v1", parsed.innertubeBaseUrl)

        val badEnvelope = JSONObject().put("sha256", "deadbeef").put("payload", payloadObj).toString()
        assertNull(store.parseAndVerify(badEnvelope))
        assertNull(store.parseAndVerify(payloadStr, expectedHeaderSha256 = "0000"))
        assertNotNull(store.parseAndVerify(payloadStr, expectedHeaderSha256 = goodSha))
    }

    @Test
    fun innerTubeParsersHandleFeedsStreamsOriginalAudioChaptersAndComments() {
        val feedJson = JSONObject().put(
            "contents",
            JSONArray().put(
                JSONObject().put(
                    "videoRenderer",
                    JSONObject()
                        .put("videoId", "vid01")
                        .put("title", JSONObject().put("runs", JSONArray().put(JSONObject().put("text", "Hello"))))
                        .put("lengthText", JSONObject().put("simpleText", "12:34"))
                        .put("ownerText", JSONObject().put("runs", JSONArray().put(JSONObject().put("text", "Creator"))))
                        .put("thumbnail", JSONObject().put("thumbnails", JSONArray().put(JSONObject().put("url", "https://img/hq.jpg").put("width", 1280)))),
                ),
            ).put(
                JSONObject().put(
                    "continuationItemRenderer",
                    JSONObject().put("continuationEndpoint", JSONObject().put("continuationCommand", JSONObject().put("token", "cont_1"))),
                ),
            ),
        )
        val (cards, cont) = InnerTubeParsers.parseFeedResponse(feedJson)
        assertEquals(1, cards.size)
        assertEquals("vid01", cards[0].id)
        assertEquals(754L, cards[0].durationSec)
        assertEquals("cont_1", cont)

        val playerJson = JSONObject()
            .put("videoDetails", JSONObject().put("videoId", "vid01").put("title", "Title").put("author", "Creator").put("lengthSeconds", "754"))
            .put(
                "streamingData",
                JSONObject()
                    .put("expiresInSeconds", "21600")
                    .put("hlsManifestUrl", "https://stream/master.m3u8")
                    .put(
                        "adaptiveFormats",
                        JSONArray()
                            .put(
                                JSONObject()
                                    .put("itag", 313)
                                    .put("url", "https://stream/4k.webm")
                                    .put("mimeType", """video/webm; codecs="vp9"""")
                                    .put("width", 3840)
                                    .put("height", 2160)
                                    .put("fps", 60)
                                    .put("colorInfo", JSONObject().put("transferCharacteristics", "COLOR_TRANSFER_CHARACTERISTICS_SMPTEST2084")),
                            )
                            .put(
                                JSONObject()
                                    .put("itag", 251)
                                    .put("url", "https://stream/audio_orig.webm")
                                    .put("mimeType", """audio/webm; codecs="opus"""")
                                    .put("bitrate", 160000L)
                                    .put("audioTrack", JSONObject().put("id", "en.4").put("displayName", "English original").put("audioIsDefault", true)),
                            )
                            .put(
                                JSONObject()
                                    .put("itag", 250)
                                    .put("url", "https://stream/audio_dub.webm")
                                    .put("mimeType", """audio/webm; codecs="opus"""")
                                    .put("bitrate", 128000L)
                                    .put("audioTrack", JSONObject().put("id", "de.3").put("displayName", "German dubbed").put("audioIsDefault", false)),
                            ),
                    ),
            )
        val bundle = InnerTubeParsers.parsePlayerResponse(playerJson, clientProfile = "ANDROID_VR")
        assertNotNull(bundle)
        assertTrue(bundle!!.videoStreams.any { it.height == 2160 && it.isHdr })
        assertTrue(bundle.videoStreams.any { it.isHls })
        assertEquals(2, bundle.audioTracks.size)
        assertTrue(bundle.audioTracks.first().isOriginal)
        assertEquals("en", bundle.audioTracks.first().languageCode)

        val nextJson = JSONObject().put(
            "chapters",
            JSONArray().put(
                JSONObject().put(
                    "chapterRenderer",
                    JSONObject().put("title", JSONObject().put("simpleText", "Intro")).put("timeRangeStartMillis", 0L),
                ),
            ).put(
                JSONObject().put(
                    "chapterRenderer",
                    JSONObject().put("title", JSONObject().put("simpleText", "Main")).put("timeRangeStartMillis", 60000L),
                ),
            ),
        )
        val chapters = InnerTubeParsers.parseChaptersFromNext(nextJson)
        assertEquals(listOf("Intro", "Main"), chapters.map { it.title })

        val commentsJson = JSONObject().put(
            "items",
            JSONArray().put(
                JSONObject().put(
                    "commentRenderer",
                    JSONObject()
                        .put("commentId", "c1")
                        .put("authorText", JSONObject().put("simpleText", "Alice"))
                        .put("contentText", JSONObject().put("simpleText", "Great video!"))
                        .put("authorIsChannelOwner", true),
                ),
            ),
        )
        val (comments, _) = InnerTubeParsers.parseCommentsResponse(commentsJson)
        assertEquals(1, comments.size)
        assertTrue(comments[0].isCreator)
        assertEquals("Great video!", comments[0].text)
    }

    @Test
    fun authVaultAndLocalLibrarySyncRoundTrip() {
        val vaultStore = InMemoryVideoKeyValueStore()
        val vault = VideoAuthVault(store = vaultStore)
        assertNull(vault.currentSession())
        val session = VideoAuthSession(
            accessToken = "ya29.test",
            refreshToken = "1//refresh",
            expiresAtEpochSec = 9999999999L,
            accountName = "Test User",
            accountEmail = "user@example.com",
            clientId = "client-id",
            updatedAtEpochSec = 100L,
        )
        vault.saveSession(session)
        val exported = vault.exportSyncJson()

        val targetVault = VideoAuthVault(store = InMemoryVideoKeyValueStore())
        val imported = targetVault.importSyncJson(exported)
        assertNotNull(imported)
        assertEquals("ya29.test", imported!!.accessToken)
        assertEquals("1//refresh", imported.refreshToken)
        assertEquals("user@example.com", imported.accountEmail)
        targetVault.signOut()
        assertNull(targetVault.currentSession())

        val lib = LocalVideoLibraryStore(store = InMemoryVideoKeyValueStore())
        val card = VideoFeedCard(id = "v1", title = "Demo", channelName = "Chan")
        lib.recordHistory(card)
        assertTrue(lib.toggleSubscription(card))
        assertTrue(lib.toggleWatchLater(card))
        lib.upsertBookmark(VideoBookmark("v1", "Demo", "Chan", 42_000L, note = "Key point"))
        lib.upsertPlaylist(VideoPlaylistRef("pl1", "Favorites", listOf("v1")))

        val libExport = lib.exportJson()
        val targetLib = LocalVideoLibraryStore(store = InMemoryVideoKeyValueStore())
        val snap = targetLib.importJson(libExport)
        assertNotNull(snap)
        assertEquals(1, snap!!.watchHistory.size)
        assertEquals(1, snap.subscribedChannels.size)
        assertEquals(1, snap.watchLater.size)
        assertEquals(42_000L, snap.bookmarks.single().positionMs)
        assertEquals("Favorites", snap.playlists.single().title)
    }
}
