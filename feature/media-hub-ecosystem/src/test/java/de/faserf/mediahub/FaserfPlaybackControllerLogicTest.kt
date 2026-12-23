package de.faserf.mediahub

import de.faserf.mediahub.controller.MediaHubCatalogParser
import de.faserf.mediahub.controller.PlaybackOutputMode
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
}
