// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine

import de.faserf.videobridge.innertube.InnerTubeSessionState
import de.faserf.videoengine.auth.InMemoryVideoKeyValueStore
import de.faserf.videoengine.auth.VideoAuthVault
import de.faserf.videoengine.config.RuntimeExtractorConfig
import de.faserf.videoengine.config.RuntimeExtractorConfigStore
import de.faserf.videoengine.innertube.InnerTubeClient
import de.faserf.videoengine.innertube.InnerTubeParsers
import de.faserf.videoengine.innertube.RegexNTransformSolver
import de.faserf.videoengine.innertube.WebPoTokenProvider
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VideoEngineWave3BTest {
    @Test
    fun runtimeExtractorConfigSupportsDualSchemasAnd24BridgeProfiles() {
        val defaults = RuntimeExtractorConfig.DEFAULT_CONFIG
        assertEquals(24, defaults.profiles.size)
        assertNotNull(defaults.profileById("VISIONOS"))
        assertEquals("TVHTML5", defaults.highestPriorityOAuthProfile()?.id)

        val snakeCaseEnvelope = JSONObject()
            .put("version", "2026.12.1")
            .put(
                "config",
                JSONObject()
                    .put("updated_at", "2026-12-25T00:00:00Z")
                    .put(
                        "clients",
                        JSONArray()
                            .put(
                                JSONObject()
                                    .put("id", "TVHTML5")
                                    .put("priority", 1)
                                    .put("client_name", "TVHTML5")
                                    .put("client_version", "7.20260401.14.00")
                                    .put("supports_oauth", true)
                                    .put("requires_po_token", false)
                                    .put("max_height", 2160),
                            )
                            .put(
                                JSONObject()
                                    .put("id", "WEB")
                                    .put("priority", 5)
                                    .put("client_name", "WEB")
                                    .put("client_version", "2.20260402.01.00")
                                    .put("supports_oauth", false)
                                    .put("requires_po_token", true),
                            ),
                    )
                    .put(
                        "endpoints",
                        JSONObject()
                            .put("innertube_base", "https://example.test/youtubei/v1")
                            .put("piped_fallbacks", JSONArray().put("https://piped.example.test")),
                    ),
            )
        val innerRaw = snakeCaseEnvelope.getJSONObject("config").toString()
        snakeCaseEnvelope.put("sha256", RuntimeExtractorConfigStore.sha256Hex(innerRaw))

        val store = RuntimeExtractorConfigStore()
        val parsed = store.parseAndVerify(snakeCaseEnvelope.toString())
        assertNotNull(parsed)
        assertEquals("2026.12.1", parsed!!.versionLabel)
        assertEquals("https://example.test/youtubei/v1", parsed.innertubeBaseUrl)
        assertEquals(listOf("https://piped.example.test"), parsed.pipedFallbackInstances)
        assertEquals(2, parsed.profiles.size)
        assertTrue(parsed.profileById("TVHTML5")!!.supportsOAuth)
        assertTrue(parsed.profileById("WEB")!!.requiresPoToken)

        val repoConfigFile = File("../../runtime-config/video-extractor-config.json")
        if (repoConfigFile.isFile) {
            val fromRepo = RuntimeExtractorConfig.fromJson(repoConfigFile.readText(Charsets.UTF_8))
            assertTrue(fromRepo.profiles.size >= 5)
            assertTrue(fromRepo.profileById("TVHTML5")!!.supportsOAuth)
        }
    }

    @Test
    fun jsChallengeSolverDeciphersSignatureCipherAndNParamWithTtlCache() = runTest {
        val samplePlayerJs = """
            var ab={r:function(a){a.reverse()},s:function(a,b){a.splice(0,b)},w:function(a,b){var c=a[0];a[0]=a[b%a.length];a[b%a.length]=c}};
            var decipher=function(a){a=a.split("");ab.w(a,2);ab.r(a,0);ab.s(a,1);return a.join("")};
        """.trimIndent()
        var fetchCount = 0
        var nowMs = 1_000L
        val solver = RegexNTransformSolver(
            cacheTtlMs = 60_000L,
            scriptFetcher = {
                fetchCount++
                samplePlayerJs
            },
            nTransformHook = { n, _ -> "transformed_$n" },
            clockMs = { nowMs },
        )

        val cipher = "sp=sig&s=abcdef&url=https%3A%2F%2Fexample.test%2Fvideoplayback%3Fn%3DorigN%26itag%3D248"
        val solved = solver.solveFormatUrl("", cipher, "https://www.youtube.com/s/player/demo/base.js")
        assertNotNull(solved)
        // "abcdef" -> swap(0,2)="cbadef" -> reverse="fedabc" -> splice(1)="edabc"
        assertTrue("Expected deciphered sig=edabc in $solved", solved!!.contains("sig=edabc"))
        assertTrue("Expected transformed n param in $solved", solved.contains("n=transformed_origN"))
        val cachedFetchCount = fetchCount
        solver.decipherSignature("abcdef", "https://www.youtube.com/s/player/demo/base.js")
        assertEquals("Expected base.js TTL cache hit", cachedFetchCount, fetchCount)

        nowMs += 120_000L
        solver.decipherSignature("abcdef", "https://www.youtube.com/s/player/demo/base.js")
        assertTrue("Expected base.js refresh after TTL expiry", fetchCount > cachedFetchCount)
    }

    @Test
    fun innerTubeClientRoutesOAuthThroughTvHtml5AndAttachesVisitorAndPoToken() = runTest {
        val capturedHeaders = mutableListOf<Pair<String, String?>>()
        val capturedBodies = mutableListOf<String>()
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    capturedHeaders += req.header("X-YouTube-Client-Name").orEmpty() to req.header("Authorization")
                    val buf = okio.Buffer()
                    req.body?.writeTo(buf)
                    capturedBodies += buf.readUtf8()
                    val body = """{"responseContext":{"visitorData":"VISITOR_NEW"},"playabilityStatus":{"status":"OK"},"videoDetails":{"videoId":"vid123","title":"Demo","author":"Chan","lengthSeconds":"120"}}"""
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                },
            )
            .build()

        val sessionState = InnerTubeSessionState(initialVisitorData = "VISITOR_INIT")
        val poProvider = WebPoTokenProvider(sessionState = sessionState, clockEpochSec = { 100L })
        poProvider.seedPoToken(poToken = "PO_TOKEN_ABC", visitorData = "VISITOR_INIT", ttlSec = 3600L)

        val client = InnerTubeClient(
            httpClient = mockHttp,
            accessTokenProvider = { "ya29.secret-token" },
            sessionState = sessionState,
            poTokenProvider = poProvider,
        )

        client.browse("FEsubscriptions")
        assertEquals("7", capturedHeaders.first().first) // TVHTML5 client header id
        assertEquals("Bearer ya29.secret-token", capturedHeaders.first().second)
        assertTrue(capturedBodies.first().contains("VISITOR_INIT"))
        assertEquals("VISITOR_NEW", sessionState.current().visitorData)

        client.player("vid123", profileOrder = listOf("WEB"))
        assertTrue(capturedBodies.any { it.contains("PO_TOKEN_ABC") && it.contains("serviceIntegrityDimensions") })
    }

    @Test
    fun innerTubeParsersKeepSignatureCipherBuildDashMpdAndParseStoryboard() {
        val playerJson = JSONObject()
            .put("videoDetails", JSONObject().put("videoId", "dash01").put("title", "Dash Test").put("author", "Maker").put("lengthSeconds", "180"))
            .put(
                "storyboards",
                JSONObject().put(
                    "playerStoryboardSpecRenderer",
                    JSONObject().put("spec", "https://i.ytimg.com/sb/dash01/storyboard3_L\$L/\$N.jpg|48#27#100#10#10#0#default#rs1|160#90#90#5#5#2000#M\$M#rs2"),
                ),
            )
            .put(
                "streamingData",
                JSONObject().put(
                    "adaptiveFormats",
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("itag", 248)
                                .put("signatureCipher", "sp=sig&s=xyz&url=https%3A%2F%2Fexample.test%2Fv1080")
                                .put("mimeType", """video/webm; codecs="vp9"""")
                                .put("width", 1920)
                                .put("height", 1080)
                                .put("fps", 30)
                                .put("bitrate", 3_000_000L)
                                .put("initRange", JSONObject().put("start", "0").put("end", "700"))
                                .put("indexRange", JSONObject().put("start", "701").put("end", "1200")),
                        )
                        .put(
                            JSONObject()
                                .put("itag", 251)
                                .put("url", "https://example.test/a_orig.webm")
                                .put("mimeType", """audio/webm; codecs="opus"""")
                                .put("bitrate", 160_000L)
                                .put("audioSampleRate", "48000")
                                .put("audioChannels", 2)
                                .put("audioTrack", JSONObject().put("id", "en.4").put("displayName", "English original").put("audioIsDefault", true)),
                        ),
                ),
            )
        val rawParsed = InnerTubeParsers.parsePlayerResponse(playerJson)
        assertNotNull(rawParsed)
        assertEquals(1, rawParsed!!.videoStreams.size)
        assertTrue(rawParsed.videoStreams.single().signatureCipher.contains("sp=sig"))
        assertNotNull(rawParsed.storyboardManifest)
        assertTrue(rawParsed.dashManifestXml.contains("<MPD"))

        val resolved = InnerTubeParsers.parsePlayerResponse(playerJson) { url, cipher ->
            if (cipher != null) "https://example.test/v1080?sig=SOLVED" else url
        }
        assertNotNull(resolved)
        assertEquals("https://example.test/v1080?sig=SOLVED", resolved!!.videoStreams.single().url)
        assertTrue(resolved.dashManifestXml.contains("https://example.test/v1080?sig=SOLVED"))
        assertTrue(resolved.dashManifestXml.contains("width=\"1920\""))
        assertTrue(resolved.dashManifestXml.contains("audio/webm"))
    }

    @Test
    fun authVaultMultiAccountSwitchRemoveAndFallback() {
        val vault = VideoAuthVault(store = InMemoryVideoKeyValueStore())
        val acct1 = VideoAuthSession(
            accessToken = "tok1", refreshToken = "ref1", expiresAtEpochSec = 9999999999L,
            accountId = "acct-1", accountEmail = "one@example.com",
        )
        val acct2 = VideoAuthSession(
            accessToken = "tok2", refreshToken = "ref2", expiresAtEpochSec = 9999999999L,
            accountId = "acct-2", accountEmail = "two@example.com",
        )
        vault.saveSession(acct1)
        vault.saveSession(acct2)
        assertEquals(2, vault.listAccounts().size)
        assertEquals("acct-2", vault.activeAccountId())
        assertEquals("tok2", vault.currentSession()?.accessToken)

        assertEquals("tok1", vault.switchAccount("acct-1")?.accessToken)
        assertEquals("acct-1", vault.activeAccountId())

        assertTrue(vault.removeAccount("acct-1"))
        assertEquals(1, vault.listAccounts().size)
        assertEquals("acct-2", vault.activeAccountId())
        assertFalse(vault.removeAccount("does-not-exist"))
    }

    @Test
    fun videoExtractorRouterSupportsDualCasingRoutesAndHelpers() = runTest {
        val requestedUrls = mutableListOf<String>()
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val url = chain.request().url.toString()
                    requestedUrls += url
                    val json = when {
                        url.contains("/api/v1/video/playback/") -> Response.Builder()
                            .request(chain.request()).protocol(Protocol.HTTP_1_1).code(404).message("Not Found")
                            .body("{}".toResponseBody("application/json".toMediaType())).build()
                        url.contains("/api/v1/video/resolve?id=") -> Response.Builder()
                            .request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                            .body(
                                """{"video_id":"abc","title":"Sidecar Title","channel_name":"HubChan","duration_sec":95,"video_streams":[{"itag":248,"url":"https://hub/v.webm","mime_type":"video/webm","width":1920,"height":1080,"bitrate":2500000,"video_only":true}],"audio_tracks":[{"id":"en","language_code":"en","url":"https://hub/a.webm","mime_type":"audio/webm","bitrate":128000,"is_original":true}]}"""
                                    .toResponseBody("application/json".toMediaType()),
                            ).build()
                        url.contains("/api/v1/video/feed?") -> Response.Builder()
                            .request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                            .body(
                                """{"items":[{"video_id":"f1","title":"Sub Video","channel_name":"Creator","duration_sec":60,"is_short":false}],"next_continuation":"next1"}"""
                                    .toResponseBody("application/json".toMediaType()),
                            ).build()
                        else -> Response.Builder()
                            .request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                            .body(
                                """{"comments":[{"comment_id":"c1","author_name":"Bob","content":"Nice!","like_count_text":"5","reply_count":1,"is_creator":true}],"next_continuation":"cnext"}"""
                                    .toResponseBody("application/json".toMediaType()),
                            ).build()
                    }
                    json
                },
            ).build()

        val router = VideoExtractorRouter(
            httpClient = mockHttp,
            mediaHubUrlProvider = { "https://hub.example.test" },
            mediaHubTokenProvider = { "tok" },
        )
        assertEquals("https://hub.example.test/api/v1/video/proxy?url=https%3A%2F%2Fcdn.test%2F1", router.buildProxyUrl("https://cdn.test/1"))
        assertEquals("https://hub.example.test/api/v1/video/manifest/abc.mpd", router.buildManifestUrl("abc"))

        val serverOnly = VideoSettingsConfig(
            backendMode = VideoBackendMode.SERVER_ONLY,
            sponsorBlockEnabled = false,
            deArrowEnabled = false,
            rydEnabled = false,
        )
        val (feed, nextFeed) = router.resolveFeed("FEsubscriptions", settings = serverOnly)
        assertEquals(listOf("f1"), feed.map { it.id })
        assertEquals("next1", nextFeed)
        assertTrue(requestedUrls.any { it.contains("browse_id=FEsubscriptions") && it.contains("kind=subscriptions") })

        val bundle = router.resolvePlayback("abc", settings = serverOnly)
        assertNotNull(bundle)
        assertEquals("Sidecar Title", bundle!!.title)
        assertEquals("HubChan", bundle.channelName)
        assertTrue(bundle.dashManifestXml.contains("<MPD"))
        assertTrue(requestedUrls.any { it.contains("/api/v1/video/playback/abc") })
        assertTrue(requestedUrls.any { it.contains("/api/v1/video/resolve?id=abc") })

        val (comments, cNext) = router.fetchComments("abc", "c0", settings = serverOnly)
        assertEquals(1, comments.size)
        assertTrue(comments.single().isCreator)
        assertEquals("cnext", cNext)
    }
}
