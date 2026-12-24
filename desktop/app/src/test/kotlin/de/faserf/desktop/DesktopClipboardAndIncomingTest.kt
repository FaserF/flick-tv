package de.faserf.desktop

import com.sun.net.httpserver.HttpServer
import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastEvent
import de.faserf.cast.model.CastItem
import de.faserf.cast.model.CastServerAccess
import de.faserf.cast.model.CastServerKind
import de.faserf.desktop.phonelink.DesktopClipboardSync
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.state.DesktopSettingsStore
import de.faserf.desktop.state.exportTransferStateJson
import de.faserf.desktop.state.handleIncomingCastCommandFull
import de.faserf.desktop.state.parseTracksMetaJson
import de.faserf.desktop.state.resolveDesktopRouteForVirtualApp
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopClipboardAndIncomingTest {
    private val sampleAccess = CastServerAccess(
        kind = CastServerKind.JELLYFIN,
        serverId = "srv-1",
        name = "Test Phone",
        baseUrls = listOf("http://192.168.178.20:8096"),
        token = "demo-tok",
        userId = "u1",
        userName = "User",
        deviceId = "phone-1",
    )

    @Test
    fun clipboardSyncEnforcesPrivacyFilterAnd20ItemHistory() {
        val synced = mutableListOf<String>()
        val blocked = mutableListOf<String>()
        val sync = DesktopClipboardSync(
            onLocalTextChanged = { synced.add(it) },
            onBlockedByPrivacy = { blocked.add(it.reason.orEmpty()) },
        )

        assertFalse(sync.applyRemoteText("sk-1234567890abcdef1234567890"))
        assertFalse(sync.applyRemoteText("Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxIn0.abc"))
        assertFalse(sync.applyRemoteText("password=SuperSecretValue123!"))
        assertFalse(sync.applyRemoteText("Your verification code is 482910"))
        assertTrue(blocked.size >= 4)
        assertTrue(sync.history.value.isEmpty())

        for (i in 1..25) {
            assertTrue(sync.applyRemoteText("Clipboard note #$i", sourceDevice = if (i == 25) "pixel" else "tv"))
        }
        assertEquals(20, sync.history.value.size)
        assertEquals("Clipboard note #25", sync.history.value.first().text)
        assertEquals(1, sync.searchHistory("pixel").size)
        assertEquals(1, sync.searchHistory("note #12").size)

        sync.close()
    }

    @Test
    fun clipboardSyncUploadsDropFileMultipart() = runTest {
        var contentType = ""
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/handoff/file") { ex ->
            contentType = ex.requestHeaders.getFirst("Content-Type").orEmpty()
            ex.requestBody.readBytes()
            val base = "http://127.0.0.1:${server.address.port}"
            val out = """{"ok":true,"token":"abc","file_name":"hello.txt","size_bytes":5,"download_url":"$base/api/v1/handoff/file/abc"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.start()
        val tmpFile = Files.createTempFile("faserf-drop", ".txt").toFile()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            tmpFile.writeText("hello")
            val sync = DesktopClipboardSync(onLocalTextChanged = {}, httpClient = OkHttpClient())
            val res = sync.uploadDropFile(base, "tok", tmpFile, "desktop-1", listOf("phone-1"))
            assertTrue(res.ok)
            assertEquals("hello.txt", res.fileName)
            assertTrue(res.downloadUrl.endsWith("/api/v1/handoff/file/abc"))
            assertTrue(contentType.startsWith("multipart/form-data"))
            sync.close()
        } finally {
            tmpFile.delete()
            server.stop(0)
        }
    }

    @Test
    fun incomingMusicQueueHydratesAndStartsPlayback() = runTest {
        val tmpDir = Files.createTempDirectory("desktop-ctrl-music")
        val controller = DesktopAppController(settingsStore = DesktopSettingsStore(tmpDir))
        try {
            val meta = """
                [
                  {"id":"t1","title":"Song One","artist":"Artist A","duration_ms":180000,"provider":"spotify","stream_url":"http://127.0.0.1/t1.mp3"},
                  {"id":"t2","title":"Song Two","artist":"Artist B","duration_ms":200000,"provider":"spotify","stream_url":"http://127.0.0.1/t2.mp3"}
                ]
            """.trimIndent()
            assertEquals(2, parseTracksMetaJson(meta).size)

            val ack = controller.handleIncomingCastCommandFull(
                CastCommand.Load(
                    access = sampleAccess,
                    item = CastItem.MusicQueue(
                        trackIds = listOf("t1", "t2"),
                        startIndex = 1,
                        startMs = 45_000L,
                        title = "Roadtrip",
                        provider = "spotify",
                        tracksMetaJson = meta,
                    ),
                ),
            ) as? CastEvent.LoadAck

            assertNotNull(ack)
            assertTrue(ack.ok)
            val s = controller.state.value
            assertEquals(DesktopRoute.MUSIC, s.route)
            assertEquals("t2", s.activeTrack?.id)
            assertEquals(2, s.musicQueue.size)
            assertNotNull(s.playback)
            assertEquals(45.0, s.playback?.positionSeconds)
        } finally {
            controller.close()
            tmpDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun incomingVideoVirtualAppClipboardFileAndTransferOut() = runTest {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/drop/sample.txt") { ex ->
            val out = "file-content-123".toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.start()
        val tmpDir = Files.createTempDirectory("desktop-ctrl-misc")
        val dlDir = tmpDir.resolve("Downloads")
        val controller = DesktopAppController(settingsStore = DesktopSettingsStore(tmpDir))
        try {
            val videoAck = controller.handleIncomingCastCommandFull(
                CastCommand.Load(
                    access = sampleAccess,
                    item = CastItem.Video(itemId = "m42", startMs = 10_000L, audioStreamIndex = 2, subtitleStreamIndex = 3, title = "Sci-Fi Movie"),
                ),
            ) as? CastEvent.LoadAck
            assertTrue(videoAck?.ok == true)
            assertEquals("Sci-Fi Movie", controller.state.value.playback?.title)
            assertEquals(10.0, controller.state.value.playback?.positionSeconds)

            val transfer = controller.handleIncomingCastCommandFull(
                CastCommand.RequestTransferOut("phone-1", "Pixel"),
            ) as? CastEvent.TransferState
            assertNotNull(transfer)
            assertTrue(transfer.payloadJson.contains("Sci-Fi Movie"))
            assertTrue(controller.exportTransferStateJson().contains("Sci-Fi Movie"))

            assertEquals(DesktopRoute.HERMES_CHAT, resolveDesktopRouteForVirtualApp("hermes_chat", null))
            val appAck = controller.handleIncomingCastCommandFull(
                CastCommand.Load(
                    access = sampleAccess,
                    item = CastItem.VirtualApp(appId = "hermes_chat", route = "hermes_chat", title = "Hermes", stateJson = """{"conversationId":"conv-99"}"""),
                ),
            ) as? CastEvent.LoadAck
            assertTrue(appAck?.ok == true)
            assertEquals(DesktopRoute.HERMES_CHAT, controller.state.value.route)
            assertEquals("""{"conversationId":"conv-99"}""", controller.state.value.virtualAppStateJson)
            assertNotNull(controller.universalHandoff.virtualAppSyncBanner.value)

            val blockedAck = controller.handleIncomingCastCommandFull(
                CastCommand.Load(access = sampleAccess, item = CastItem.ClipboardFile(kind = "text", text = "sk-secretsecretsecretsecret")),
            ) as? CastEvent.LoadAck
            assertFalse(blockedAck?.ok == true)

            val fileUrl = "http://127.0.0.1:${server.address.port}/drop/sample.txt"
            val fileAck = controller.handleIncomingCastCommandFull(
                CastCommand.Load(access = sampleAccess, item = CastItem.ClipboardFile(kind = "file", fileName = "sample.txt", downloadUrl = fileUrl)),
                downloadsDir = dlDir,
            ) as? CastEvent.LoadAck
            assertTrue(fileAck?.ok == true)
            assertEquals("file-content-123", dlDir.resolve("sample.txt").toFile().readText())

            var openedUrl: String? = null
            val webAck = controller.handleIncomingCastCommandFull(
                CastCommand.Load(access = sampleAccess, item = CastItem.WebUrl(url = "https://example.org", title = "Docs", openExternally = true)),
                browserOpener = { openedUrl = it; true },
            ) as? CastEvent.LoadAck
            assertTrue(webAck?.ok == true)
            assertEquals("https://example.org", openedUrl)
            assertNull(controller.universalHandoff.pendingWanApproval.value)
        } finally {
            controller.close()
            server.stop(0)
            tmpDir.toFile().deleteRecursively()
        }
    }
}
