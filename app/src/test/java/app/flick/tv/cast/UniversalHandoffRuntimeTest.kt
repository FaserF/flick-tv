// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import app.flick.tv.EcosystemOverlay
import de.faserf.cast.continuity.NfcHandoffRequest
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.model.CastItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UniversalHandoffRuntimeTest {
    @Test fun castLoadDispatcherClassifiesAllCastItemsAndVirtualApps() {
        val items: List<CastItem> = listOf(
            CastItem.Video(itemId = "m1", startMs = 12_000L, audioStreamIndex = 1, subtitleStreamIndex = 2),
            CastItem.LiveTv(channelId = "ch1"),
            CastItem.MusicQueue(trackIds = listOf("t1"), startIndex = 0),
            CastItem.YouTubeVideo(videoId = "dQw4w9WgXcQ"),
            CastItem.CameraStream(entityId = "camera.front", streamUrl = "https://example.invalid/cam.m3u8"),
            CastItem.VirtualApp(appId = "hermes", stateJson = """{"draft":"hi"}"""),
            CastItem.WebUrl(url = "https://example.invalid"),
            CastItem.ClipboardFile(kind = "text", text = "hello"),
            CastItem.ScreenMirror(wsUrl = "ws://127.0.0.1:8090/ws/cast"),
            CastItem.TogetherJoin(roomId = "room1", mediaKind = "video", itemId = "m1"),
            CastItem.VoiceCallTransfer(callId = "c1", mode = "audio"),
        )
        assertEquals("video", CastLoadDispatcher.classifyItem(items[0]))
        assertEquals("live_tv", CastLoadDispatcher.classifyItem(items[1]))
        assertEquals("music_queue", CastLoadDispatcher.classifyItem(items[2]))
        assertEquals("youtube_video", CastLoadDispatcher.classifyItem(items[3]))
        assertEquals("camera_stream", CastLoadDispatcher.classifyItem(items[4]))
        assertEquals("virtual_app:HermesAgent", CastLoadDispatcher.classifyItem(items[5]))
        assertEquals("web_url", CastLoadDispatcher.classifyItem(items[6]))
        assertEquals("clipboard_file", CastLoadDispatcher.classifyItem(items[7]))
        assertEquals("screen_mirror", CastLoadDispatcher.classifyItem(items[8]))
        assertEquals("together_join", CastLoadDispatcher.classifyItem(items[9]))
        assertEquals("voice_call_transfer", CastLoadDispatcher.classifyItem(items[10]))

        val agents = CastLoadDispatcher.resolveVirtualAppOverlay(
            CastItem.VirtualApp(appId = "agents", stateJson = """{"entryId":"e1","sessionId":"s2"}"""),
        ) as EcosystemOverlay.Agents
        assertEquals("e1", agents.entryId)
        assertEquals("s2", agents.sessionId)

        val msg = CastLoadDispatcher.resolveVirtualAppOverlay(
            CastItem.VirtualApp(appId = "messaging_hub", stateJson = """{"threadId":"th9"}"""),
        ) as EcosystemOverlay.MessagingHub
        assertEquals("th9", msg.initialThreadId)

        val home = CastLoadDispatcher.resolveVirtualAppOverlay(
            CastItem.VirtualApp(appId = "google_home", stateJson = """{"focusId":"cam1","kind":"device"}"""),
        ) as EcosystemOverlay.GoogleHome
        assertEquals("cam1", home.initialFocusId)
        assertEquals("device", home.initialKind)

        val store = CastLoadDispatcher.resolveVirtualAppOverlay(
            CastItem.VirtualApp(appId = "store", stateJson = """{"initialTab":"apps","initialAppId":"foo"}"""),
        ) as EcosystemOverlay.StoreAndPlugins
        assertEquals("apps", store.initialTab)
        assertEquals("foo", store.initialAppId)

        assertEquals(EcosystemOverlay.StreamingHub, CastLoadDispatcher.resolveVirtualAppOverlay(CastItem.VirtualApp("streaming_hub")))
        assertEquals(EcosystemOverlay.DbfDepartures, CastLoadDispatcher.resolveVirtualAppOverlay(CastItem.VirtualApp("dbf")))
        assertEquals(EcosystemOverlay.PrivateDns, CastLoadDispatcher.resolveVirtualAppOverlay(CastItem.VirtualApp("private_dns")))
        assertEquals(EcosystemOverlay.IntegrationsHub, CastLoadDispatcher.resolveVirtualAppOverlay(CastItem.VirtualApp("integrations")))
        assertEquals(EcosystemOverlay.TvRemote, CastLoadDispatcher.resolveVirtualAppOverlay(CastItem.VirtualApp("tv_remote")))
    }

    @Test fun handoffShareParserHandlesYouTubeSpotifyUrlTextAndFile() {
        val ytWatch = HandoffShareParser.parseSharedText("Watch https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=30")
        assertEquals(HandoffContentKind.VIDEO_YOUTUBE, ytWatch.kind)
        assertEquals("dQw4w9WgXcQ", ytWatch.videoId)

        val ytShort = HandoffShareParser.parseSharedText("https://youtu.be/abc123DEF45")
        assertEquals(HandoffContentKind.VIDEO_YOUTUBE, ytShort.kind)
        assertEquals("abc123DEF45", ytShort.videoId)

        val spotify = HandoffShareParser.parseSharedText("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC")
        assertEquals(HandoffContentKind.MUSIC_AUDIO, spotify.kind)
        assertEquals("spotify", spotify.provider)
        assertEquals("4uLU6hMCjMI75M1A2tKUQC", spotify.itemId)

        val web = HandoffShareParser.parseSharedText("https://example.org/article", "Cool article")
        assertEquals(HandoffContentKind.WEB_URL, web.kind)
        assertEquals("Cool article", web.title)
        assertEquals("https://example.org/article", web.webUrl)

        val plain = HandoffShareParser.parseSharedText("Meeting notes for tomorrow")
        assertEquals(HandoffContentKind.CLIPBOARD_TEXT, plain.kind)
        assertEquals("Meeting notes for tomorrow", plain.clipboardText)

        val drop = HandoffShareParser.parseFilePayload("photo.jpg", "image/jpeg", "http://localhost/drop/1")
        assertEquals(HandoffContentKind.SHARED_FILE, drop.kind)
        assertEquals("photo.jpg", drop.fileName)
        assertEquals("http://localhost/drop/1", drop.fileTransferUrl)
    }

    @Test fun universalClipboardPrivacyFilterBlocksSecretsSensitiveAndKidsMode() {
        assertTrue(UniversalClipboardService.evaluateForSync("Hello living room").allowed)
        assertFalse(UniversalClipboardService.evaluateForSync("sk-1234567890abcdef123456").allowed)
        assertFalse(UniversalClipboardService.evaluateForSync("password=supersecret").allowed)
        assertFalse(UniversalClipboardService.evaluateForSync("Your OTP code is 482910").allowed)
        assertFalse(UniversalClipboardService.evaluateForSync("safe text", isSensitive = true).allowed)
        assertFalse(UniversalClipboardService.evaluateForSync("safe text", kidsMode = true).allowed)
        assertFalse(UniversalClipboardService.evaluateForSync("safe text", syncEnabled = false).allowed)
    }

    @Test fun nfcHandoffManagerBuildsUriAndResolvesToggleLogic() {
        val uri = NfcHandoffManager.buildUri("tv-living", "Living Room", "toggle")
        assertTrue(uri.startsWith("faserf-handoff://tap?"))
        assertTrue(uri.contains("target=tv-living"))
        assertTrue(uri.contains("mode=toggle"))

        assertEquals(NfcToggleAction.PUSH, NfcHandoffManager.resolveAction(NfcHandoffRequest("tv1", mode = "toggle"), false))
        assertEquals(NfcToggleAction.PULL, NfcHandoffManager.resolveAction(NfcHandoffRequest("tv1", mode = "toggle"), true))
        assertEquals(NfcToggleAction.PUSH, NfcHandoffManager.resolveAction(NfcHandoffRequest("tv1", mode = "push"), true))
        assertEquals(NfcToggleAction.PULL, NfcHandoffManager.resolveAction(NfcHandoffRequest("tv1", mode = "pull"), false))
    }

    @Test fun androidOsHandoffBridgeFallsBackCleanlyBelowApi36() {
        var calls = 0
        val invoker = object : AndroidOsHandoffBridge.ReflectInvoker {
            override fun setEnabled(activity: Any, enabled: Boolean): Boolean {
                calls++
                return true
            }

            override fun publishActivityData(activity: Any, appId: String, title: String, extrasJson: String?): Boolean {
                calls++
                return true
            }
        }
        assertFalse(AndroidOsHandoffBridge.isSupported(34))
        assertFalse(AndroidOsHandoffBridge.isSupported(35))
        assertFalse(AndroidOsHandoffBridge.tryEnableAny(Any(), true, sdkInt = 35, invoker = invoker))
        assertEquals(0, calls)

        assertTrue(AndroidOsHandoffBridge.isSupported(36))
        assertTrue(AndroidOsHandoffBridge.tryEnableAny(Any(), true, sdkInt = 36, invoker = invoker))
        assertEquals(1, calls)
    }

    @Test fun serverHandoffJsonParserHandlesAllNineWsEvents() {
        assertTrue(ServerHandoffJsonParser.parseWsEvent("""{"type":"handoff","data":{"title":"Song"}}""") is ServerHandoffEvent.HandoffReceived)
        assertTrue(ServerHandoffJsonParser.parseWsEvent("""{"type":"handoff_approval_required","data":{"handoff_id":"h1","title":"Vid"}}""") is ServerHandoffEvent.ApprovalRequired)
        assertTrue(ServerHandoffJsonParser.parseWsEvent("""{"type":"handoff_ack","data":{"handoff_id":"h1","ok":true}}""") is ServerHandoffEvent.HandoffAck)
        assertTrue(ServerHandoffJsonParser.parseWsEvent("""{"type":"pull_request","data":{"requester_device_id":"p1"}}""") is ServerHandoffEvent.PullRequest)
        assertTrue(ServerHandoffJsonParser.parseWsEvent("""{"type":"activity_snapshot","data":{"activities":[]}}""") is ServerHandoffEvent.ActivitySnapshot)
        assertTrue(ServerHandoffJsonParser.parseWsEvent("""{"type":"live_activities","data":{"activities":[]}}""") is ServerHandoffEvent.LiveActivitiesUpdated)
        assertTrue(ServerHandoffJsonParser.parseWsEvent("""{"type":"clipboard_sync","data":{"entry_id":"c1","text":"hi"}}""") is ServerHandoffEvent.ClipboardSynced)
        assertTrue(ServerHandoffJsonParser.parseWsEvent("""{"type":"proximity_suggestion","data":{"room":"Bedroom","target_id":"tv2"}}""") is ServerHandoffEvent.ProximitySuggested)
        assertTrue(ServerHandoffJsonParser.parseWsEvent("""{"type":"together_sync","data":{"room_id":"r1","media_kind":"video","item_id":"m1"}}""") is ServerHandoffEvent.TogetherSynced)
        assertNull(ServerHandoffJsonParser.parseWsEvent("""{"type":"unknown_event"}"""))
        assertNotNull(ServerHandoffJsonParser.parseWsEvent("""{"type":"handoff","data":{}}"""))
    }
}
