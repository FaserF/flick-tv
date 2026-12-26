package de.faserf.common

import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.recommendation.EveningPresetSelector
import de.faserf.recommendation.RatioQuotaSelector
import de.faserf.recommendation.RecommendationCandidate
import de.faserf.recommendation.RecommendationFilter
import de.faserf.recommendation.RecommendationGenreHelpers
import de.faserf.recommendation.RecommendationProfileConfig
import de.faserf.recommendation.RecommendationSourceMode
import de.faserf.recommendation.StreamHubRecommendationClient
import de.faserf.recommendation.TasteScorer
import de.faserf.recommendation.WatchDepthAnalyzer
import de.faserf.recommendation.WatchHistoryEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class SeerrWallpaperItem(
    val id: String,
    val title: String,
    val year: String,
    val rating: String,
    val genres: List<String>,
    val overview: String,
    val backdropUrl: String,
    val recommendedFor: String,
    val mediaType: String,
    val tmdbId: Int? = null,
    val reason: String = "",
    val source: String = "seerr",
    val libraryName: String = "",
    val jellyfinItemId: String = "",
    val logoUrl: String = "",
)

/**
 * Dynamic, zero-hardcoding Seerr recommendation wallpaper engine:
 * - Auto-detects the primary Seerr user (`/api/v1/user` first admin or `/api/v1/auth/me`)
 *   with optional manual override in Settings.
 * - Fetches trending/recommended movies & shows via StreamHub, Media Hub broker, OR direct Seerr API.
 * - Supports preset-filtered discovery via [EveningPresetSelector] and feeds on-device 16:9 overlays.
 */
object SeerrWallpaperEngine {
    private const val TMDB_BACKDROP_BASE = "https://image.tmdb.org/t/p/w1280"
    private const val CACHE_TTL_MS = 10 * 60 * 1000L

    private val http = FaserfHttpPool.client(connectTimeoutMs = 6_000, readTimeoutMs = 10_000)
    private val streamHubClient = StreamHubRecommendationClient(http)
    private val artworkResolver = SeerrArtworkResolver(http)

    @Volatile
    private var cachedUser: String? = null

    @Volatile
    private var cachedItems: List<SeerrWallpaperItem> = emptyList()

    @Volatile
    private var lastFetchMs: Long = 0L

    fun cleanMediaTitle(raw: String): String = artworkResolver.cleanMediaTitle(raw)

    suspend fun resolveArtworkUrl(cfg: FaserfRuntimeConfig, title: String): String? = withContext(Dispatchers.IO) {
        artworkResolver.resolve(cfg, title, cachedItems)
    }

    fun peekCached(): List<SeerrWallpaperItem> = cachedItems

    /**
     * Pure deterministic pipeline filtering, scoring, and quota-selecting recommendation candidates
     * via `de.faserf:recommendation-core`.
     */
    fun rankCandidatesForWallpaper(
        candidates: List<RecommendationCandidate>,
        history: List<WatchHistoryEntry>,
        profile: RecommendationProfileConfig,
        count: Int = 20,
        recommendedFor: String = "You",
    ): List<SeerrWallpaperItem> {
        val withArt = candidates.filter { !it.posterUrl.isNullOrBlank() }
        if (withArt.isEmpty()) return emptyList()
        val taste = WatchDepthAnalyzer.analyze(history, profile.excludedTags)
        val filtered = RecommendationFilter.filter(withArt, taste, profile)
        val ranked = TasteScorer.rank(filtered, taste, profile)
        val selected = RatioQuotaSelector.select(
            ranked = ranked,
            totalCount = count.coerceIn(1, 40),
            taste = taste,
            seriesRatioPct = profile.seriesRatioPct,
            animeRatioPct = profile.animeRatioPct,
        )
        return selected.map { r -> r.candidate.toWallpaperItem(recommendedFor, r.candidate.reason) }
    }

    fun filterByPreset(
        items: List<SeerrWallpaperItem>,
        presetId: String,
    ): List<SeerrWallpaperItem> {
        val preset = EveningPresetSelector.findPreset(presetId)
        return items.filter { EveningPresetSelector.matches(it.toCandidate(), preset) }
    }

    /**
     * Deterministic primary-first merge for hero wallpaper carousels:
     * 1. Primary AI / StreamHub picks
     * 2. Local Jellyfin plugin recommendations (`JellyfinRecommendationEngine`)
     * 3. Ambient wallpaper pool (fallback / supplement only)
     */
    fun mergeRecommendationPool(
        primaryRecs: List<SeerrWallpaperItem>,
        jellyfinPluginRecs: List<SeerrWallpaperItem>,
        ambientPool: List<SeerrWallpaperItem>,
        limit: Int = 24,
    ): List<SeerrWallpaperItem> {
        val seenKeys = HashSet<String>()
        val result = ArrayList<SeerrWallpaperItem>(limit.coerceAtLeast(1))
        fun addUnique(items: List<SeerrWallpaperItem>) {
            for (item in items) {
                if (result.size >= limit) return
                val url = item.backdropUrl.trim()
                if (url.isBlank()) continue
                val tmdbKey = item.tmdbId?.let { "tmdb:${item.mediaType.lowercase(Locale.ROOT)}:$it" }
                val titleKey = "title:${item.title.trim().lowercase(Locale.ROOT)}:$url"
                val urlKey = "url:$url"
                if (tmdbKey != null && !seenKeys.add(tmdbKey)) continue
                if (!seenKeys.add(urlKey)) continue
                seenKeys.add(titleKey)
                result.add(item)
            }
        }
        addUnique(primaryRecs)
        addUnique(jellyfinPluginRecs)
        addUnique(ambientPool)
        return result
    }

    /** Maps a [JellyfinRecItem] from the Jellyfin/StreamHub recommendation engine into a hero item. */
    fun jellyfinRecToWallpaperItem(rec: JellyfinRecItem, recommendedFor: String = "You"): SeerrWallpaperItem? {
        val art = normalizeArtworkUrl(rec.backdropUrl.trim())
        if (art.isBlank()) return null
        return SeerrWallpaperItem(
            id = "jf_${rec.id}",
            title = rec.title.trim(),
            year = rec.year.trim(),
            rating = rec.imdb.trim(),
            genres = rec.genres.take(2),
            overview = rec.subtitle.trim().ifBlank { rec.reasonTag.trim() },
            backdropUrl = art,
            recommendedFor = recommendedFor,
            mediaType = rec.mediaType.lowercase(Locale.ROOT).ifBlank { "movie" },
            reason = rec.reasonTag.trim(),
            source = rec.source.ifBlank { "jellyfin" },
            jellyfinItemId = rec.id.trim(),
        )
    }

    /** Cross-matches items against [JellyfinLibraryIndex] so anything already in Jellyfin shows its library badge. */
    fun enrichWithJellyfinLibrary(
        items: List<SeerrWallpaperItem>,
        index: JellyfinLibraryIndex,
    ): List<SeerrWallpaperItem> = items.map { item ->
        val match = index.find(item)
        when {
            match != null -> item.copy(
                source = "jellyfin",
                jellyfinItemId = match.itemId,
                libraryName = match.libraryName.ifBlank { item.libraryName },
            )
            item.jellyfinItemId.isNotBlank() || item.source.equals("jellyfin", ignoreCase = true) || item.source.equals("local", ignoreCase = true) ->
                item.copy(source = "jellyfin")
            else -> item
        }
    }

    internal fun fetchDiscoveryItems(cfg: FaserfRuntimeConfig, limit: Int = 20): List<SeerrWallpaperItem> {
        val user = resolvePrimaryUser(cfg)
        return fetchDirectSeerr(cfg, user)
            .ifEmpty { fetchViaMediaHub(cfg, user) }
            .take(limit.coerceIn(1, 40))
    }

    suspend fun fetchRecommendations(
        cfg: FaserfRuntimeConfig,
        forceRefresh: Boolean = false,
        count: Int = 20,
    ): List<SeerrWallpaperItem> = withContext(Dispatchers.IO) {
        val jfBase = cfg.jellyfinUrl.trimEnd('/')
        val jfKey = cfg.jellyfinApiKey.trim()
        val hasJellyfin = jfBase.isNotBlank() && jfKey.isNotBlank()
        if (!cfg.seerrConnected && !hasJellyfin) return@withContext emptyList()
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedItems.isNotEmpty() && (now - lastFetchMs) < CACHE_TTL_MS) {
            return@withContext cachedItems
        }

        val profile = cfg.recommendation.toProfileConfig()
        val primaryUser = resolvePrimaryUser(cfg)
        val targetCount = count.coerceIn(1, 40)
        val jfUserId = if (hasJellyfin) JellyfinHistoryMapper.resolveUserId(http, jfBase, jfKey) else null
        val jfIndex = if (jfUserId != null) {
            JellyfinLibraryIndexLookup.fetchIndex(http, jfBase, jfKey, jfUserId, forceRefresh = forceRefresh)
        } else {
            JellyfinLibraryIndex()
        }

        val cachedJfItems = JellyfinRecommendationEngine.peekCached()
            .ifEmpty {
                if (hasJellyfin) {
                    runCatching { JellyfinRecommendationEngine.fetchRecommendations(cfg, forceRefresh = false) }
                        .getOrDefault(emptyList())
                } else emptyList()
            }
            .mapNotNull { jellyfinRecToWallpaperItem(it, primaryUser) }
            .let { enrichWithJellyfinLibrary(it, jfIndex) }

        if (jfUserId != null && (profile.sourceMode == RecommendationSourceMode.HYBRID || profile.sourceMode == RecommendationSourceMode.STREAMHUB)) {
            val streamHubItems = streamHubClient.generate(jfBase, jfUserId, targetCount, profile, jfKey)
                .onFailure { err -> FaserfLogger.d("SeerrWallpaper", "StreamHub unavailable, falling back: ${err.message}") }
                .getOrNull()
                .orEmpty()
                .mapNotNull { candidate ->
                    val art = normalizeArtworkUrl(candidate.posterUrl.orEmpty())
                    if (art.isBlank()) null else candidate.copy(posterUrl = art).toWallpaperItem(primaryUser, candidate.reason)
                }
                .let { enrichWithJellyfinLibrary(it, jfIndex) }
            if (streamHubItems.isNotEmpty()) {
                val merged = mergeRecommendationPool(streamHubItems, cachedJfItems, emptyList(), targetCount)
                cachedItems = merged
                lastFetchMs = now
                FaserfLogger.i("SeerrWallpaper", "Loaded ${merged.size} StreamHub+Jellyfin wallpaper picks for '$primaryUser'")
                return@withContext merged
            }
            if (profile.sourceMode == RecommendationSourceMode.STREAMHUB && cachedJfItems.isEmpty()) {
                return@withContext cachedItems
            }
        }

        val history = if (jfUserId != null && profile.sourceMode != RecommendationSourceMode.SEERR) {
            JellyfinHistoryMapper.fetchWatchHistory(http, jfBase, jfKey, jfUserId)
        } else {
            emptyList()
        }
        val seerrItems = if (cfg.seerrConnected) {
            fetchDirectSeerr(cfg, primaryUser)
                .ifEmpty { fetchViaMediaHub(cfg, primaryUser) }
                .let { enrichWithJellyfinLibrary(it, jfIndex) }
        } else {
            emptyList()
        }
        val seerrCandidates = seerrItems.map { it.toCandidate() }
        val localCandidates = if (jfUserId != null) {
            val fields = "Genres,Tags,CommunityRating,ProductionYear,Overview,OriginalLanguage,Path,ProviderIds,RecursiveItemCount"
            val arr = JellyfinHistoryMapper.getJsonObjectArray(
                http,
                "$jfBase/Users/$jfUserId/Items?Filters=IsUnplayed&Recursive=true&IncludeItemTypes=Movie,Series&SortBy=CommunityRating,Random&SortOrder=Descending&Limit=50&Fields=$fields",
                jfKey,
            )
            JellyfinHistoryMapper.parseCandidates(arr, jfBase, jfKey, isNew = false)
        } else {
            emptyList()
        }
        val pool = (localCandidates + seerrCandidates).distinctBy { it.tmdbId?.let { id -> "${it.mediaType}:$id" } ?: it.id }
        val rankedItems = enrichWithJellyfinLibrary(
            rankCandidatesForWallpaper(pool, history, profile, targetCount, primaryUser),
            jfIndex,
        )
        val (ownedPicks, discoverPicks) = rankedItems.partition { it.source.equals("jellyfin", true) || it.source.equals("streamhub", true) || it.source.equals("ai", true) }
        val items = mergeRecommendationPool(
            primaryRecs = ownedPicks + discoverPicks,
            jellyfinPluginRecs = cachedJfItems,
            ambientPool = seerrItems,
            limit = targetCount,
        )
        if (items.isNotEmpty()) {
            cachedItems = items
            lastFetchMs = now
            FaserfLogger.i("SeerrWallpaper", "Loaded ${items.size} recommendation wallpapers for '$primaryUser' (mode=${profile.sourceMode.wireValue})")
        }
        items.ifEmpty { cachedItems }
    }

    private fun RecommendationCandidate.toWallpaperItem(user: String, reasonText: String): SeerrWallpaperItem =
        SeerrWallpaperItem(
            id = id,
            title = title,
            year = year?.toString().orEmpty(),
            rating = rating?.takeIf { it > 0.0 }?.let { String.format(Locale.US, "%.1f", it) }.orEmpty(),
            genres = genres.take(2),
            overview = overview.orEmpty(),
            backdropUrl = normalizeArtworkUrl(posterUrl.orEmpty()),
            recommendedFor = user,
            mediaType = mediaType,
            tmdbId = tmdbId,
            reason = reasonText,
            source = metadataSource,
        )

    private fun SeerrWallpaperItem.toCandidate(): RecommendationCandidate = RecommendationCandidate(
        id = id,
        title = title,
        mediaType = mediaType,
        genres = genres,
        tmdbId = tmdbId,
        year = year.toIntOrNull(),
        rating = rating.toDoubleOrNull(),
        overview = overview.takeIf { it.isNotBlank() },
        posterUrl = backdropUrl,
        reason = reason,
        metadataSource = source,
    )

    private fun normalizeArtworkUrl(raw: String): String = when {
        raw.startsWith("http") -> raw
        raw.startsWith("/") -> "$TMDB_BACKDROP_BASE$raw"
        else -> ""
    }

    private fun resolvePrimaryUser(cfg: FaserfRuntimeConfig): String {
        cfg.seerrUserOverride.trim().takeIf { it.isNotBlank() }?.let { return it }
        cachedUser?.takeIf { it.isNotBlank() }?.let { return it }
        val base = cfg.seerrUrl.trimEnd('/')
        val key = cfg.seerrApiKey.trim()
        if (base.isNotBlank() && key.isNotBlank()) {
            val detected = runCatching {
                val req = Request.Builder()
                    .url("$base/api/v1/user?take=10")
                    .header("X-Api-Key", key)
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val results = JSONObject(resp.body?.string().orEmpty()).optJSONArray("results") ?: return@use null
                    var fallbackName = ""
                    for (i in 0 until results.length()) {
                        val u = results.optJSONObject(i) ?: continue
                        val display = u.optString("displayName")
                            .ifBlank { u.optString("username") }
                            .ifBlank { u.optString("jellyfinUsername") }
                            .ifBlank { u.optString("email").substringBefore('@') }
                            .trim()
                        if (display.isNotBlank() && fallbackName.isBlank()) fallbackName = display
                        val perms = u.optInt("permissions", 0)
                        if (display.isNotBlank() && (perms and 2) != 0) return@use display
                    }
                    fallbackName.ifBlank { null }
                }
            }.onFailure { err ->
                FaserfLogger.d("SeerrWallpaper", "Primary user detection failed: ${err.message}")
            }.getOrNull()
            if (!detected.isNullOrBlank()) {
                cachedUser = detected
                return detected
            }
        }
        return "You"
    }

    private fun fetchDirectSeerr(cfg: FaserfRuntimeConfig, user: String): List<SeerrWallpaperItem> {
        val base = cfg.seerrUrl.trimEnd('/')
        val key = cfg.seerrApiKey.trim()
        if (base.isBlank() || key.isBlank()) return emptyList()
        val endpoints = listOf(
            "$base/api/v1/discover/trending?page=1",
            "$base/api/v1/discover/movies?page=1",
            "$base/api/v1/discover/tv?page=1",
        )
        for (url in endpoints) {
            val items = runCatching {
                val req = Request.Builder().url(url).header("X-Api-Key", key).build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use emptyList()
                    parseSeerrResults(JSONObject(resp.body?.string().orEmpty()).optJSONArray("results"), user)
                }
            }.onFailure { FaserfLogger.d("SeerrWallpaper", "Direct Seerr fetch failed ($url): ${it.message}") }
                .getOrDefault(emptyList())
            if (items.isNotEmpty()) return items
        }
        return emptyList()
    }

    private fun fetchViaMediaHub(cfg: FaserfRuntimeConfig, user: String): List<SeerrWallpaperItem> {
        val base = cfg.mediaHubUrl.trimEnd('/')
        if (base.isBlank()) return emptyList()
        return runCatching {
            val b = Request.Builder().url("$base/api/v1/ecosystem/seerr/discover?kind=trending")
            if (cfg.mediaHubToken.isNotBlank()) b.header("Authorization", "Bearer ${cfg.mediaHubToken}")
            http.newCall(b.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                parseSeerrResults(JSONObject(resp.body?.string().orEmpty()).optJSONArray("results"), user)
            }
        }.onFailure { FaserfLogger.d("SeerrWallpaper", "Media Hub Seerr fetch skipped: ${it.message}") }
            .getOrDefault(emptyList())
    }

    private fun parseSeerrResults(arr: JSONArray?, user: String): List<SeerrWallpaperItem> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val mediaType = o.optString("mediaType", o.optString("media_type", "movie"))
                if (mediaType == "person") continue
                val title = o.optString("title")
                    .ifBlank { o.optString("name") }
                    .ifBlank { o.optString("originalTitle") }
                    .trim()
                if (title.isBlank()) continue
                val rawBackdrop = o.optString("backdropPath")
                    .ifBlank { o.optString("backdrop_url") }
                    .ifBlank { o.optString("posterPath") }
                    .ifBlank { o.optString("poster_url") }
                val backdropUrl = when {
                    rawBackdrop.startsWith("http") -> rawBackdrop
                    rawBackdrop.startsWith("/") -> "$TMDB_BACKDROP_BASE$rawBackdrop"
                    else -> continue
                }
                val date = o.optString("releaseDate").ifBlank { o.optString("firstAirDate") }
                val year = date.take(4).takeIf { it.length == 4 }.orEmpty()
                val vote = o.optDouble("voteAverage", o.optDouble("rating", 0.0))
                val rating = if (vote > 0.0) String.format(Locale.US, "%.1f", vote) else ""
                val gIds = o.optJSONArray("genreIds") ?: JSONArray()
                val genreIntIds = (0 until gIds.length()).map { gIds.optInt(it) }
                val genres = RecommendationGenreHelpers.mapTmdbGenreIds(genreIntIds).take(2)
                val tmdbId = o.optInt("id", 0).takeIf { it > 0 }
                val mediaInfo = o.optJSONObject("mediaInfo")
                val status = mediaInfo?.optInt("status", 0) ?: 0
                val jfMediaId = mediaInfo?.optString("jellyfinMediaId").orEmpty()
                    .ifBlank { mediaInfo?.optString("jellyfinMediaId4k").orEmpty() }
                    .trim()
                val isOwnedInJellyfin = status == 5 || status == 4 || jfMediaId.isNotBlank()
                add(
                    SeerrWallpaperItem(
                        id = if (isOwnedInJellyfin && jfMediaId.isNotBlank()) "jf_$jfMediaId" else "${mediaType}_${tmdbId ?: i}",
                        title = title,
                        year = year,
                        rating = rating,
                        genres = genres,
                        overview = o.optString("overview").trim(),
                        backdropUrl = backdropUrl,
                        recommendedFor = user,
                        mediaType = mediaType,
                        tmdbId = tmdbId,
                        source = if (isOwnedInJellyfin) "jellyfin" else "seerr",
                        jellyfinItemId = jfMediaId,
                    ),
                )
            }
        }.take(20)
    }

    fun clearCache() {
        cachedUser = null
        cachedItems = emptyList()
        lastFetchMs = 0L
        JellyfinLibraryIndexLookup.clearCache()
    }
}
