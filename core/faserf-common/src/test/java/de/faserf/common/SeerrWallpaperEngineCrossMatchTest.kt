// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import org.junit.Assert.assertEquals
import org.junit.Test

class SeerrWallpaperEngineCrossMatchTest {
    private fun sampleItem(
        id: String,
        title: String,
        mediaType: String = "movie",
        tmdbId: Int? = null,
        source: String = "seerr",
        jfId: String = "",
        libraryName: String = "",
    ) = SeerrWallpaperItem(
        id = id,
        title = title,
        year = "2024",
        rating = "8.1",
        genres = listOf("Sci-Fi"),
        overview = "Sample",
        backdropUrl = "https://example.com/bg.jpg",
        recommendedFor = "User",
        mediaType = mediaType,
        tmdbId = tmdbId,
        source = source,
        libraryName = libraryName,
        jellyfinItemId = jfId,
    )

    @Test
    fun matchesByTmdbIdAndMarksItemAsJellyfinWithLibraryName() {
        val index = JellyfinLibraryIndex(
            byTmdbKey = mapOf(
                "movie:101" to JellyfinLibraryMatch(itemId = "jf-movie-1", libraryName = "Filme", tmdbId = 101, title = "Dune"),
            ),
        )
        val enriched = SeerrWallpaperEngine.enrichWithJellyfinLibrary(
            items = listOf(sampleItem("movie_101", "Dune", tmdbId = 101, source = "seerr")),
            index = index,
        )
        assertEquals("jellyfin", enriched.single().source)
        assertEquals("jf-movie-1", enriched.single().jellyfinItemId)
        assertEquals("Filme", enriched.single().libraryName)
    }

    @Test
    fun matchesByNormalizedTitleWhenTmdbIdMissing() {
        val index = JellyfinLibraryIndex(
            byTitleKey = mapOf(
                "series:solo leveling" to JellyfinLibraryMatch(itemId = "jf-anime-7", libraryName = "Anime", title = "Solo Leveling"),
            ),
        )
        val enriched = SeerrWallpaperEngine.enrichWithJellyfinLibrary(
            items = listOf(sampleItem("tv_999", "Solo Leveling (2024)", mediaType = "tv", tmdbId = null, source = "seerr")),
            index = index,
        )
        assertEquals("jellyfin", enriched.single().source)
        assertEquals("jf-anime-7", enriched.single().jellyfinItemId)
        assertEquals("Anime", enriched.single().libraryName)
    }

    @Test
    fun keepsSeerrSourceWhenNotPresentInJellyfin() {
        val index = JellyfinLibraryIndex(
            byTmdbKey = mapOf("movie:101" to JellyfinLibraryMatch(itemId = "jf-1", libraryName = "Filme", tmdbId = 101)),
        )
        val enriched = SeerrWallpaperEngine.enrichWithJellyfinLibrary(
            items = listOf(sampleItem("movie_202", "Unowned Release", tmdbId = 202, source = "seerr")),
            index = index,
        )
        assertEquals("seerr", enriched.single().source)
        assertEquals("", enriched.single().jellyfinItemId)
        assertEquals("", enriched.single().libraryName)
    }

    @Test
    fun prioritizesExistingJellyfinMediaInfoAsJellyfin() {
        val index = JellyfinLibraryIndex()
        val alreadyOwned = sampleItem("movie_303", "Already In JF", tmdbId = 303, source = "jellyfin", jfId = "abc-123")
        val enriched = SeerrWallpaperEngine.enrichWithJellyfinLibrary(listOf(alreadyOwned), index)
        assertEquals("jellyfin", enriched.single().source)
        assertEquals("abc-123", enriched.single().jellyfinItemId)
    }
}
