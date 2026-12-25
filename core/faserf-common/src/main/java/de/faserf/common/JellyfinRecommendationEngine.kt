// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.recommendation.EveningPreset
import de.faserf.recommendation.EveningPresetSelector
import de.faserf.recommendation.RatioQuotaSelector
import de.faserf.recommendation.RecommendationCandidate
import de.faserf.recommendation.RecommendationFilter
import de.faserf.recommendation.RecommendationProfileConfig
import de.faserf.recommendation.RecommendationSourceMode
import de.faserf.recommendation.StreamHubRecommendationClient
import de.faserf.recommendation.SwrCacheState
import de.faserf.recommendation.SwrRecommendationDiskCache
import de.faserf.recommendation.TasteScorer
import de.faserf.recommendation.WatchDepthAnalyzer
import de.faserf.recommendation.WatchHistoryEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.util.Locale

data class JellyfinRecItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val year: String = "",
    val imdb: String = "",
    val rottenTomatoes: String = "",
    val qualityTag: String = "",
    val backdropUrl: String = "",
    val reasonTag: String = "",
    val isNew: Boolean = false,
    val mediaType: String = "Movie",
    val genres: List<String> = emptyList(),
    val score: Double = 0.0,
    val isAnime: Boolean = false,
    val isLocalLibrary: Boolean = true,
    val source: String = "local",
    val episodeCount: Int? = null,
    val episodeRuntimeMin: Int? = null,
    val newRegularEpisodeCount: Int = 0,
    val hasNewEpisodesWithin30d: Boolean = false,
    val voteCount: Int? = null,
)

/**
 * Personalized Jellyfin recommendation engine powered by `de.faserf:recommendation-core`:
 * - StreamHub plugin primary path (`Generate`, `Evening`, `Digest`) with SWR disk caching
 *   (`evening_feed_cache_v2.json`: 24h fresh TTL, 7d stale TTL).
 * - 100%-compatible native on-device 3-rail fallback (`ContinuingSeriesDetector`,
 *   `ProportionalLibraryWeighter`, `TasteScorer`, `RatioQuotaSelector`, Seerr discovery).
 * - Zero-token evening preset filtering via [EveningPresetSelector].
 */
object JellyfinRecommendationEngine {
    const val DEFAULT_TV_CLIENT = "org.jellyfin.androidtv"
    const val DEFAULT_PHONE_CLIENT = "org.jellyfin.mobile"
    const val EVENING_CACHE_FILE_NAME = "evening_feed_cache_v2.json"
    const val EVENING_FRESH_TTL_MS = 24 * 60 * 60 * 1000L
    const val EVENING_STALE_TTL_MS = 7 * 24 * 60 * 60 * 1000L

    private const val CACHE_TTL_MS = 15 * 60 * 1000L
    private const val DIGEST_CACHE_KEY = "weekly_digest"

    private val http = FaserfHttpPool.client(connectTimeoutMs = 5_000, readTimeoutMs = 8_000)
    private val streamHubClient = StreamHubRecommendationClient(http)

    @Volatile
    private var cachedUserId: String? = null

    @Volatile
    private var cachedItems: List<JellyfinRecItem> = emptyList()

    @Volatile
    private var lastFetchMs: Long = 0L

    @Volatile
    private var defaultDiskCache: SwrRecommendationDiskCache? = null

    fun configureDiskCache(filesDir: File) {
        defaultDiskCache = SwrRecommendationDiskCache(
            cacheFile = File(filesDir, EVENING_CACHE_FILE_NAME),
            defaultFreshTtlMs = EVENING_FRESH_TTL_MS,
            defaultStaleTtlMs = EVENING_STALE_TTL_MS,
        )
    }

    private fun resolveDiskCache(filesDir: File?): SwrRecommendationDiskCache? =
        if (filesDir != null) {
            SwrRecommendationDiskCache(
                cacheFile = File(filesDir, EVENING_CACHE_FILE_NAME),
                defaultFreshTtlMs = EVENING_FRESH_TTL_MS,
                defaultStaleTtlMs = EVENING_STALE_TTL_MS,
            )
        } else {
            defaultDiskCache
        }

    fun resolveClientPackage(cfg: FaserfRuntimeConfig, isPhone: Boolean): String =
        cfg.jellyfinClientPackage.trim().ifBlank {
            if (isPhone) DEFAULT_PHONE_CLIENT else DEFAULT_TV_CLIENT
        }

    fun availableEveningPresets(): List<EveningPreset> = EveningPresetSelector.PRESETS

    fun filterEveningFeedByPreset(feed: EveningFeedResult, presetId: String): EveningFeedResult {
        val preset = EveningPresetSelector.findPreset(presetId)
        val filterItems: (List<JellyfinRecItem>) -> List<JellyfinRecItem> = { list ->
            list.filter { EveningPresetSelector.matches(it.toCandidate(), preset) }
        }
        return feed.copy(
            presetId = preset.id,
            catchUpNewEpisodes = filterItems(feed.catchUpNewEpisodes),
            localLibraryPicks = filterItems(feed.localLibraryPicks),
            seerrDiscoveryPicks = filterItems(feed.seerrDiscoveryPicks),
        )
    }

    fun peekCached(): List<JellyfinRecItem> = cachedItems

    fun peekCachedEveningFeed(
        presetId: String = "all",
        filesDir: File? = null,
        expectedSignature: String? = null,
    ): EveningFeedResult? {
        val cache = resolveDiskCache(filesDir) ?: return null
        val key = eveningCacheKey(presetId)
        val snap = cache.get(key, expectedSignature) ?: return null
        if (snap.state == SwrCacheState.EXPIRED) return null
        return EveningFeedResult.fromJson(
            raw = snap.payloadJson,
            fromCache = true,
            stale = snap.state != SwrCacheState.FRESH,
        )
    }

    fun clearCache(filesDir: File? = null) {
        cachedUserId = null
        cachedItems = emptyList()
        lastFetchMs = 0L
        resolveDiskCache(filesDir)?.clear()
    }

    suspend fun fetchEveningFeed(
        cfg: FaserfRuntimeConfig,
        presetId: String = "all",
        limit: Int = 20,
        forceRefresh: Boolean = false,
        filesDir: File? = null,
        expectedSignature: String? = null,
    ): EveningFeedResult = withContext(Dispatchers.IO) {
        val normalizedPreset = EveningPresetSelector.findPreset(presetId).id
        val cache = resolveDiskCache(filesDir)
        val cacheKey = eveningCacheKey(normalizedPreset)
        val cachedSnap = cache?.get(cacheKey, expectedSignature)
        val cachedFeed = cachedSnap
            ?.takeIf { it.state != SwrCacheState.EXPIRED }
            ?.let { EveningFeedResult.fromJson(it.payloadJson, fromCache = true, stale = it.state != SwrCacheState.FRESH) }

        if (!forceRefresh && cachedFeed != null && !cachedFeed.stale) {
            return@withContext cachedFeed
        }

        val base = cfg.jellyfinUrl.trimEnd('/')
        val key = cfg.jellyfinApiKey.trim()
        val hasJellyfin = base.isNotBlank() && key.isNotBlank()
        if (!hasJellyfin && !cfg.seerrConnected) {
            return@withContext cachedFeed ?: EveningFeedResult(presetId = normalizedPreset)
        }

        val profile = cfg.recommendation.toProfileConfig()
        val targetLimit = limit.coerceIn(1, 30)
        val userId = if (hasJellyfin) resolveUserId(base, key) else null

        if (userId != null && (profile.sourceMode == RecommendationSourceMode.HYBRID || profile.sourceMode == RecommendationSourceMode.STREAMHUB)) {
            val remote = streamHubClient.fetchEveningFeed(base, userId, normalizedPreset, targetLimit, key)
                .onFailure { err -> FaserfLogger.d("JellyfinRecs", "StreamHub Evening API unavailable, using fallback: ${err.message}") }
                .getOrNull()
            if (remote != null && (remote.items.isNotEmpty() || remote.continuingItems.isNotEmpty())) {
                val seerrExtra = if (remote.items.none { !it.isLocalLibrary } && cfg.seerrConnected) {
                    SeerrWallpaperEngine.fetchDiscoveryItems(cfg, limit = targetLimit).map { s ->
                        JellyfinRecItem(
                            id = s.id,
                            title = s.title,
                            subtitle = s.overview.take(90),
                            year = s.year,
                            imdb = s.rating,
                            backdropUrl = s.backdropUrl,
                            reasonTag = s.reason.ifBlank { "DISCOVER" },
                            mediaType = if (s.mediaType.equals("movie", ignoreCase = true)) "Movie" else "Series",
                            genres = s.genres,
                            isLocalLibrary = false,
                            source = "seerr",
                        )
                    }
                } else {
                    emptyList()
                }
                val result = remote.toResult(seerrExtra)
                cache?.put(cacheKey, result.toJson(), result.signature, EVENING_FRESH_TTL_MS, EVENING_STALE_TTL_MS)
                return@withContext result
            }
            if (profile.sourceMode == RecommendationSourceMode.STREAMHUB) {
                return@withContext cachedFeed ?: EveningFeedResult(presetId = normalizedPreset, source = "streamhub")
            }
        }

        val fallback = EveningFeedFallbackBuilder.fetchAndBuild(http, cfg, userId, normalizedPreset, targetLimit)
        if (!fallback.isEmpty) {
            cache?.put(cacheKey, fallback.toJson(), fallback.signature, EVENING_FRESH_TTL_MS, EVENING_STALE_TTL_MS)
            return@withContext fallback
        }
        cachedFeed ?: fallback
    }

    suspend fun fetchWeeklyDigest(
        cfg: FaserfRuntimeConfig,
        forceRefresh: Boolean = false,
        filesDir: File? = null,
    ): WeeklyDigestResult? = withContext(Dispatchers.IO) {
        val cache = resolveDiskCache(filesDir)
        val snap = cache?.get(DIGEST_CACHE_KEY)
        val cachedDigest = snap
            ?.takeIf { it.state != SwrCacheState.EXPIRED }
            ?.let { WeeklyDigestResult.fromJson(it.payloadJson, fromCache = true, stale = it.state != SwrCacheState.FRESH) }

        if (!forceRefresh && cachedDigest != null && !cachedDigest.stale) {
            return@withContext cachedDigest
        }

        val base = cfg.jellyfinUrl.trimEnd('/')
        val key = cfg.jellyfinApiKey.trim()
        if (base.isBlank() || key.isBlank()) return@withContext cachedDigest

        val userId = resolveUserId(base, key) ?: return@withContext cachedDigest
        val remote = streamHubClient.fetchWeeklyDigest(base, userId, key)
            .onFailure { err -> FaserfLogger.d("JellyfinRecs", "StreamHub Digest API unavailable: ${err.message}") }
            .getOrNull()
        if (remote != null && (remote.title.isNotBlank() || remote.items.isNotEmpty())) {
            val result = WeeklyDigestResult.fromPayload(remote, source = "streamhub")
            cache?.put(DIGEST_CACHE_KEY, result.toJson(), remote.generatedAtIso.orEmpty(), EVENING_FRESH_TTL_MS, EVENING_STALE_TTL_MS)
            return@withContext result
        }
        cachedDigest
    }

    suspend fun fetchRecommendations(
        cfg: FaserfRuntimeConfig,
        forceRefresh: Boolean = false,
        limit: Int = 16,
    ): List<JellyfinRecItem> = withContext(Dispatchers.IO) {
        val base = cfg.jellyfinUrl.trimEnd('/')
        val key = cfg.jellyfinApiKey.trim()
        if (base.isBlank() || key.isBlank()) return@withContext emptyList()
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedItems.isNotEmpty() && (now - lastFetchMs) < CACHE_TTL_MS) {
            return@withContext cachedItems
        }

        val userId = resolveUserId(base, key)
        if (userId == null) {
            FaserfLogger.i("JellyfinRecs", "No Jellyfin user resolved from $base")
            return@withContext cachedItems
        }
        val profile = cfg.recommendation.toProfileConfig()
        val targetLimit = limit.coerceIn(1, 30)

        if (profile.sourceMode == RecommendationSourceMode.HYBRID || profile.sourceMode == RecommendationSourceMode.STREAMHUB) {
            val remote = streamHubClient.generate(base, userId, targetLimit, profile, key)
                .onFailure { err -> FaserfLogger.d("JellyfinRecs", "StreamHub API unavailable, using local fallback: ${err.message}") }
                .getOrNull()
                .orEmpty()
                .map { it.toJellyfinRecItem() }
            if (remote.isNotEmpty()) {
                cachedItems = remote
                lastFetchMs = now
                FaserfLogger.i("JellyfinRecs", "Loaded ${remote.size} StreamHub recommendations")
                return@withContext remote
            }
            if (profile.sourceMode == RecommendationSourceMode.STREAMHUB) {
                return@withContext cachedItems
            }
        }

        val fields = "Genres,Tags,CommunityRating,CriticRating,ProductionYear,Overview,MediaStreams,OriginalLanguage,Path,ProviderIds,RecursiveItemCount"
        val latestArr = JellyfinHistoryMapper.getJsonArray(
            http,
            "$base/Users/$userId/Items/Latest?Limit=15&IncludeItemTypes=Movie,Series&Fields=$fields",
            key,
        ).let { arr ->
            if (arr.length() > 0) arr else JellyfinHistoryMapper.getJsonObjectArray(
                http,
                "$base/Items?Recursive=true&IncludeItemTypes=Movie,Series&SortBy=DateCreated&SortOrder=Descending&Limit=16&Fields=$fields",
                key,
            )
        }
        val catalogArr = JellyfinHistoryMapper.getJsonObjectArray(
            http,
            "$base/Users/$userId/Items?Filters=IsUnplayed&Recursive=true&IncludeItemTypes=Movie,Series&SortBy=CommunityRating,Random&SortOrder=Descending&Limit=60&Fields=$fields",
            key,
        )
        val history = JellyfinHistoryMapper.fetchWatchHistory(http, base, key, userId)
        val candidates = (
            JellyfinHistoryMapper.parseCandidates(latestArr, base, key, isNew = true) +
                JellyfinHistoryMapper.parseCandidates(catalogArr, base, key, isNew = false)
            ).distinctBy { it.id }

        val localRanked = rankWithCore(candidates, history, profile, targetLimit)
        if (localRanked.isNotEmpty()) {
            cachedItems = localRanked
            lastFetchMs = now
            FaserfLogger.i("JellyfinRecs", "Loaded ${localRanked.size} local recommendation-core picks")
        }
        localRanked.ifEmpty { cachedItems }
    }

    internal fun rankWithCore(
        candidates: List<RecommendationCandidate>,
        history: List<WatchHistoryEntry>,
        profile: RecommendationProfileConfig,
        limit: Int,
    ): List<JellyfinRecItem> {
        val taste = WatchDepthAnalyzer.analyze(history, profile.excludedTags)
        val filtered = RecommendationFilter.filter(candidates, taste, profile)
        val ranked = TasteScorer.rank(filtered, taste, profile)
        val selected = RatioQuotaSelector.select(
            ranked = ranked,
            totalCount = limit.coerceIn(1, 30),
            taste = taste,
            seriesRatioPct = profile.seriesRatioPct,
            animeRatioPct = profile.animeRatioPct,
        )
        return selected.map { r ->
            val topGenre = r.candidate.genres.firstOrNull()?.uppercase(Locale.ROOT)
            val reason = when {
                r.candidate.reason.equals("NEW", ignoreCase = true) -> "NEW"
                r.genreAffinity >= 0.35 && topGenre != null -> "BECAUSE $topGenre"
                else -> "FOR YOU"
            }
            r.candidate.toJellyfinRecItem(overrideReason = reason, score = r.score)
        }
    }

    private fun resolveUserId(base: String, apiKey: String): String? {
        cachedUserId?.takeIf { it.isNotBlank() }?.let { return it }
        return JellyfinHistoryMapper.resolveUserId(http, base, apiKey)?.also { cachedUserId = it }
    }

    private fun eveningCacheKey(presetId: String): String =
        "evening_${EveningPresetSelector.findPreset(presetId).id}"

    internal fun parseItems(arr: JSONArray, base: String, apiKey: String, isNew: Boolean): List<JellyfinRecItem> = buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("Id").trim()
            val name = o.optString("Name").trim()
            if (id.isBlank() || name.isBlank()) continue
            val community = o.optDouble("CommunityRating", 0.0)
            val imdb = if (community > 0.0) String.format(Locale.US, "%.1f", community) else ""
            val critic = o.optDouble("CriticRating", -1.0)
            val rt = if (critic >= 0.0) "${critic.toInt()}%" else ""
            val yearInt = o.optInt("ProductionYear", 0)
            val year = if (yearInt in 1900..2100) yearInt.toString() else ""
            val gArr = o.optJSONArray("Genres") ?: JSONArray()
            val genres = (0 until gArr.length()).mapNotNull { gArr.optString(it).takeIf(String::isNotBlank) }
            val hasBackdrop = (o.optJSONArray("BackdropImageTags")?.length() ?: 0) > 0
            val imgType = if (hasBackdrop) "Backdrop/0" else "Primary"
            val backdropUrl = "$base/Items/$id/Images/$imgType?maxWidth=780&api_key=$apiKey"
            val quality = extractQuality(o.optJSONArray("MediaStreams"))
            add(
                JellyfinRecItem(
                    id = id,
                    title = name,
                    subtitle = o.optString("Overview").trim().take(90),
                    year = year,
                    imdb = imdb,
                    rottenTomatoes = rt,
                    qualityTag = quality,
                    backdropUrl = backdropUrl,
                    reasonTag = if (isNew) "NEW" else "FOR YOU",
                    isNew = isNew,
                    mediaType = o.optString("Type", "Movie"),
                    genres = genres,
                ),
            )
        }
    }

    private fun extractQuality(streams: JSONArray?): String {
        if (streams == null) return ""
        for (i in 0 until streams.length()) {
            val s = streams.optJSONObject(i) ?: continue
            if (!s.optString("Type").equals("Video", ignoreCase = true)) continue
            val width = s.optInt("Width", 0)
            val hdr = s.optString("VideoRange").contains("HDR", true) || s.optString("VideoRangeType").contains("DOVI", true)
            if (width >= 3800) return if (hdr) "4K HDR" else "4K"
            if (width >= 1900 && hdr) return "HDR"
        }
        return ""
    }
}
