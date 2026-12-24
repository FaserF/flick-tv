package de.faserf.cinema

import de.faserf.cinema.state.CinemaHttpClients
import de.faserf.cinema.ui.CinemaImageSizing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class CinemaPerfWave1Test {
    @Test
    fun quantizesImageWidthsAndAppendsJellyfinSizingParamsOnlyOnce() {
        assertEquals(240, CinemaImageSizing.quantizeWidth(132))
        assertEquals(320, CinemaImageSizing.quantizeWidth(320))
        assertEquals(480, CinemaImageSizing.quantizeWidth(400))
        assertEquals(1280, CinemaImageSizing.quantizeWidth(3840))

        assertNull(CinemaImageSizing.sizedMediaImageUrl(null, 320))

        val jellyfin = "https://media.example.org/Items/abc/Images/Primary?tag=xyz"
        assertEquals(
            "https://media.example.org/Items/abc/Images/Primary?tag=xyz&maxWidth=320&quality=80",
            CinemaImageSizing.sizedMediaImageUrl(jellyfin, 300),
        )

        val alreadySized = "https://media.example.org/Items/abc/Images/Primary?maxWidth=640"
        assertEquals(alreadySized, CinemaImageSizing.sizedMediaImageUrl(alreadySized, 320))

        val tmdb = "https://image.tmdb.org/t/p/w500/poster.jpg"
        assertEquals(tmdb, CinemaImageSizing.sizedMediaImageUrl(tmdb, 320))
    }

    @Test
    fun sharesConnectionPoolAndDispatcherAcrossCinemaHttpClients() {
        val api = CinemaHttpClients.apiClient(5, 10)
        val dl = CinemaHttpClients.downloadClient()
        assertSame(CinemaHttpClients.base.connectionPool, api.connectionPool)
        assertSame(CinemaHttpClients.base.dispatcher, api.dispatcher)
        assertSame(CinemaHttpClients.base.connectionPool, dl.connectionPool)
        assertSame(CinemaHttpClients.base.dispatcher, dl.dispatcher)
    }
}
