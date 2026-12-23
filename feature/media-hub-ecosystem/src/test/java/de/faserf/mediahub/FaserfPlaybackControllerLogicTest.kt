package de.faserf.mediahub

import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.MediaHubCatalogParser
import de.faserf.mediahub.controller.MediaHubHandoffClient
import de.faserf.mediahub.controller.PlaybackOutputMode
import de.faserf.mediahub.tv.VideoRouteTarget
import de.faserf.mediahub.tv.isDirectMediaUrl
import de.faserf.mediahub.tv.resolveVideoRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FaserfPlaybackControllerLogicTest {
    @Test
    fun repeatModeCyclesOffAllOneOff() {
        assertEquals("all", MediaHubCatalogParser.nextRepeatMode("off"))
        assertEquals("one", MediaHubCatalogParser.nextRepeatMode("all"))
        assertEquals("off", MediaHubCatalogParser.nextRepeatMode("one"))
    }

    @Test
    fun outputModeParsesWithSafeDefault() {
        assertEquals(PlaybackOutputMode.LOCAL_MEDIA3, PlaybackOutputMode.fromKey("local"))
        assertEquals(PlaybackOutputMode.SERVER_REMOTE, PlaybackOutputMode.fromKey("server"))
        assertEquals(PlaybackOutputMode.LOCAL_MEDIA3, PlaybackOutputMode.fromKey("unknown"))
    }

    @Test
    fun parsesHomeShelvesAndExtensions() {
        val shelves = MediaHubCatalogParser.parseHomeShelves(
            """{"shelves":[{"id":"s1","title":"Recent","items":[{"id":"t1","title":"Song","artist":"Art","duration":120}]}]}""",
        )
        assertEquals(1, shelves.size)
        assertEquals("Recent", shelves[0].title)
        assertEquals(120_000L, shelves[0].items[0].durationMs)

        val exts = MediaHubCatalogParser.parseExtensions(
            """{"extensions":[{"id":"ytm","name":"YouTube Music","version":"2.1.0","enabled":true,"update_available":false}]}""",
        )
        assertEquals(1, exts.size)
        assertTrue(exts[0].enabled)
        assertFalse(exts[0].updateAvailable)
    }

    @Test
    fun parsesTogetherRoomsAndCastDevices() {
        val rooms = MediaHubCatalogParser.parseTogetherRooms(
            """{"rooms":[{"id":"r1","name":"Living Room","code":"ABCD","member_count":3}]}""",
        )
        assertEquals(1, rooms.size)
        assertEquals("ABCD", rooms[0].code)
        assertEquals(3, rooms[0].members)

        val cast = MediaHubCatalogParser.parseCastDevices("""{"devices":[{"id":"c1","name":"TV"}]}""")
        assertEquals(1, cast.size)
        assertEquals("TV", cast[0].name)
    }

    @Test
    fun resolvesDualEngineVideoAndIptvRoutes() {
        assertTrue(isDirectMediaUrl("https://example.org/stream/master.m3u8"))
        assertTrue(isDirectMediaUrl("http://example.local/live/ch1"))
        assertFalse(isDirectMediaUrl("https://example.org/details/123"))

        assertEquals(
            VideoRouteTarget.NATIVE_MEDIA3,
            resolveVideoRoute("iptv", "http://example.local/live/ch1", "jellyfin_client", false, true),
        )
        assertEquals(
            VideoRouteTarget.JELLYFIN_CLIENT,
            resolveVideoRoute("jellyfin", "https://example.org/Videos/1/master.m3u8", "jellyfin_client", true, true),
        )
        assertEquals(
            VideoRouteTarget.NATIVE_MEDIA3,
            resolveVideoRoute("jellyfin", "https://example.org/Videos/1/master.m3u8", "native_media3", false, true),
        )
        assertEquals(
            VideoRouteTarget.NATIVE_MEDIA3,
            resolveVideoRoute("jellyfin", "https://example.org/Videos/1/master.m3u8", "auto", true, true),
        )
        assertEquals(
            VideoRouteTarget.EXTERNAL_FALLBACK,
            resolveVideoRoute("other", "", "auto", true, false),
        )
    }

    @Test
    fun buildsHandoffPayloadSafely() {
        val track = PlaybackTrack(id = "t42", title = "Nightcall", artist = "Kavinsky", durationMs = 258_000L)
        val payload = MediaHubHandoffClient.buildPayload("Phone", track, 12_500L, 258_000L, true)
        assertEquals("phone", payload.getString("target_device"))
        assertEquals("t42", payload.getString("track_id"))
        assertEquals("Nightcall", payload.getString("title"))
        assertEquals(12_500L, payload.getLong("position_ms"))
        assertTrue(payload.getBoolean("is_playing"))
    }
}
