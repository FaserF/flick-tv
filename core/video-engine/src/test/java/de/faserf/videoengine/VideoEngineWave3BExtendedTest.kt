// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine

import de.faserf.videobridge.VideoPreviewKind
import de.faserf.videobridge.enhancements.SponsorBlockCategory
import de.faserf.videobridge.enhancements.SponsorBlockHttpResponse
import de.faserf.videobridge.enhancements.SponsorBlockHttpTransport
import de.faserf.videobridge.enhancements.SponsorBlockSegmentSubmission
import de.faserf.videobridge.enhancements.SponsorBlockVoteType
import de.faserf.videobridge.enhancements.SponsorBlockWriteClient
import de.faserf.videobridge.enhancements.SponsorBlockWriteResult
import de.faserf.videobridge.innertube.InnerTubeSessionState
import de.faserf.videoengine.auth.InMemoryVideoKeyValueStore
import de.faserf.videoengine.auth.VideoAuthVault
import de.faserf.videoengine.config.RuntimeExtractorConfig
import de.faserf.videoengine.config.RuntimeExtractorConfigStore
import de.faserf.videoengine.innertube.BotGuardMinter
import de.faserf.videoengine.innertube.InnerTubeClient
import de.faserf.videoengine.innertube.InnerTubeParsers
import de.faserf.videoengine.innertube.JsChallengeSolver
import de.faserf.videoengine.innertube.PoTokenMinter
import de.faserf.videoengine.innertube.RegexNTransformSolver
import de.faserf.videoengine.innertube.TrackingPingClient
import de.faserf.videoengine.innertube.WebViewJsChallengeSolver
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VideoEngineWave3BExtendedTest {
    @Test
    fun poTokenMinterCachesPerVideoBotGuardAndBgutilFallbackWithSts() = runTest {
        var nowSec = 1_000L
        var bgCalls = 0
        val fakeBotGuard = object : BotGuardMinter {
            override suspend fun mint(contentBinding: String, visitorData: String): String? {
                bgCalls++
                return if (contentBinding == "vid_local") "BG_LOCAL_TOKEN" else null
            }
        }
        var httpCalls = 0
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    httpCalls++
                    val body = """{"po_token":"BGUTIL_TOKEN_99","visitor_data":"VIS_BGUTIL","signature_timestamp":20250,"expires_in":120}"""
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                },
            )
            .build()

        val state = InnerTubeSessionState(initialVisitorData = "VIS_0")
        val minter = PoTokenMinter(
            sessionState = state,
            botGuardMinter = fakeBotGuard,
            httpClient = mockHttp,
            poTokenEndpointProvider = { "https://hub.example.test/bgutil/get_pot" },
            bearerTokenProvider = { "hub-tok" },
            poTokenTtlSec = 120L,
            clockEpochSec = { nowSec },
        )

        val local = minter.getPoToken("vid_local")
        assertNotNull(local)
        assertEquals("BG_LOCAL_TOKEN", local!!.poToken)
        assertEquals("BG_LOCAL_TOKEN", local.toServiceIntegrityJson().getString("poToken"))
        assertEquals(1, bgCalls)
        assertEquals(0, httpCalls)

        // Second lookup within TTL hits cache without re-minting.
        assertEquals("BG_LOCAL_TOKEN", minter.getPoToken("vid_local")!!.poToken)
        assertEquals(1, bgCalls)

        // Unknown video falls through BotGuard -> bgutil HTTP fallback and updates sts + visitorData.
        val remote = minter.getPoToken("vid_remote")
        assertNotNull(remote)
        assertEquals("BGUTIL_TOKEN_99", remote!!.poToken)
        assertEquals("VIS_BGUTIL", minter.currentVisitorData())
        assertEquals(20250, minter.currentSignatureTimestamp())
        assertEquals(1, httpCalls)

        // Advance past TTL -> re-fetches from bgutil.
        nowSec += 200L
        minter.getPoToken("vid_remote")
        assertEquals(2, httpCalls)

        // Extract signatureTimestamp directly from player base.js.
        assertEquals(20333, minter.updateSignatureTimestampFromJs("var x={signatureTimestamp:20333};"))
        assertEquals(20333, minter.currentSignatureTimestamp())
        minter.close()
    }

    @Test
    fun adaptive4kHdrAv1OriginalDrcFreeSelectionAndSyntheticDashMpd() {
        val playerJson = JSONObject()
            .put(
                "videoDetails",
                JSONObject()
                    .put("videoId", "hdr4k01")
                    .put("title", "4K HDR Demo")
                    .put("author", "CinemaLab")
                    .put("lengthSeconds", "240")
                    .put("shortDescription", "00:00 Intro\n01:30 Deep Dive"),
            )
            .put(
                "captions",
                JSONObject().put(
                    "playerCaptionsTracklistRenderer",
                    JSONObject().put(
                        "captionTracks",
                        JSONArray().put(
                            JSONObject()
                                .put("languageCode", "en")
                                .put("name", JSONObject().put("simpleText", "English"))
                                .put("baseUrl", "https://example.test/sub_en.vtt"),
                        ),
                    ),
                ),
            )
            .put(
                "playbackTracking",
                JSONObject().put("videostatsWatchtimeUrl", JSONObject().put("baseUrl", "https://www.youtube.com/api/stats/watchtime")),
            )
            .put(
                "streamingData",
                JSONObject()
                    .put(
                        "formats",
                        JSONArray().put(
                            JSONObject()
                                .put("itag", 18)
                                .put("url", "https://example.test/muxed360.mp4")
                                .put("mimeType", """video/mp4; codecs="avc1.42001E, mp4a.40.2"""")
                                .put("width", 640)
                                .put("height", 360)
                                .put("fps", 30)
                                .put("bitrate", 600_000L),
                        ),
                    )
                    .put(
                        "adaptiveFormats",
                        JSONArray()
                            .put(
                                JSONObject()
                                    .put("itag", 399)
                                    .put("url", "https://example.test/1080_av1.mp4")
                                    .put("mimeType", """video/mp4; codecs="av01.0.08M.08"""")
                                    .put("width", 1920)
                                    .put("height", 1080)
                                    .put("fps", 60)
                                    .put("bitrate", 4_000_000L)
                                    .put("initRange", JSONObject().put("start", "0").put("end", "700"))
                                    .put("indexRange", JSONObject().put("start", "701").put("end", "1400")),
                            )
                            .put(
                                JSONObject()
                                    .put("itag", 701)
                                    .put("url", "https://example.test/4k_hdr_av1.mp4")
                                    .put("mimeType", """video/mp4; codecs="av01.0.13M.10.0.110.09.16.09.0"""")
                                    .put("width", 3840)
                                    .put("height", 2160)
                                    .put("fps", 60)
                                    .put("bitrate", 18_000_000L)
                                    .put(
                                        "colorInfo",
                                        JSONObject()
                                            .put("primaries", "COLOR_PRIMARIES_BT2020")
                                            .put("transferCharacteristics", "COLOR_TRANSFER_CHARACTERISTICS_SMPTEST2084")
                                            .put("matrixCoefficients", "COLOR_MATRIX_COEFFICIENTS_BT2020_NCL"),
                                    )
                                    .put("initRange", JSONObject().put("start", "0").put("end", "800"))
                                    .put("indexRange", JSONObject().put("start", "801").put("end", "1600")),
                            )
                            .put(
                                JSONObject()
                                    .put("itag", 251)
                                    .put("url", "https://example.test/audio_en_drc.webm")
                                    .put("mimeType", """audio/webm; codecs="opus"""")
                                    .put("bitrate", 160_000L)
                                    .put("xtags", "acont=original:drc=1")
                                    .put("audioTrack", JSONObject().put("id", "en.4-drc").put("displayName", "English original DRC")),
                            )
                            .put(
                                JSONObject()
                                    .put("itag", 251)
                                    .put("url", "https://example.test/audio_en_clean.webm")
                                    .put("mimeType", """audio/webm; codecs="opus"""")
                                    .put("bitrate", 156_000L)
                                    .put("xtags", "acont=original")
                                    .put("audioTrack", JSONObject().put("id", "en.4").put("displayName", "English original")),
                            )
                            .put(
                                JSONObject()
                                    .put("itag", 250)
                                    .put("url", "https://example.test/audio_de_dub.webm")
                                    .put("mimeType", """audio/webm; codecs="opus"""")
                                    .put("bitrate", 192_000L)
                                    .put("audioTrack", JSONObject().put("id", "de.3").put("displayName", "German dubbed")),
                            ),
                    ),
            )
            .put(
                "frameworkUpdates",
                JSONObject().put(
                    "heatMarkers",
                    JSONArray().put(
                        JSONObject()
                            .put("timeRangeStartMillis", "10000")
                            .put("markerDurationMillis", "5000")
                            .put("heatMarkerIntensityScoreNormalized", 0.92),
                    ),
                ),
            )

        val bundle = InnerTubeParsers.parsePlayerResponse(playerJson, clientProfile = "TVHTML5")
        assertNotNull(bundle)
        assertTrue(bundle!!.videoStreams.any { it.isMuxed && it.itag == 18 })
        assertNotNull(bundle.bestAdaptiveVideo)
        assertEquals(2160, bundle.bestAdaptiveVideo!!.height)
        assertTrue(bundle.bestAdaptiveVideo!!.isHdr)
        assertNotNull(bundle.bestAudioTrack)
        assertEquals("en.4", bundle.bestAudioTrack!!.audioTrackId)
        assertTrue(bundle.bestAudioTrack!!.isOriginal)
        assertFalse(bundle.bestAudioTrack!!.isDrc)
        assertTrue(bundle.syntheticDashMpdXml.contains("<MPD"))
        assertTrue(bundle.syntheticDashMpdXml.contains("4k_hdr_av1.mp4"))
        assertTrue(bundle.syntheticDashMpdXml.contains("sub_en.vtt"))
        assertEquals(2, bundle.chapters.size)
        assertEquals(1, bundle.heatmapPoints.size)
        assertEquals("https://www.youtube.com/api/stats/watchtime", bundle.playbackTrackingUrl)
    }

    @Test
    fun wave2ACanonicalConfigEnvelopeAndRepoConfigParseCleanly() {
        val repoFile = File("../../runtime-config/video-extractor-config.json")
        val rawRepo = if (repoFile.isFile) repoFile.readText(Charsets.UTF_8) else RuntimeExtractorConfig.DEFAULT_CONFIG.toJsonString()
        val parsedRepo = RuntimeExtractorConfig.fromJson(rawRepo)
        assertTrue(parsedRepo.profiles.isNotEmpty())
        assertNotNull(parsedRepo.profileById("TVHTML5"))

        // Exact Wave 2A /api/v1/video/config envelope: {config: {...}, payload: "<canonical string>", sha256: "<sha256(payload)>"}
        val canonicalPayload = """{"clients":[{"client_name":"TVHTML5","client_version":"7.20260401.14.00","id":"TVHTML5","priority":1,"supports_oauth":true}],"version":"2026.12.1"}"""
        val sha = RuntimeExtractorConfigStore.sha256Hex(canonicalPayload)
        val wave2aResponse = JSONObject()
            .put("config", JSONObject(canonicalPayload))
            .put("payload", canonicalPayload)
            .put("version", "2026.12.1")
            .put("sha256", sha)
            .toString()

        val store = RuntimeExtractorConfigStore()
        val verified = store.parseAndVerify(wave2aResponse)
        assertNotNull(verified)
        assertEquals("2026.12.1", verified!!.versionLabel)
        assertTrue(verified.profileById("TVHTML5")!!.supportsOAuth)

        // Payload-only string envelope (no config object).
        val payloadOnly = JSONObject().put("payload", canonicalPayload).put("sha256", sha).toString()
        assertNotNull(store.parseAndVerify(payloadOnly))
    }

    @Test
    fun authVaultPersistsAvatarUrlAndMultiAccountSync() {
        val vault = VideoAuthVault(store = InMemoryVideoKeyValueStore())
        val a1 = VideoAuthSession(
            accessToken = "tok-a", refreshToken = "ref-a", expiresAtEpochSec = 9999999999L,
            accountName = "Alice", accountEmail = "alice@example.com",
            avatarUrl = "https://img.example.test/alice.png", accountId = "acc-alice",
        )
        val a2 = VideoAuthSession(
            accessToken = "tok-b", refreshToken = "ref-b", expiresAtEpochSec = 9999999999L,
            accountName = "Bob", accountEmail = "bob@example.com",
            avatarUrl = "https://img.example.test/bob.png", accountId = "acc-bob",
        )
        vault.saveSession(a1)
        vault.saveSession(a2)
        assertEquals("https://img.example.test/bob.png", vault.currentSession()?.avatarUrl)

        val exported = vault.exportSyncJson()
        val target = VideoAuthVault(store = InMemoryVideoKeyValueStore())
        val imported = target.importSyncJson(exported)
        assertNotNull(imported)
        assertEquals("acc-bob", imported!!.accountId)
        assertEquals("https://img.example.test/bob.png", imported.avatarUrl)
        assertEquals(2, target.listAccounts().size)
        assertEquals("https://img.example.test/alice.png", target.switchAccount("acc-alice")?.avatarUrl)
    }

    @Test
    fun oauthRoutesBrowseSearchNextThroughTvHtml5AndTrackingPingHonorsIncognito() = runTest {
        val calls = mutableListOf<Triple<String, String?, String?>>()
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    calls += Triple(req.url.toString(), req.header("X-YouTube-Client-Name"), req.header("Authorization"))
                    Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body("""{"responseContext":{}}""".toResponseBody("application/json".toMediaType()))
                        .build()
                },
            )
            .build()

        val client = InnerTubeClient(httpClient = mockHttp, accessTokenProvider = { "ya29.oauth" })
        client.browse("FEsubscriptions")
        client.search("kotlin tv")
        client.next("vid999")
        assertEquals(3, calls.size)
        assertTrue(calls.all { it.second == "7" && it.third == "Bearer ya29.oauth" })

        val pingClient = TrackingPingClient(httpClient = mockHttp, accessTokenProvider = { "ya29.oauth" })
        assertFalse(pingClient.reportWatchTime("vid999", "https://www.youtube.com/api/stats/watchtime", 42L, incognito = true))
        assertEquals(3, calls.size)
        assertTrue(pingClient.reportWatchTime("vid999", "https://www.youtube.com/api/stats/watchtime", 42L, totalDurationSec = 120L))
        assertEquals(4, calls.size)
        assertTrue(calls.last().first.contains("docid=vid999") && calls.last().first.contains("cmt=42") && calls.last().first.contains("len=120"))
        assertEquals("Bearer ya29.oauth", calls.last().third)
    }

    @Test
    fun routerPreviewWave2ACommentsAndSponsorBlockWriterDelegation() = runTest {
        val seenUrls = mutableListOf<String>()
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val url = chain.request().url.toString()
                    seenUrls += url
                    val body = when {
                        url.contains("/api/v1/video/preview?id=") ->
                            """{"ok":true,"video_id":"pv01","kind":"storyboard","frames":["https://i.ytimg.com/vi/pv01/hq1.jpg","https://i.ytimg.com/vi/pv01/hq2.jpg"],"debounce_ms":450,"max_duration_ms":12000}"""
                        url.contains("/api/v1/video/comments?id=") ->
                            """{"comments":[{"author":"Dana","text":"Awesome","likes":42,"published_at":"2h ago","pinned":true}],"nextpage":"tok2"}"""
                        else -> "{}"
                    }
                    Response.Builder()
                        .request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                },
            )
            .build()

        val sbCalls = mutableListOf<String>()
        val sbTransport = SponsorBlockHttpTransport { req ->
            sbCalls += req.url
            SponsorBlockHttpResponse(statusCode = 200, body = "OK")
        }

        val router = VideoExtractorRouter(
            httpClient = mockHttp,
            sponsorBlockWriter = SponsorBlockWriteClient(transport = sbTransport),
            mediaHubUrlProvider = { "https://hub.example.test" },
            mediaHubTokenProvider = { "tok" },
        )

        assertEquals("https://hub.example.test/api/v1/video/preview?id=pv01", router.buildPreviewUrl("pv01"))
        val preview = router.fetchPreview("pv01", VideoSettingsConfig(backendMode = VideoBackendMode.SERVER_ONLY))
        assertNotNull(preview)
        assertEquals(VideoPreviewKind.STORYBOARD_FRAMES, preview!!.kind)
        assertEquals(2, preview.fallbackFrameUrls.size)
        assertEquals(450L, preview.debounceMs)

        val (comments, next) = router.fetchComments("pv01", "", VideoSettingsConfig(backendMode = VideoBackendMode.SERVER_ONLY))
        assertEquals(1, comments.size)
        assertEquals("42", comments.single().likeCountText)
        assertEquals("2h ago", comments.single().publishedText)
        assertTrue(comments.single().isPinned)
        assertEquals("tok2", next)
        assertTrue(seenUrls.any { it.contains("/api/v1/video/comments?id=pv01") })

        val localUser = "a".repeat(36)
        val segUuid = "b".repeat(64)
        val vote = router.voteSponsorSegment(segUuid, localUser, SponsorBlockVoteType.UPVOTE)
        assertTrue(vote is SponsorBlockWriteResult.Success)
        val submit = router.submitSponsorSegment(
            videoId = "dQw4w9WgXcQ",
            localUserId = localUser,
            segments = listOf(SponsorBlockSegmentSubmission(startTimeSec = 10.0, endTimeSec = 25.0, category = SponsorBlockCategory.SPONSOR)),
            videoDurationSec = 120.0,
        )
        assertTrue(submit is SponsorBlockWriteResult.Success)
        assertEquals(2, sbCalls.size)

        // Verify JS challenge helper extraction + safe invoker generation.
        val sampleJs = """var _sig=function(a){a=a.split("");return a.join("")};a.get("n"))&&(b=nFunc[0](b));"""
        assertEquals("_sig", JsChallengeSolver.extractSigFunctionName(sampleJs))
        assertEquals("nFunc[0]", JsChallengeSolver.extractNFunctionName(sampleJs))
        val expr = WebViewJsChallengeSolver.buildInvokerExpression("window.__ytSigDecipher", "_sig", "\"abc\"")
        assertTrue(expr.contains("_sig(\"abc\")"))
        assertNotNull(RegexNTransformSolver())
    }
}
