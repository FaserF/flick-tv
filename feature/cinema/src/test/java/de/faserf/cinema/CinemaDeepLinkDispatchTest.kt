package de.faserf.cinema

import de.faserf.cinema.player.CinemaDeepLinkDispatcher
import de.faserf.cinemaproto.settings.DeepLinkPlayMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaDeepLinkDispatchTest {
    @Test
    fun parsesCinemaPlayAndLiveDeepLinks() {
        val play = CinemaDeepLinkDispatcher.parseUri(
            "faserf-app://cinema/play?server=srv-main&id=item-42&startMs=12000&mode=next&profile=family",
        )
        assertNotNull(play)
        assertFalse(play!!.isLive)
        assertEquals("srv-main", play.serverId)
        assertEquals("item-42", play.itemId)
        assertEquals(12_000L, play.startMs)
        assertEquals(DeepLinkPlayMode.NEXT, play.playMode)
        assertEquals("family", play.profile)

        val live = CinemaDeepLinkDispatcher.parseUri(
            "faserf-app://cinema/live?server=srv-tv&channel=ch-101&number=5",
        )
        assertNotNull(live)
        assertTrue(live!!.isLive)
        assertEquals("srv-tv", live.serverId)
        assertEquals("ch-101", live.channelId)
        assertEquals("5", live.channelNumber)
    }

    @Test
    fun buildsRoundTrippableSharePlayUriAndRejectsForeignSchemes() {
        val uri = CinemaDeepLinkDispatcher.buildSharePlayUri("srv-1", "movie-99", 45_000L)
        val parsed = CinemaDeepLinkDispatcher.parseUri(uri)
        assertEquals("srv-1", parsed?.serverId)
        assertEquals("movie-99", parsed?.itemId)
        assertEquals(45_000L, parsed?.startMs)
        assertNull(CinemaDeepLinkDispatcher.parseUri("https://example.com/cinema/play?id=1"))
        assertNull(CinemaDeepLinkDispatcher.parseUri("faserf-app://music/play?id=1"))
    }
}
