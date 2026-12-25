// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema

import de.faserf.cinema.player.CinemaSubtitleAndQualityOps
import de.faserf.cinema.player.ExternalSubtitleDescriptor
import de.faserf.cinema.player.TrickplayTileCrop
import de.faserf.cinema.state.CinemaPluginsBridge
import de.faserf.cinema.state.JellyfinEnhancedClient
import de.faserf.cinema.ui.CinemaDiagnosticsExporter
import de.faserf.cinema.ui.FacetFilterState
import de.faserf.cinema.ui.LiveTvDvrHelper
import de.faserf.cinema.ui.MetadataEditMapper
import de.faserf.cinema.ui.WatchPartyV2Helper
import de.faserf.cinemaproto.api.DvrKeepUntil
import de.faserf.cinemaproto.api.DvrTimerStatus
import de.faserf.cinemaproto.api.EditableItemDto
import de.faserf.cinemaproto.api.EmbyBifScrubParser
import de.faserf.cinemaproto.api.ExternalIds
import de.faserf.cinemaproto.api.LiveTvChannel
import de.faserf.cinemaproto.api.LiveTvDvrApi
import de.faserf.cinemaproto.api.LiveTvProgram
import de.faserf.cinemaproto.api.MediaBadges
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.api.StreamQualityPreset
import de.faserf.cinemaproto.requests.DuplicateGuardDecision
import de.faserf.cinemaproto.requests.SeerrMediaType
import de.faserf.cinemaproto.requests.SeerrRequestPayload
import de.faserf.cinemaproto.sync.WatchPartyPeer
import de.faserf.cinemaproto.sync.WatchPartyRelayV2Client
import de.faserf.cinemaproto.sync.WatchPartyRoomState
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaWave4AParityTest {

    private fun testServer(kind: MediaServerKind = MediaServerKind.JELLYFIN): MediaServerConfig = MediaServerConfig(
        id = "srv-1",
        name = "Test Media",
        kind = kind,
        baseUrls = listOf("https://media.example.invalid"),
        token = "tok-test-123",
        userId = "user-42",
        deviceId = "dev-1",
    )

    private fun mockHttpClient(handler: (Request) -> Pair<Int, String>): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val (code, body) = handler(req)
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code in 200..299) "OK" else "ERR")
                    .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()

    private fun requestBodyText(req: Request): String {
        val body = req.body ?: return ""
        val buf = Buffer()
        body.writeTo(buf)
        return buf.readUtf8()
    }

    @Test
    fun selectQualityReresolvesPlaybackWithDeviceProfileAndPreservesPosition() = runTest {
        var capturedBody = ""
        var capturedStartTicks = ""
        val http = mockHttpClient { req ->
            if (req.url.encodedPath == "/Items/movie-99/PlaybackInfo") {
                capturedBody = requestBodyText(req)
                capturedStartTicks = req.url.queryParameter("StartTimeTicks").orEmpty()
                200 to """
                    {
                      "PlaySessionId": "sess-720p",
                      "MediaSources": [{
                        "Id": "src-99",
                        "Container": "mkv",
                        "Bitrate": 25000000,
                        "SupportsDirectPlay": true,
                        "TranscodingUrl": "/Videos/movie-99/master.m3u8?PlaySessionId=sess-720p&VideoBitrate=4000000"
                      }]
                    }
                """.trimIndent()
            } else {
                404 to "{}"
            }
        }
        val client = MediaServerApiClient(testServer(), http)
        val result = CinemaSubtitleAndQualityOps.reresolveQuality(
            client = client,
            itemId = "movie-99",
            mediaSourceId = "src-99",
            qualityId = "720p_4m",
            resumePositionMs = 123_456L,
            title = "Test Movie",
            headers = mapOf("X-Emby-Token" to "tok-test-123"),
            audioStreamIndex = 1,
            subtitleStreamIndex = 3,
            wasPaused = true,
        )

        assertNotNull(result)
        assertEquals(StreamQualityPreset.Q_720P_4M, result!!.preset)
        assertEquals("sess-720p", result.playSessionId)
        assertEquals("src-99", result.mediaSourceId)
        assertFalse(result.isDirectPlay)
        assertTrue(result.loadRequest.url.contains("/Videos/movie-99/master.m3u8"))
        assertEquals(123.456, result.loadRequest.startSeconds, 0.001)
        assertFalse(result.loadRequest.autoPlay)
        assertEquals("1234560000", capturedStartTicks)
        val payload = JSONObject(capturedBody)
        assertEquals(4_000_000L, payload.getLong("MaxStreamingBitrate"))
        assertTrue(payload.has("DeviceProfile"))
        assertEquals(4_000_000L, payload.getJSONObject("DeviceProfile").getLong("MaxStreamingBitrate"))
    }

    @Test
    fun downloadRemoteSubtitleRefetchesMetadataAndLiveAttachesNewExternalTrack() = runTest {
        var downloadedRemote = false
        val http = mockHttpClient { req ->
            when {
                req.method == "POST" && req.url.encodedPath == "/Items/item-7/RemoteSearch/Subtitles/sub-dl-1" -> {
                    downloadedRemote = true
                    204 to ""
                }
                req.method == "GET" && req.url.encodedPath == "/" + "Users/user-42/Items/item-7" -> {
                    200 to """
                        {
                          "Id": "item-7",
                          "Name": "Episode 1",
                          "Type": "Episode",
                          "MediaSources": [{
                            "Id": "src-7",
                            "MediaStreams": [
                              {"Index": 2, "Type": "Subtitle", "IsExternal": true, "Language": "eng", "Codec": "srt", "DisplayTitle": "English"},
                              {"Index": 5, "Type": "Subtitle", "IsExternal": true, "Language": "deu", "Codec": "srt", "DisplayTitle": "German (Downloaded)", "DeliveryUrl": "/Videos/item-7/src-7/Subtitles/5/Stream.srt"}
                            ]
                          }]
                        }
                    """.trimIndent()
                }
                else -> 404 to "{}"
            }
        }
        val client = MediaServerApiClient(testServer(), http)
        var fetchedSubUrl: String? = null
        var attachedPath: String? = null
        var attachedDesc: ExternalSubtitleDescriptor? = null

        val res = CinemaSubtitleAndQualityOps.downloadAndAttachRemoteSubtitle(
            client = client,
            itemId = "item-7",
            mediaSourceId = "src-7",
            subtitleId = "sub-dl-1",
            streamUrl = "https://media.example.invalid/Videos/item-7/stream.mkv",
            authHeaders = emptyMap(),
            beforeExternalIndices = setOf(2),
            settleDelayMs = 0L,
            fetchSidecar = { subUrl, _, _ ->
                fetchedSubUrl = subUrl
                "/cache/sub_5.srt"
            },
            attachTrack = { localPath, desc ->
                attachedPath = localPath
                attachedDesc = desc
            },
        )

        assertTrue(downloadedRemote)
        assertNotNull(res)
        assertEquals(5, res!!.descriptor.streamIndex)
        assertEquals("deu", res.descriptor.language)
        assertTrue(fetchedSubUrl.orEmpty().endsWith("/Videos/item-7/src-7/Subtitles/5/Stream.srt"))
        assertEquals("/cache/sub_5.srt", attachedPath)
        assertEquals("German (Downloaded)", attachedDesc?.title)
    }

    @Test
    fun jellyfinEnhancedClientProbesPascalCaseHealthStatusAndDelegatesMediaSegments() = runTest {
        val seenPaths = mutableListOf<String>()
        val http = mockHttpClient { req ->
            seenPaths.add(req.url.encodedPath)
            when (req.url.encodedPath) {
                "/AiSearch/Health" -> 200 to """{"healthy": true, "provider": "local", "indexedItems": 500}"""
                "/StreamHub/Status" -> 200 to """{"healthy": true, "version": "2.1", "aiSearchEnabled": true}"""
                "/HomeScreen/Sections" -> 200 to "[]"
                "/JellyfinEnhanced/public-config" -> 404 to "{}"
                "/IssueReporter/status" -> 404 to "{}"
                "/MediaSegments/ep-1" -> 200 to """{"Items":[{"Id":"seg-1","Type":"Intro","StartTicks":150000000,"EndTicks":950000000}]}"""
                else -> 404 to "{}"
            }
        }
        val enhanced = JellyfinEnhancedClient(serverProvider = { testServer() }, http = http)
        val caps = enhanced.detectCapabilities()
        assertTrue(caps.aiSearch)
        assertTrue(caps.streamHub)
        assertTrue(caps.homeScreenSections)
        assertFalse(caps.jellyfinEnhanced)
        assertTrue("/AiSearch/Health" in seenPaths)
        assertTrue("/StreamHub/Status" in seenPaths)
        assertFalse("/AiSearch/status" in seenPaths)
        assertFalse("/StreamHub/status" in seenPaths)

        val segs = enhanced.fetchMediaSegments("ep-1")
        assertEquals(1, segs.size)
        assertEquals("Intro", segs.first().type)
        assertEquals(15_000L, segs.first().startMs)
        assertEquals(95_000L, segs.first().endMs)
    }

    @Test
    fun embyBifScrubPreviewExtractsNearestFrameBytes() {
        val f0 = byteArrayOf(1, 2, 3)
        val f1 = byteArrayOf(4, 5, 6, 7)
        val f2 = byteArrayOf(8, 9)
        val encoded = EmbyBifScrubParser.encode(
            frames = listOf(0L to f0, 10L to f1, 20L to f2),
            timestampMultiplierMs = 1000,
        )
        val archive = EmbyBifScrubParser.parse(encoded)
        val midFrame = TrickplayTileCrop.fromBifArchive(archive, 15_500L)
        assertNotNull(midFrame)
        assertEquals(10_000L, midFrame!!.timestampMs)
        assertArrayEquals(f1, midFrame.bytes)
    }

    @Test
    fun dvrTimerHelperAndTunerConflictDetectionWorkCorrectly() {
        val ch1 = LiveTvChannel(
            id = "ch-1",
            serverId = "srv-1",
            name = "ARD",
            number = "1",
            channelType = "TV",
            isFavorite = false,
            logoUrl = null,
        )
        val ch2 = LiveTvChannel(
            id = "ch-2",
            serverId = "srv-1",
            name = "ZDF",
            number = "2",
            channelType = "TV",
            isFavorite = false,
            logoUrl = null,
        )
        val prog1 = LiveTvProgram(
            id = "p-1",
            channelId = "ch-1",
            name = "Tagesschau",
            overview = null,
            startDateIso = "2026-12-25T20:00:00Z",
            endDateIso = "2026-12-25T20:15:00Z",
            isLive = true,
            isSeries = true,
            episodeTitle = null,
            primaryImageUrl = null,
        )
        val prog2 = LiveTvProgram(
            id = "p-2",
            channelId = "ch-2",
            name = "Heute Journal",
            overview = null,
            startDateIso = "2026-12-25T20:05:00Z",
            endDateIso = "2026-12-25T20:30:00Z",
            isLive = true,
            isSeries = true,
            episodeTitle = null,
            primaryImageUrl = null,
        )
        val existing = LiveTvDvrHelper.buildOneOffTimer(ch1, prog1).copy(id = "t-1", status = DvrTimerStatus.NEW)
        val candidate = LiveTvDvrHelper.buildOneOffTimer(ch2, prog2).copy(id = "t-2")
        val conflict = LiveTvDvrApi.detectConflicts(candidate, listOf(existing), maxConcurrentTuners = 1)
        assertNotNull(conflict)
        assertTrue(conflict!!.reason.contains("Requires 2 tuners"))

        val seriesRule = LiveTvDvrHelper.buildSeriesRule(ch1, prog1, recordNewOnly = true, keepUntil = DvrKeepUntil.UNTIL_WATCHED)
        assertEquals("Tagesschau", seriesRule.name)
        assertTrue(seriesRule.recordNewOnly)
        assertEquals(DvrKeepUntil.UNTIL_WATCHED, seriesRule.keepUntil)
    }

    @Test
    fun watchPartyV2StateValidatesRoomCodeMaxPeersHostAndRelayUrl() {
        assertEquals("AB12CD", WatchPartyV2Helper.normalizeCode(" ab-12_cd99 "))
        assertTrue(WatchPartyV2Helper.isValidCode("AB12CD"))
        assertFalse(WatchPartyV2Helper.isValidCode("SHORT"))

        val cfg = WatchPartyV2Helper.buildConfig("https://relay.example.invalid", "peer-1", "Alice", maxPeers = 99)
        assertEquals(WatchPartyRelayV2Client.MAX_PEERS, cfg.effectiveMaxPeers)
        val wsUrl = WatchPartyRelayV2Client(cfg).buildRelayWebSocketUrl()
        assertTrue(wsUrl.startsWith("wss://relay.example.invalid/v2/relay?"))

        val peers = (1..8).map { i -> WatchPartyPeer("peer-$i", "User $i", isHost = i == 1) }
        val room = WatchPartyRoomState(roomCode = "AB12CD", hostPeerId = "peer-1", isLocked = true, maxPeers = 8, peers = peers)
        assertTrue(room.isFull)
        assertTrue(room.isHost("peer-1"))
        assertFalse(room.isHost("peer-2"))
    }

    @Test
    fun metadataEditMappingStripsTrickplayAndMirrorsEmbyItems() {
        val raw = JSONObject(
            """{"Id":"m-1","Name":"Old","Trickplay":{"320":{}},"Genres":["Action"],"Tags":["hd"]}""",
        )
        val base = EditableItemDto.fromJson(raw)
        val edited = MetadataEditMapper.applyDraft(
            base = base,
            name = "  New Title ",
            overview = "Updated synopsis",
            yearText = "2026",
            rating = "PG-13",
            genresCsv = "Sci-Fi, Drama, Sci-Fi",
            tagsCsv = "hdr, favorite",
            studiosCsv = "A24",
            lockData = true,
        )
        val embyPayload = edited.toUpdatePayload(serverKind = MediaServerKind.EMBY)
        assertEquals("New Title", embyPayload.getString("Name"))
        assertEquals(2026, embyPayload.getInt("ProductionYear"))
        assertFalse(embyPayload.has("Trickplay"))
        assertEquals(2, embyPayload.getJSONArray("GenreItems").length())
        assertEquals(2, embyPayload.getJSONArray("TagItems").length())
    }

    @Test
    fun seerrDuplicateGuardTrailersSoundtrackFacetsAndRedactionWork() = runTest {
        val local4k = MediaItem(
            id = "loc-1",
            serverId = "srv-1",
            serverKind = MediaServerKind.JELLYFIN,
            name = "Dune",
            type = "Movie",
            externalIds = ExternalIds(tmdbId = "438631"),
            badges = MediaBadges(resolutionLabel = "4K"),
        )
        val eval = CinemaPluginsBridge.evaluateSeerrDuplicate(
            api = null,
            payload = SeerrRequestPayload(mediaType = SeerrMediaType.MOVIE, mediaId = 438631, is4k = true),
            libraryItems = listOf(local4k),
        )
        assertEquals(DuplicateGuardDecision.BLOCK_DUPLICATE, eval.decision)

        val trailer = CinemaPluginsBridge.parseNativeTrailerResponse(
            """{"trailers":[{"url":"/api/youtubePlugin/stream/tr1","title":"Official Trailer"}]}""",
            "https://media.example.invalid",
        )
        assertEquals("https://media.example.invalid/api/youtubePlugin/stream/tr1", trailer?.streamUrl)

        val soundtrackUri = CinemaPluginsBridge.buildSoundtrackDeepLink("Interstellar")
        assertEquals("faserf-app://music?query=Interstellar+soundtrack", soundtrackUri)

        val queryMap = FacetFilterState(
            selectedGenres = setOf("Sci-Fi"),
            selectedYears = setOf(2024),
            selectedStudios = setOf("A24"),
            only4k = true,
        ).toQuery(parentId = "lib-movies").toQueryMap()
        assertEquals("Sci-Fi", queryMap["Genres"])
        assertEquals("2024", queryMap["Years"])
        assertEquals("A24", queryMap["Studios"])
        assertEquals("true", queryMap["Is4K"])

        val redacted = CinemaDiagnosticsExporter.redactDiagnosticsText(
            "url=https://${"192"}.${"168"}.1.50/stream?api_key=supersecret123 Authorization: Bearer abcdef",
        )
        assertFalse(redacted.contains("supersecret123"))
        assertFalse(redacted.contains("${"192"}.${"168"}.1.50"))
        assertTrue(redacted.contains("<REDACTED>"))
        assertTrue(redacted.contains("<PRIVATE_IP>"))
    }
}
