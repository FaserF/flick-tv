package de.faserf.mediahub

import de.faserf.common.JellyfinRecItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaItemDetailTest {
    @Test fun filterMatchesAllCategoriesCorrectly() {
        assertTrue(matchesMediaFilter(MediaFilter.ALL, "movie", false))
        assertTrue(matchesMediaFilter(MediaFilter.ALL, "tv", false))
        assertTrue(matchesMediaFilter(MediaFilter.ALL, "live", true))

        assertTrue(matchesMediaFilter(MediaFilter.MOVIES, "Movie", false))
        assertFalse(matchesMediaFilter(MediaFilter.MOVIES, "Series", false))
        assertFalse(matchesMediaFilter(MediaFilter.MOVIES, "movie", true))

        assertTrue(matchesMediaFilter(MediaFilter.SERIES, "tv", false))
        assertTrue(matchesMediaFilter(MediaFilter.SERIES, "Series", false))
        assertFalse(matchesMediaFilter(MediaFilter.SERIES, "movie", false))

        assertTrue(matchesMediaFilter(MediaFilter.LIVE_TV, "live", true))
        assertFalse(matchesMediaFilter(MediaFilter.LIVE_TV, "movie", false))
    }

    @Test fun seerrStatusLabelsMatchStates() {
        assertEquals("AVAILABLE", seerrStatusLabel(5))
        assertEquals("REQUESTED", seerrStatusLabel(2))
        assertEquals("REQUESTED", seerrStatusLabel(3))
        assertEquals("PARTIAL", seerrStatusLabel(4))
        assertEquals("REQUEST", seerrStatusLabel(1))
    }

    @Test fun fromSeerrItemMarksAvailableAsJellyfinProvider() {
        val available = fromSeerrItem(
            SeerrDiscoverItem(id = 42, mediaType = "movie", title = "Dune", overview = "Sci-fi", posterUrl = "p", status = 5),
        )
        assertTrue(available.isAvailableInJellyfin)
        assertTrue(MediaProvider.JELLYFIN in available.providers)
        assertTrue(MediaProvider.SEERR in available.providers)

        val missing = fromSeerrItem(
            SeerrDiscoverItem(id = 99, mediaType = "tv", title = "Severance", overview = "Thriller", posterUrl = "p", status = 1),
        )
        assertFalse(missing.isAvailableInJellyfin)
        assertTrue(missing.isSeries)
        assertEquals(listOf(MediaProvider.SEERR), missing.providers)
    }

    @Test fun fromJellyfinRecPreservesRatingsAndProvider() {
        val detail = fromJellyfinRec(
            JellyfinRecItem(
                id = "abc",
                title = "Interstellar",
                subtitle = "Space epic",
                year = "2014",
                imdb = "8.7",
                rottenTomatoes = "73%",
                qualityTag = "4K HDR",
                backdropUrl = "https://example/img.jpg",
                reasonTag = "FOR YOU",
                mediaType = "Movie",
                genres = listOf("Sci-Fi"),
            ),
        )
        assertEquals(listOf(MediaProvider.JELLYFIN), detail.providers)
        assertEquals("8.7", detail.imdb)
        assertEquals("73%", detail.rottenTomatoes)
        assertEquals("4K HDR", detail.qualityTag)
    }
}
