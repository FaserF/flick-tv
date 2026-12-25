// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import de.faserf.recommendation.DEFAULT_NOISE_GENRES
import de.faserf.recommendation.RecommendationCandidate
import de.faserf.recommendation.RecommendationSourceMode
import de.faserf.recommendation.WatchHistoryEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeerrWallpaperRecommendationTest {
    private fun candidate(
        id: String,
        title: String,
        mediaType: String,
        genres: List<String>,
        rating: Double = 8.2,
        tags: List<String> = emptyList(),
        isAnime: Boolean = false,
        episodeCount: Int? = if (mediaType == "series") 12 else null,
    ) = RecommendationCandidate(
        id = id,
        title = title,
        mediaType = mediaType,
        genres = genres,
        tags = tags,
        rating = rating,
        voteCount = 1200,
        episodeCount = episodeCount,
        overview = "Overview for $title",
        posterUrl = "https://image.tmdb.org/t/p/w1280/$id.jpg",
        isAnime = isAnime,
        metadataSource = "seerr",
    )

    @Test
    fun publicDefaultsAreGenericAutoAndConvertCleanly() {
        val defaults = RecommendationSettings()
        assertEquals("hybrid", defaults.recSourceMode)
        assertEquals(-1, defaults.recSeriesRatioPct)
        assertEquals(-1, defaults.recAnimeRatioPct)
        assertTrue(defaults.recExcludeWatched)
        assertTrue(defaults.recExcludeInProgress)
        assertTrue(defaults.recEarlyDropPenalty)
        assertEquals(6.8f, defaults.recMinRating, 0.001f)
        assertEquals(6, defaults.recMinEpisodes)
        assertEquals(0, defaults.recMinYear)
        assertEquals(0, defaults.recMaxYear)
        assertEquals("", defaults.recExcludedTags)
        assertEquals("", defaults.recExcludedGenres)
        assertEquals("", defaults.recExcludedLanguages)
        assertEquals(20, defaults.recManualScrollPauseSec)

        val profile = defaults.toProfileConfig()
        assertEquals(RecommendationSourceMode.HYBRID, profile.sourceMode)
        assertEquals(-1, profile.seriesRatioPct)
        assertEquals(-1, profile.animeRatioPct)
        assertEquals(DEFAULT_NOISE_GENRES, profile.excludedGenres)
        assertTrue(profile.excludedTags.isEmpty())
        assertTrue(profile.excludedLanguages.isEmpty())

        // Every rec_* key must be registered in EcosystemConfigKeys
        for (key in RecommendationConfig.KEYS) {
            assertNotNull("Missing SettingSpec for $key", EcosystemConfigKeys.specFor(key))
        }
    }

    @Test
    fun excludedTagsFilterBothCandidatesAndWatchHistory() {
        val settings = RecommendationSettings(
            recExcludedTags = "restricted, archived",
            recExcludedGenres = "none",
        )
        val profile = settings.toProfileConfig()
        assertTrue(profile.excludedGenres.isEmpty())
        assertEquals(listOf("restricted", "archived"), profile.excludedTags)

        val history = listOf(
            WatchHistoryEntry(
                title = "Blocked History Show",
                mediaType = "series",
                genres = listOf("Horror"),
                tags = listOf("Restricted"),
                isPlayed = true,
                playedEpisodes = 12,
                totalEpisodes = 12,
            ),
            WatchHistoryEntry(
                title = "Loved Sci-Fi Show",
                mediaType = "series",
                genres = listOf("Science Fiction"),
                isPlayed = true,
                playedEpisodes = 20,
                totalEpisodes = 20,
            ),
        )
        val candidates = listOf(
            candidate("blocked", "Hidden Pick", "movie", listOf("Science Fiction"), tags = listOf("archived")),
            candidate("scifi", "Star Horizon", "movie", listOf("Science Fiction"), rating = 8.4),
            candidate("horror", "Night Manor", "movie", listOf("Horror"), rating = 8.4),
        )

        val result = SeerrWallpaperEngine.rankCandidatesForWallpaper(candidates, history, profile, count = 5)
        assertTrue(result.none { it.id == "blocked" })
        assertEquals("scifi", result.first().id)
    }

    @Test
    fun appliesExplicitTwoDimensionalSeriesAndAnimeRatioSelection() {
        val profile = RecommendationSettings(
            recSeriesRatioPct = 50,
            recAnimeRatioPct = 50,
            recExcludedGenres = "none",
        ).toProfileConfig()

        val candidates = listOf(
            candidate("sa1", "Series Anime One", "series", listOf("Animation", "Action"), isAnime = true),
            candidate("sa2", "Series Anime Two", "series", listOf("Animation", "Fantasy"), isAnime = true),
            candidate("sn1", "Series Live One", "series", listOf("Drama")),
            candidate("sn2", "Series Live Two", "series", listOf("Thriller")),
            candidate("ma1", "Movie Anime One", "movie", listOf("Animation", "Drama"), isAnime = true),
            candidate("ma2", "Movie Anime Two", "movie", listOf("Animation", "Sci-Fi"), isAnime = true),
            candidate("mn1", "Movie Live One", "movie", listOf("Action")),
            candidate("mn2", "Movie Live Two", "movie", listOf("Crime")),
        )

        val result = SeerrWallpaperEngine.rankCandidatesForWallpaper(
            candidates = candidates,
            history = emptyList(),
            profile = profile,
            count = 4,
            recommendedFor = "Alex",
        )
        assertEquals(4, result.size)
        assertEquals(2, result.count { it.mediaType == "series" })
        assertEquals(2, result.count { it.mediaType == "movie" })
        assertEquals(1, result.count { it.mediaType == "series" && it.id.startsWith("sa") })
        assertEquals(1, result.count { it.mediaType == "series" && it.id.startsWith("sn") })
        assertEquals(1, result.count { it.mediaType == "movie" && it.id.startsWith("ma") })
        assertEquals(1, result.count { it.mediaType == "movie" && it.id.startsWith("mn") })
        assertFalse(result.any { it.recommendedFor != "Alex" })
    }

    @Test
    fun mergeRecommendationPoolPrioritizesPrimaryThenJellyfinThenAmbient() {
        val aiPick = SeerrWallpaperItem(
            id = "ai_1", title = "AI Movie", year = "2026", rating = "8.8",
            genres = listOf("Sci-Fi"), overview = "Top AI pick",
            backdropUrl = "https://img.example/ai1.jpg", recommendedFor = "You",
            mediaType = "movie", tmdbId = 101, reason = "AI Match", source = "streamhub",
        )
        val jfRec = JellyfinRecItem(
            id = "local_9", title = "Jellyfin Gem", subtitle = "Because you watched X",
            year = "2025", imdb = "8.1", backdropUrl = "https://img.example/jf9.jpg",
            reasonTag = "Library Pick", mediaType = "Series", genres = listOf("Drama"), source = "jellyfin",
        )
        val jfDuplicate = jfRec.copy(id = "local_dup", backdropUrl = "https://img.example/ai1.jpg")
        val jfBlankArt = jfRec.copy(id = "local_blank", backdropUrl = "")
        val ambient = SeerrWallpaperItem(
            id = "amb_1", title = "Mountain Lake", year = "", rating = "",
            genres = emptyList(), overview = "", backdropUrl = "https://img.example/amb1.jpg",
            recommendedFor = "You", mediaType = "image", source = "ambient",
        )

        val mappedJf = listOfNotNull(
            SeerrWallpaperEngine.jellyfinRecToWallpaperItem(jfRec, "Alex"),
            SeerrWallpaperEngine.jellyfinRecToWallpaperItem(jfDuplicate, "Alex"),
            SeerrWallpaperEngine.jellyfinRecToWallpaperItem(jfBlankArt, "Alex"),
        )
        assertEquals(2, mappedJf.size)
        assertEquals("Alex", mappedJf.first().recommendedFor)

        val merged = SeerrWallpaperEngine.mergeRecommendationPool(
            primaryRecs = listOf(aiPick),
            jellyfinPluginRecs = mappedJf,
            ambientPool = listOf(ambient),
            limit = 10,
        )
        assertEquals(listOf("ai_1", "jf_local_9", "amb_1"), merged.map { it.id })
    }
}
