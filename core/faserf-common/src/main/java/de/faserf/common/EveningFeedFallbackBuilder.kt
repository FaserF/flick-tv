// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import de.faserf.recommendation.ContinuingSeriesDetector
import de.faserf.recommendation.ContinuingSeriesInput
import de.faserf.recommendation.EpisodeReleaseInfo
import de.faserf.recommendation.EveningPresetSelector
import de.faserf.recommendation.LibraryEngagementInput
import de.faserf.recommendation.ProportionalLibraryWeighter
import de.faserf.recommendation.RatioQuotaSelector
import de.faserf.recommendation.RecommendationCandidate
import de.faserf.recommendation.RecommendationFilter
import de.faserf.recommendation.RecommendationGenreHelpers
import de.faserf.recommendation.RecommendationProfileConfig
import de.faserf.recommendation.TasteScorer
import de.faserf.recommendation.WatchDepthAnalyzer
import de.faserf.recommendation.WatchHistoryEntry
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.Locale

/**
 * Native on-device 3-rail fallback builder matching StreamHub's Evening Feed contract:
 * 1. `catchUpNewEpisodes` via [ContinuingSeriesDetector] from `/Shows/NextUp` + episode metadata.
 * 2. `localLibraryPicks` via [ProportionalLibraryWeighter] + [TasteScorer] + [RatioQuotaSelector].
 * 3. `seerrDiscoveryPicks` via Seerr discover endpoints.
 */
internal object EveningFeedFallbackBuilder {
    private const val MS_PER_DAY = 86_400_000.0
    private const val TICKS_PER_MINUTE = 600_000_000L

    fun fetchAndBuild(
        http: OkHttpClient,
        cfg: FaserfRuntimeConfig,
        userId: String?,
        presetId: String,
        limit: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): EveningFeedResult {
        val base = cfg.jellyfinUrl.trimEnd('/')
        val key = cfg.jellyfinApiKey.trim()
        val profile = cfg.recommendation.toProfileConfig()
        val targetLimit = limit.coerceIn(1, 30)

        val history = if (!userId.isNullOrBlank() && base.isNotBlank() && key.isNotBlank()) {
            JellyfinHistoryMapper.fetchWatchHistory(http, base, key, userId)
        } else {
            emptyList()
        }
        val libraryInputs = if (!userId.isNullOrBlank() && base.isNotBlank() && key.isNotBlank()) {
            fetchLibraryEngagement(http, base, key, userId, history)
        } else {
            emptyList()
        }
        val localCandidates = if (!userId.isNullOrBlank() && base.isNotBlank() && key.isNotBlank()) {
            fetchLocalCandidates(http, base, key, userId)
        } else {
            emptyList()
        }
        val (continuingInputs, continuingCandidates) = if (!userId.isNullOrBlank() && base.isNotBlank() && key.isNotBlank()) {
            fetchNextUpCandidates(http, base, key, userId, history, nowMs)
        } else {
            emptyList<ContinuingSeriesInput>() to emptyMap()
        }
        val seerrItems = if (cfg.seerrConnected) {
            SeerrWallpaperEngine.fetchDiscoveryItems(cfg, limit = targetLimit)
                .map { item ->
                    JellyfinRecItem(
                        id = item.id,
                        title = item.title,
                        subtitle = item.overview.take(90),
                        year = item.year,
                        imdb = item.rating,
                        backdropUrl = item.backdropUrl,
                        reasonTag = item.reason.ifBlank { "DISCOVER" },
                        isNew = false,
                        mediaType = if (item.mediaType.equals("movie", ignoreCase = true)) "Movie" else "Series",
                        genres = item.genres,
                        isLocalLibrary = false,
                        source = "seerr",
                    )
                }
        } else {
            emptyList()
        }

        return build(
            presetId = presetId,
            history = history,
            libraryInputs = libraryInputs,
            localCandidates = localCandidates,
            continuingInputs = continuingInputs,
            continuingCandidateMap = continuingCandidates,
            seerrItems = seerrItems,
            profile = profile,
            limit = targetLimit,
            nowMs = nowMs,
        )
    }

    internal fun build(
        presetId: String,
        history: List<WatchHistoryEntry>,
        libraryInputs: List<LibraryEngagementInput>,
        localCandidates: List<RecommendationCandidate>,
        continuingInputs: List<ContinuingSeriesInput>,
        continuingCandidateMap: Map<String, RecommendationCandidate>,
        seerrItems: List<JellyfinRecItem>,
        profile: RecommendationProfileConfig,
        limit: Int = 20,
        nowMs: Long = System.currentTimeMillis(),
    ): EveningFeedResult {
        val targetLimit = limit.coerceIn(1, 30)
        val baseTaste = WatchDepthAnalyzer.analyze(history, profile.excludedTags)
        val computedWeights = ProportionalLibraryWeighter.computeWeights(libraryInputs).associateBy { it.id }
        val taste = if (computedWeights.isNotEmpty()) {
            baseTaste.copy(libraryWeights = computedWeights)
        } else {
            baseTaste
        }

        // Rail 1: Catch up on continuing series with new regular episodes.
        val catchUpMatches = ContinuingSeriesDetector.detectAll(continuingInputs, profile.excludedTags)
        val catchUpCandidates = catchUpMatches.mapNotNull { match ->
            val key = RecommendationGenreHelpers.normalizeTitleKey(match.title)
            val baseCandidate = continuingCandidateMap[key] ?: return@mapNotNull null
            baseCandidate.copy(
                newRegularEpisodeCount = match.newEpisodeCount,
                hasNewEpisodesWithin30d = true,
                reason = if (match.newEpisodeCount == 1) "1 NEW EP" else "${match.newEpisodeCount} NEW EPS",
            )
        }
        val catchUpItems = EveningPresetSelector.select(
            candidates = catchUpCandidates,
            presetId = presetId,
            taste = taste,
            config = profile,
            limit = targetLimit,
        ).map { it.toJellyfinRecItem(overrideReason = it.reason, source = "local_fallback") }

        // Rail 2: Local library picks weighted proportionally with primary-wins mirror dedup.
        val dedupedLocal = if (computedWeights.isNotEmpty()) {
            ProportionalLibraryWeighter.deduplicatePrimaryWins(
                items = localCandidates,
                keySelector = { it.tmdbId?.toString() ?: RecommendationGenreHelpers.normalizeTitleKey(it.title) },
                libraryKeySelector = { it.libraryId ?: it.libraryName },
                weights = computedWeights,
            )
        } else {
            localCandidates.distinctBy { it.id }
        }
        val filteredLocal = RecommendationFilter.filter(dedupedLocal, taste, profile)
        val rankedLocal = TasteScorer.rank(filteredLocal, taste, profile)
        val quotaLocal = RatioQuotaSelector.select(
            ranked = rankedLocal,
            totalCount = targetLimit,
            taste = taste,
            seriesRatioPct = profile.seriesRatioPct,
            animeRatioPct = profile.animeRatioPct,
        )
        val localItems = filterAndRankByPreset(
            candidates = quotaLocal.map { it.candidate },
            presetId = presetId,
            taste = taste,
            profile = profile,
            limit = targetLimit,
            defaultSource = "local_fallback",
        )

        // Rail 3: Seerr discovery picks (filtered by the same 0-token preset).
        val seerrFiltered = filterAndRankByPreset(
            candidates = seerrItems.map { it.toCandidate() },
            presetId = presetId,
            taste = taste,
            profile = profile,
            limit = targetLimit,
            defaultSource = "seerr",
        )

        val signature = buildSignature(catchUpItems.size, localItems.size, seerrFiltered.size, history.size)
        return EveningFeedResult(
            presetId = EveningPresetSelector.findPreset(presetId).id,
            catchUpNewEpisodes = catchUpItems,
            localLibraryPicks = localItems,
            seerrDiscoveryPicks = seerrFiltered,
            signature = signature,
            generatedAtIso = Instant.ofEpochMilli(nowMs).toString(),
            fromCache = false,
            stale = false,
            source = "local_fallback",
        )
    }

    internal fun filterAndRankByPreset(
        candidates: List<RecommendationCandidate>,
        presetId: String,
        taste: de.faserf.recommendation.UserTasteSummary?,
        profile: RecommendationProfileConfig,
        limit: Int,
        defaultSource: String,
    ): List<JellyfinRecItem> {
        val preset = EveningPresetSelector.findPreset(presetId)
        val selected = EveningPresetSelector.select(
            candidates = candidates,
            presetId = preset.id,
            taste = taste,
            config = profile,
            limit = limit,
        )
        return selected.map { c ->
            val topGenre = c.genres.firstOrNull()?.uppercase(Locale.ROOT)
            val reason = when {
                c.reason.isNotBlank() && !c.reason.equals("FOR YOU", ignoreCase = true) -> c.reason
                preset.id != EveningPresetSelector.ALL.id -> preset.label.uppercase(Locale.ROOT)
                taste != null && topGenre != null -> "BECAUSE $topGenre"
                else -> "FOR YOU"
            }
            c.toJellyfinRecItem(overrideReason = reason, source = defaultSource)
        }
    }

    private fun fetchLibraryEngagement(
        http: OkHttpClient,
        base: String,
        apiKey: String,
        userId: String,
        history: List<WatchHistoryEntry>,
    ): List<LibraryEngagementInput> {
        val views = JellyfinHistoryMapper.getJsonObjectArray(http, "$base/Users/$userId/Views", apiKey)
        if (views.length() == 0) return emptyList()
        return buildList {
            for (i in 0 until views.length()) {
                val v = views.optJSONObject(i) ?: continue
                val id = v.optString("Id").trim()
                val name = v.optString("Name").trim()
                if (name.isBlank()) continue
                val collectionType = v.optString("CollectionType", "").trim()
                val watchedMovies = fetchPlayedCount(http, base, apiKey, userId, id, "Movie")
                    .ifZero { history.count { it.libraryId == id && it.mediaType == "movie" && it.isPlayed } }
                val watchedEpisodes = fetchPlayedCount(http, base, apiKey, userId, id, "Episode")
                    .ifZero { history.filter { it.libraryId == id && it.mediaType == "series" }.sumOf { it.playedEpisodes } }
                add(
                    LibraryEngagementInput(
                        name = name,
                        collectionType = collectionType,
                        watchedEpisodes = watchedEpisodes,
                        watchedMovies = watchedMovies,
                        id = id,
                    ),
                )
            }
        }
    }

    private fun fetchPlayedCount(
        http: OkHttpClient,
        base: String,
        apiKey: String,
        userId: String,
        parentId: String,
        itemType: String,
    ): Int {
        if (parentId.isBlank()) return 0
        val url = "$base/Users/$userId/Items?ParentId=$parentId&Filters=IsPlayed&Recursive=true&IncludeItemTypes=$itemType&Limit=0&EnableTotalRecordCount=true"
        return runCatching {
            val req = Request.Builder().url(url).header("X-Emby-Token", apiKey).build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) 0 else JSONObject(resp.body?.string().orEmpty()).optInt("TotalRecordCount", 0)
            }
        }.onFailure { err ->
            FaserfLogger.d("EveningFallback", "Played count query failed ($itemType/$parentId): ${err.message}")
        }.getOrDefault(0)
    }

    private fun fetchLocalCandidates(
        http: OkHttpClient,
        base: String,
        apiKey: String,
        userId: String,
    ): List<RecommendationCandidate> {
        val fields = "Genres,Tags,CommunityRating,CriticRating,ProductionYear,Overview,MediaStreams,OriginalLanguage,Path,ProviderIds,RecursiveItemCount,RunTimeTicks,ParentId"
        val latest = JellyfinHistoryMapper.getJsonArray(
            http,
            "$base/Users/$userId/Items/Latest?Limit=15&IncludeItemTypes=Movie,Series&Fields=$fields",
            apiKey,
        )
        val catalog = JellyfinHistoryMapper.getJsonObjectArray(
            http,
            "$base/Users/$userId/Items?Filters=IsUnplayed&Recursive=true&IncludeItemTypes=Movie,Series&SortBy=CommunityRating,Random&SortOrder=Descending&Limit=60&Fields=$fields",
            apiKey,
        )
        return (
            parseCandidatesWithMeta(latest, base, apiKey, isNew = true) +
                parseCandidatesWithMeta(catalog, base, apiKey, isNew = false)
            ).distinctBy { it.id }
    }

    private fun fetchNextUpCandidates(
        http: OkHttpClient,
        base: String,
        apiKey: String,
        userId: String,
        history: List<WatchHistoryEntry>,
        nowMs: Long,
    ): Pair<List<ContinuingSeriesInput>, Map<String, RecommendationCandidate>> {
        val fields = "Genres,Tags,Overview,DateCreated,PremiereDate,UserData,OriginalLanguage,Path,ProviderIds,RunTimeTicks,ParentIndexNumber,IndexNumber,ParentId"
        val nextUp = JellyfinHistoryMapper.getJsonObjectArray(
            http,
            "$base/Shows/NextUp?UserId=$userId&Limit=30&Fields=$fields",
            apiKey,
        )
        if (nextUp.length() == 0) return emptyList<ContinuingSeriesInput>() to emptyMap()

        val historyByTitle = history.associateBy { RecommendationGenreHelpers.normalizeTitleKey(it.title) }
        val grouped = LinkedHashMap<String, MutableList<JSONObject>>()
        for (i in 0 until nextUp.length()) {
            val ep = nextUp.optJSONObject(i) ?: continue
            val seriesName = ep.optString("SeriesName").ifBlank { ep.optString("Name") }.trim()
            if (seriesName.isBlank()) continue
            val key = RecommendationGenreHelpers.normalizeTitleKey(seriesName)
            grouped.getOrPut(key) { mutableListOf() }.add(ep)
        }

        val inputs = mutableListOf<ContinuingSeriesInput>()
        val candidateMap = LinkedHashMap<String, RecommendationCandidate>()
        for ((key, eps) in grouped) {
            val first = eps.first()
            val seriesId = first.optString("SeriesId").ifBlank { first.optString("Id") }.trim()
            val seriesName = first.optString("SeriesName").ifBlank { first.optString("Name") }.trim()
            val hist = historyByTitle[key]
            val genres = JellyfinHistoryMapper.readStringArray(first.optJSONArray("Genres")).ifEmpty { hist?.genres.orEmpty() }
            val tags = JellyfinHistoryMapper.readStringArray(first.optJSONArray("Tags")).ifEmpty { hist?.tags.orEmpty() }
            val lang = first.optString("OriginalLanguage").trim().takeIf { it.isNotEmpty() } ?: hist?.originalLanguage
            val path = first.optString("Path").trim().takeIf { it.isNotEmpty() } ?: hist?.path
            val isAnime = hist?.isAnime == true || RecommendationGenreHelpers.isLikelyAnime(genres, lang, path)
            val epReleases = eps.map { ep ->
                val addedMs = JellyfinHistoryMapper.parseIsoEpochMs(ep.optString("DateCreated"))
                val premiereMs = JellyfinHistoryMapper.parseIsoEpochMs(ep.optString("PremiereDate"))
                EpisodeReleaseInfo(
                    season = ep.optInt("ParentIndexNumber", 1).coerceAtLeast(0),
                    episode = ep.optInt("IndexNumber", 1).coerceAtLeast(0),
                    addedDaysAgo = addedMs?.let { ((nowMs - it) / MS_PER_DAY).coerceAtLeast(0.0) },
                    premiereDaysAgo = premiereMs?.let { ((nowMs - it) / MS_PER_DAY).coerceAtLeast(0.0) },
                )
            }
            val played = hist?.playedEpisodes ?: 0
            val total = (hist?.totalEpisodes ?: 0).coerceAtLeast(played + epReleases.size)
            inputs.add(
                ContinuingSeriesInput(
                    title = seriesName,
                    isAnime = isAnime,
                    isFavorite = hist?.isFavorite == true,
                    lastPlayedDaysAgo = hist?.lastPlayedEpochMs?.let { ((nowMs - it) / MS_PER_DAY).coerceAtLeast(0.0) },
                    playedRegularEpisodes = played,
                    totalRegularEpisodes = total,
                    maxEpisodePlayCount = (hist?.maxPlayCount ?: 1).coerceAtLeast(1),
                    newRegularEpisodes = epReleases,
                    tags = tags,
                    libraryId = first.optString("ParentId").takeIf { it.isNotBlank() },
                ),
            )
            val runtimeMin = first.optLong("RunTimeTicks", 0L).takeIf { it > 0L }?.let { (it / TICKS_PER_MINUTE).toInt() }
            val imgType = if ((first.optJSONArray("ParentBackdropImageTags")?.length() ?: 0) > 0) "Backdrop/0" else "Primary"
            candidateMap[key] = RecommendationCandidate(
                id = seriesId,
                title = seriesName,
                mediaType = "series",
                genres = genres,
                tags = tags,
                tmdbId = JellyfinHistoryMapper.parseTmdbId(first.optJSONObject("ProviderIds")) ?: hist?.tmdbId,
                year = first.optInt("ProductionYear", 0).takeIf { it in 1900..2100 } ?: hist?.year,
                rating = first.optDouble("CommunityRating", 0.0).takeIf { it > 0.0 },
                episodeCount = total.takeIf { it > 0 },
                overview = first.optString("Overview").trim().takeIf { it.isNotBlank() },
                posterUrl = "$base/Items/$seriesId/Images/$imgType?maxWidth=780&api_key=$apiKey",
                originalLanguage = lang,
                isAnime = isAnime,
                isLocalLibrary = true,
                metadataSource = "local",
                libraryId = first.optString("ParentId").takeIf { it.isNotBlank() },
                episodeRuntimeMin = runtimeMin,
            )
        }
        return inputs to candidateMap
    }

    private fun parseCandidatesWithMeta(
        arr: JSONArray,
        base: String,
        apiKey: String,
        isNew: Boolean,
    ): List<RecommendationCandidate> {
        val baseParsed = JellyfinHistoryMapper.parseCandidates(arr, base, apiKey, isNew)
        val byId = LinkedHashMap<String, JSONObject>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("Id").trim()
            if (id.isNotBlank()) byId[id] = o
        }
        return baseParsed.map { c ->
            val obj = byId[c.id]
            val runtimeMin = obj?.optLong("RunTimeTicks", 0L)?.takeIf { it > 0L }?.let { (it / TICKS_PER_MINUTE).toInt() }
            val parentId = obj?.optString("ParentId")?.takeIf { it.isNotBlank() }
            c.copy(
                libraryId = parentId,
                episodeRuntimeMin = runtimeMin,
            )
        }
    }

    private fun buildSignature(catchUp: Int, local: Int, seerr: Int, history: Int): String =
        "v2:$catchUp:$local:$seerr:$history"

    private fun Int.ifZero(fallback: () -> Int): Int = if (this > 0) this else fallback()
}
