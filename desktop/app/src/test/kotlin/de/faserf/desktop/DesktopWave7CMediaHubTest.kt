// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import com.sun.jna.Pointer
import com.sun.net.httpserver.HttpServer
import de.faserf.desktop.audio.DesktopDspScenes
import de.faserf.desktop.state.DesktopMiniBarTrack
import de.faserf.desktop.state.DesktopMusicController
import de.faserf.desktop.state.DesktopMusicProApi
import de.faserf.desktop.state.DesktopVideoController
import de.faserf.desktop.state.DesktopVideoItem
import de.faserf.desktop.state.DesktopVideoParsers
import de.faserf.desktop.state.DesktopVideoSettings
import de.faserf.desktop.ui.resolvePlayerOverlayAction
import de.faserf.desktop.windows.SmtcMetadata
import de.faserf.desktop.windows.SmtcPlaybackStatus
import de.faserf.desktop.windows.WindowsSmtcBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList

class DesktopWave7CMediaHubTest {

    @Test
    fun `DesktopVideoController enforces Wave 2A resolve, feed, PUT library, and auth sync contracts`() = runBlocking {
        val requests = CopyOnWriteArrayList<Pair<String, String>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/video/") { ex ->
            val pathWithQuery = ex.requestURI.rawPath + (ex.requestURI.rawQuery?.let { "?$it" }.orEmpty())
            val reqBody = ex.requestBody.readBytes().toString(StandardCharsets.UTF_8)
            requests += ex.requestMethod to "$pathWithQuery|$reqBody"
            val resp = when {
                ex.requestURI.path.endsWith("/resolve") -> JSONObject()
                    .put("resolved", true)
                    .put("video_id", "abc123XYZ00")
                    .put("stream_url", "https://cdn.example.invalid/video.mp4")
                    .put("title", "Test Video")
                    .put("audio_tracks", JSONArray().put(JSONObject().put("url", "https://cdn.example.invalid/audio.m4a").put("language", "en").put("is_original", true)))
                    .toString()
                ex.requestURI.path.endsWith("/auth/sync") -> JSONObject()
                    .put("ok", true)
                    .put("signed_in", false)
                    .put("user_code", "ABCD-1234")
                    .put("verification_url", "https://www.google.com/device")
                    .put("message", "Enter code ABCD-1234")
                    .toString()
                else -> JSONObject().put("ok", true).put("items", JSONArray()).toString()
            }
            val bytes = resp.toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        val tempDir = Files.createTempDirectory("shl-vid-test-")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            var playedAudioUrl: String? = null
            var playedVideoUrl: String? = null
            val ctl = DesktopVideoController(
                http = OkHttpClient(),
                scope = scope,
                baseUrlProvider = { base },
                tokenProvider = { "tok" },
                onPlayResolved = { _, stream, _, _, _, _, _, _, _, audioUrl, _, _ ->
                    playedVideoUrl = stream
                    playedAudioUrl = audioUrl
                },
                onSeekSeconds = {},
                onToast = {},
                dataDir = tempDir,
            )

            assertEquals("for_you", DesktopVideoController.normalizeFeedKind("recommended"))
            assertEquals("subscriptions", DesktopVideoController.normalizeFeedKind("FEsubscriptions"))
            assertEquals(1080, DesktopVideoController.qualityToMaxHeight("1080p", true))
            val resolveUrl = DesktopVideoController.buildResolveUrl(base, "abc123XYZ00", DesktopVideoSettings(preferredQuality = "1440p", preferredCodec = "av1", forceOriginalAudio = true))
            assertTrue(resolveUrl.contains("max_height=1440"))
            assertTrue(resolveUrl.contains("codec=av1"))
            assertTrue(resolveUrl.contains("original_audio=true"))

            val item = DesktopVideoItem("abc123XYZ00", "abc123XYZ00", "Test Video")
            ctl.loadFeed("for_you")
            ctl.toggleWatchLater(item)
            ctl.triggerAuthAction("start")
            ctl.playItem(item)
            delay(600L)

            assertEquals("https://cdn.example.invalid/video.mp4", playedVideoUrl)
            assertEquals("https://cdn.example.invalid/audio.m4a", playedAudioUrl)
            assertTrue(requests.any { it.first == "GET" && it.second.contains("/api/v1/video/feed?kind=for_you") })
            assertTrue(requests.any { it.first == "PUT" && it.second.contains("/api/v1/video/library") })
            assertTrue(requests.any { it.first == "POST" && it.second.contains("/api/v1/video/auth/sync") && it.second.contains("\"action\":\"start\"") })
            assertEquals("ABCD-1234", ctl.state.value.authStatus.userCode)
        } finally {
            scope.cancel()
            server.stop(0)
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `DesktopMpvHost observes properties, loads dual adaptive audio-files, and parses tracks and chapters`() {
        val observed = mutableListOf<String>()
        val props = linkedMapOf<String, String>()
        val opts = linkedMapOf<String, String>()
        val fake = object : LibMpvApi {
            private val h = Pointer.createConstant(42L)
            override fun mpv_create(): Pointer = h
            override fun mpv_initialize(ctx: Pointer): Int = 0
            override fun mpv_terminate_destroy(ctx: Pointer) {}
            override fun mpv_command(ctx: Pointer, args: Array<String?>): Int = 0
            override fun mpv_command_async(ctx: Pointer, replyUserdata: Long, args: Array<String?>): Int = 0
            override fun mpv_set_option_string(ctx: Pointer, name: String, data: String): Int { opts[name] = data; return 0 }
            override fun mpv_set_property_string(ctx: Pointer, name: String, data: String): Int { props[name] = data; return 0 }
            override fun mpv_get_property_string(ctx: Pointer, name: String): Pointer? = null
            override fun mpv_observe_property(ctx: Pointer, replyUserdata: Long, name: String, format: Int): Int { observed += name; return 0 }
            override fun mpv_wait_event(ctx: Pointer, timeout: Double): Pointer? = null
            override fun mpv_wakeup(ctx: Pointer) {}
            override fun mpv_free(data: Pointer) {}
            override fun mpv_error_string(error: Int): String = "ok"
        }

        val host = DesktopMpvHost { fake }
        host.initialize(hwnd = 7777L)
        assertEquals("7777", opts["wid"])
        assertTrue(listOf("time-pos", "duration", "pause", "track-list", "chapter-list", "eof-reached").all { it in observed })

        host.loadMedia("https://video.invalid/v.mp4", startSeconds = 12.0, audioUrl = "https://audio.invalid/a.m4a")
        assertEquals("https://audio.invalid/a.m4a", props["audio-files"])

        val applied = host.applyMpvConf("hwdec=d3d11va\nrun /bin/sh\ninterpolation=yes")
        assertEquals(2, applied)
        assertEquals("d3d11va", props["hwdec"])
        assertEquals("yes", props["interpolation"])

        val tracks = DesktopMpvHost.parseTrackListJson("""[{"id":1,"type":"audio","lang":"de","codec":"aac","selected":true},{"id":2,"type":"sub","title":"English","lang":"en"}]""")
        assertEquals(2, tracks.size)
        assertEquals("audio", tracks[0].type)
        assertEquals("English · EN", tracks[1].displayLabel)

        val chapters = DesktopMpvHost.parseChapterListJson("""[{"title":"Intro","time":0.0},{"title":"Main","time":95.5}]""")
        assertEquals(2, chapters.size)
        assertEquals(95.5, chapters[1].timeSeconds, 0.01)
        host.close()
    }

    @Test
    fun `DesktopMusicController drives engine callbacks, 24 FX scenes, crossfade, local scan, and outbox sync`() = runBlocking {
        assertEquals(24, DesktopDspScenes.ALL.size)
        var playedId = ""
        var pausedState = false
        var lastMpvAf = ""
        var switchedVideoId = ""
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/sync/outbox") { ex ->
            val body = JSONObject(ex.requestBody.readBytes().toString(StandardCharsets.UTF_8))
            val ops = body.optJSONArray("ops") ?: JSONArray()
            val accepted = JSONArray()
            for (i in 0 until ops.length()) accepted.put(ops.getJSONObject(i).getString("id"))
            val resp = JSONObject().put("accepted", accepted).toString().toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.start()
        val tempDir = Files.createTempDirectory("shl-music-local-")
        try {
            Files.writeString(tempDir.resolve("Daft Punk - Voyager.flac"), "fake")
            val ctl = DesktopMusicController(
                onPlayAudio = { trk, _ -> playedId = trk.id },
                onSetPaused = { pausedState = it },
                onApplyMpvProps = { p -> lastMpvAf = p["af"].orEmpty() },
                onSwitchToVideo = { trk, _ -> switchedVideoId = trk.videoId.orEmpty() },
                proApi = DesktopMusicProApi(),
            )
            val t1 = DesktopMiniBarTrack("m1", "Song One", "Artist 1", album = "A", durationSec = 100.0, videoId = "ytVid1")
            val t2 = DesktopMiniBarTrack("m2", "Song Two", "Artist 2", album = "B", durationSec = 120.0)
            ctl.playTrack(t1, listOf(t1, t2))
            assertEquals("m1", playedId)

            ctl.togglePlayPause()
            assertTrue(pausedState)
            ctl.togglePlayPause()
            assertFalse(pausedState)

            ctl.applyFxScene("club")
            assertTrue(lastMpvAf.contains("equalizer="))
            assertTrue(lastMpvAf.contains("aecho="))
            assertTrue(lastMpvAf.contains("acompressor="))

            ctl.tickPlayback(positionSec = 98.0, durationSec = 100.0)
            assertTrue(ctl.state.value.isCrossfading)

            ctl.switchCurrentToVideo()
            assertEquals("ytVid1", switchedVideoId)

            val scanned = ctl.scanLocalFolder(tempDir)
            assertEquals(1, scanned.size)
            assertEquals("Daft Punk", scanned.first().artist)
            assertEquals("Voyager", scanned.first().title)

            ctl.toggleLike("m1")
            val flushed = ctl.flushOutbox("http://127.0.0.1:${server.address.port}")
            assertTrue(flushed >= 2)
            assertTrue(ctl.state.value.pendingOutbox.isEmpty())
        } finally {
            server.stop(0)
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `DesktopPlayerOverlay hotkeys, SMTC bridge, and Discord RPC payloads format accurately`() {
        assertEquals("seekBack10", resolvePlayerOverlayAction("J"))
        assertEquals("playPause", resolvePlayerOverlayAction("K"))
        assertEquals("seekForward10", resolvePlayerOverlayAction("L"))
        assertEquals("playPause", resolvePlayerOverlayAction("SPACE"))
        assertEquals("frameBack", resolvePlayerOverlayAction("COMMA"))
        assertEquals("frameForward", resolvePlayerOverlayAction("PERIOD"))
        assertEquals("speedDown", resolvePlayerOverlayAction("LEFT_BRACKET"))
        assertEquals("speedUp", resolvePlayerOverlayAction("RIGHT_BRACKET"))
        assertEquals("cycleSubtitles", resolvePlayerOverlayAction("S"))
        assertEquals("toggleFullscreen", resolvePlayerOverlayAction("F"))
        assertEquals("toggleMute", resolvePlayerOverlayAction("M"))
        assertEquals("togglePip", resolvePlayerOverlayAction("P"))
        assertEquals("toggleAudioVideo", resolvePlayerOverlayAction("V"))

        var nextCalled = false
        val smtc = WindowsSmtcBridge(onNext = { nextCalled = true }, isWindows = false)
        smtc.publish(SmtcMetadata(title = "Dune", artist = "Cinema", status = SmtcPlaybackStatus.PLAYING))
        assertEquals(SmtcPlaybackStatus.PLAYING, smtc.metadata.value.status)
        assertTrue(smtc.handleCommand("next"))
        assertTrue(nextCalled)

        val payload = DesktopDiscordRpc.buildSetActivityPayload(
            activity = DiscordPresenceActivity(
                kind = DiscordPresenceKind.CINEMA,
                title = "Interstellar",
                subtitle = "Home Server",
                paused = false,
                positionSeconds = 120.0,
                durationSeconds = 10_000.0,
            ),
            pid = 4242L,
            nowEpochSec = 1_700_000_000L,
            nonce = "n-1",
        )
        assertEquals("SET_ACTIVITY", payload.getString("cmd"))
        val act = payload.getJSONObject("args").getJSONObject("activity")
        assertEquals("Interstellar", act.getString("details"))
        assertTrue(act.getString("state").contains("Home Server"))
        val ts = act.getJSONObject("timestamps")
        assertEquals(1_699_999_880L, ts.getLong("start"))
        assertEquals(1_700_009_880L, ts.getLong("end"))

        val frame = DesktopDiscordRpc.encodeFrame(DesktopDiscordRpc.OP_FRAME, payload)
        val bb = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(DesktopDiscordRpc.OP_FRAME, bb.int)
        assertEquals(frame.size - 8, bb.int)

        val parsed = DesktopVideoParsers.parseResolve(
            JSONObject().put("resolved", true).put("stream_url", "https://v.invalid/a.mp4"),
            DesktopVideoItem("v1", "v1", "Fallback"),
        )
        assertNotNull(parsed)
        assertTrue(parsed.resolved)
    }
}
