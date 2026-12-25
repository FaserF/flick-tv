// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import de.faserf.recommendation.ContinuingSeriesInput
import de.faserf.recommendation.EpisodeReleaseInfo
import de.faserf.recommendation.LibraryEngagementInput
import de.faserf.recommendation.RecommendationCandidate
import de.faserf.recommendation.RecommendationProfileConfig
import de.faserf.recommendation.SwrCacheState
import de.faserf.recommendation.SwrRecommendationDiskCache
import de.faserf.recommendation.WatchHistoryEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class JellyfinRecommendationEngineTest {
    private fun candidate(
        id: String,
        title: String,
        mediaType: String = "movie",
        genres: List<String> = listOf("Sci-Fi"),
        rating: Double = 8.4,
        voteCount: Int = 1200,
        isAnime: Boolean = false,
        episodeCount: Int? = if (mediaType == "series") 12 else null,
        runtimeMin: Int? = if (mediaType == "series") 24 else 110,
        libraryId: String? = "lib_main",
        reason: String = "FOR YOU",
    ) = RecommendationCandidate(
        id = id,
        title = title,
        mediaType = mediaType,
        genres = genres,
        rating = rating,
        voteCount = voteCount,
        episodeCount = episodeCount,
        episodeRuntimeMin = runtimeMin,
        isAnime = isAnime,
        isLocalLibrary = true,
        libraryId = libraryId,
        reason = reason,
        posterUrl = "https://example.invalid/$id.jpg",
    )

    @Test
    fun ranksWithCoreRespectingTasteAndQuotas() {
        val history = listOf(
            WatchHistoryEntry(
                title = "Deep Space Odyssey",
                mediaType = "series",
                genres = listOf("Sci-Fi"),
                isPlayed = true,
                playedEpisodes = 12,
                totalEpisodes = 12,
            ),
        )
        val candidates = listOf(
            candidate("n1", "Fresh Arrival", genres = listOf("Drama"), rating = 7.4, reason = "NEW"),
            candidate("sci1", "Star Frontier", genres = listOf("Sci-Fi"), rating = 8.8),
            candidate("hor1", "Dark Cellar", genres = listOf("Horror"), rating = 6.9),
            candidate("ani1", "Sky Blade", mediaType = "series", genres = listOf("Animation", "Sci-Fi"), rating = 8.9, isAnime = true),
        )
        val profile = RecommendationProfileConfig(
            seriesRatioPct = 25,
            animeRatioPct = 50,
            excludedGenres = emptyList(),
        )
        val out = JellyfinRecommendationEngine.rankWithCore(candidates, history, profile, limit = 4)
        assertEquals(4, out.size)
        assertTrue(out.any { it.id == "sci1" })
        assertTrue(out.any { it.id == "ani1" })
        assertTrue(out.none { it.reasonTag.isBlank() })
    }

    @Test
    fun fallbackBuilderProducesAllThreeRailsAndAppliesPresetFilters() {
        val history = listOf(
            WatchHistoryEntry(
                title = "Signal Echo",
                mediaType = "series",
                genres = listOf("Sci-Fi"),
                isPlayed = false,
                isFavorite = true,
                playedEpisodes = 10,
                totalEpisodes = 12,
                libraryId = "lib_main",
            ),
        )
        val libraries = listOf(
            LibraryEngagementInput(name = "Movies", collectionType = "movies", watchedMovies = 8, id = "lib_main"),
            LibraryEngagementInput(name = "Movies (Mirror)", collectionType = "movies", watchedMovies = 8, id = "lib_mirror"),
            LibraryEngagementInput(name = "YouTube", collectionType = "movies", watchedMovies = 50, id = "lib_yt"),
        )
        val local = listOf(
            candidate("m_primary", "Orbital Dawn", mediaType = "movie", genres = listOf("Sci-Fi"), rating = 8.6, libraryId = "lib_main"),
            candidate("m_mirror", "Orbital Dawn", mediaType = "movie", genres = listOf("Sci-Fi"), rating = 8.6, libraryId = "lib_mirror"),
            candidate("m_excluded", "Vlog Clip", mediaType = "movie", genres = listOf("Sci-Fi"), rating = 9.0, libraryId = "lib_yt"),
            candidate("a_quick", "Rainy Spirit", mediaType = "series", genres = listOf("Animation", "Drama"), rating = 8.5, isAnime = true, episodeCount = 12, runtimeMin = 24),
            candidate("s_binge", "Long Chronicle", mediaType = "series", genres = listOf("Drama"), rating = 8.2, episodeCount = 24, runtimeMin = 50),
        )
        val continuingInputs = listOf(
            ContinuingSeriesInput(
                title = "Signal Echo",
                isFavorite = true,
                playedRegularEpisodes = 10,
                totalRegularEpisodes = 12,
                newRegularEpisodes = listOf(EpisodeReleaseInfo(season = 2, episode = 1, addedDaysAgo = 5.0)),
            ),
        )
        val continuingMap = mapOf(
            "signal echo" to candidate("c_sig", "Signal Echo", mediaType = "series", genres = listOf("Sci-Fi"), rating = 8.7, episodeCount = 12, runtimeMin = 45),
        )
        val seerr = listOf(
            JellyfinRecItem(
                id = "seerr_m1",
                title = "Hidden Nebula",
                subtitle = "Discovery movie",
                imdb = "8.1",
                mediaType = "Movie",
                genres = listOf("Sci-Fi"),
                isLocalLibrary = false,
                source = "seerr",
                voteCount = 900,
            ),
        )
        val profile = RecommendationProfileConfig(excludedGenres = emptyList())

        val allFeed = EveningFeedFallbackBuilder.build(
            presetId = "all",
            history = history,
            libraryInputs = libraries,
            localCandidates = local,
            continuingInputs = continuingInputs,
            continuingCandidateMap = continuingMap,
            seerrItems = seerr,
            profile = profile,
            limit = 10,
        )
        assertEquals(1, allFeed.catchUpNewEpisodes.size)
        assertEquals("c_sig", allFeed.catchUpNewEpisodes.first().id)
        assertTrue(allFeed.catchUpNewEpisodes.first().hasNewEpisodesWithin30d)
        assertTrue(allFeed.localLibraryPicks.any { it.id == "m_primary" })
        assertTrue(allFeed.localLibraryPicks.none { it.id == "m_mirror" || it.id == "m_excluded" })
        assertEquals(1, allFeed.seerrDiscoveryPicks.size)

        // Zero-token preset filtering checks
        val catchUpOnly = JellyfinRecommendationEngine.filterEveningFeedByPreset(allFeed, "catch_up_new")
        assertEquals(1, catchUpOnly.catchUpNewEpisodes.size)
        assertTrue(catchUpOnly.localLibraryPicks.isEmpty())

        val quickAnime = JellyfinRecommendationEngine.filterEveningFeedByPreset(allFeed, "quick_anime")
        assertTrue(quickAnime.localLibraryPicks.all { it.isAnime && (it.episodeRuntimeMin ?: 0) <= 30 })
        assertTrue(quickAnime.localLibraryPicks.any { it.id == "a_quick" })

        val movieNight = JellyfinRecommendationEngine.filterEveningFeedByPreset(allFeed, "movie_night")
        assertTrue(movieNight.localLibraryPicks.all { it.mediaType.equals("Movie", ignoreCase = true) })
        assertEquals(1, movieNight.seerrDiscoveryPicks.size)

        val binge = JellyfinRecommendationEngine.filterEveningFeedByPreset(allFeed, "binge_series")
        assertTrue(binge.localLibraryPicks.all { it.mediaType.equals("Series", ignoreCase = true) && (it.episodeCount ?: 0) >= 8 })

        val hiddenGems = JellyfinRecommendationEngine.filterEveningFeedByPreset(allFeed, "hidden_gems")
        assertFalse(hiddenGems.isEmpty)
        assertEquals(6, JellyfinRecommendationEngine.availableEveningPresets().size)
    }

    @Test
    fun swrDiskCacheHydratesColdStartAndRespectsFreshStaleExpiredTtls() {
        val tempDir = Files.createTempDirectory("evening-swr-test-").toFile()
        try {
            var clock = 1_000_000L
            val cacheFile = File(tempDir, JellyfinRecommendationEngine.EVENING_CACHE_FILE_NAME)
            val cache = SwrRecommendationDiskCache(
                cacheFile = cacheFile,
                defaultFreshTtlMs = JellyfinRecommendationEngine.EVENING_FRESH_TTL_MS,
                defaultStaleTtlMs = JellyfinRecommendationEngine.EVENING_STALE_TTL_MS,
                clockMs = { clock },
            )
            val sample = EveningFeedResult(
                presetId = "all",
                localLibraryPicks = listOf(JellyfinRecItem(id = "i1", title = "Sample", subtitle = "Sub")),
                signature = "sig-1",
                source = "streamhub",
            )
            cache.put("evening_all", sample.toJson(), sample.signature)

            val fresh = cache.get("evening_all", expectedSignature = "sig-1")
            assertNotNull(fresh)
            assertEquals(SwrCacheState.FRESH, fresh!!.state)
            val hydrated = EveningFeedResult.fromJson(fresh.payloadJson, fromCache = true, stale = false)
            assertEquals("i1", hydrated?.localLibraryPicks?.firstOrNull()?.id)

            // Signature mismatch triggers STALE while preserving instant payload.
            assertEquals(SwrCacheState.STALE, cache.get("evening_all", expectedSignature = "sig-2")?.state)

            // Advance 25h -> STALE (still served during 7d window)
            clock += 25L * 60L * 60L * 1000L
            assertEquals(SwrCacheState.STALE, cache.get("evening_all")?.state)

            // Advance past 7d -> EXPIRED
            clock += 7L * 24L * 60L * 60L * 1000L
            assertEquals(SwrCacheState.EXPIRED, cache.get("evening_all")?.state)

            // Cold-start helper returns null for expired cache
            assertNull(JellyfinRecommendationEngine.peekCachedEveningFeed("all", filesDir = tempDir))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun resolvesDefaultAndCustomClientPackageAndNewsletterDefaults() {
        val def = FaserfRuntimeConfig()
        assertEquals("org.jellyfin.androidtv", JellyfinRecommendationEngine.resolveClientPackage(def, isPhone = false))
        assertEquals("org.jellyfin.mobile", JellyfinRecommendationEngine.resolveClientPackage(def, isPhone = true))
        val custom = def.copy(jellyfinClientPackage = "tv.emby.embyatv")
        assertEquals("tv.emby.embyatv", JellyfinRecommendationEngine.resolveClientPackage(custom, isPhone = false))

        val newsletter = NewsletterPreferencesHelper.defaultPreferences()
        assertFalse(newsletter.includeWatchedOrInProgress)
        assertTrue(NewsletterPreferencesHelper.defaultPreferences(includeWatchedOrInProgress = true).includeWatchedOrInProgress)
    }
}
