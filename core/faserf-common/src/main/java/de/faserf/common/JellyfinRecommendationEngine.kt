package de.faserf.common

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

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
)

/**
 * Personalized Jellyfin recommendation engine implementing the canonical
 * Stream Hub AI hybrid scoring contract (40% Latest + 60% Watch-History Genre-Affinity Back-Catalog).
 * Also resolves the configurable Jellyfin client package (default official, override e.g. Plezy).
 */
object JellyfinRecommendationEngine {
    const val DEFAULT_TV_CLIENT = "org.jellyfin.androidtv"
    const val DEFAULT_PHONE_CLIENT = "org.jellyfin.mobile"

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var cachedUserId: String? = null

    @Volatile
    private var cachedItems: List<JellyfinRecItem> = emptyList()

    @Volatile
    private var lastFetchMs: Long = 0L

    private const val CACHE_TTL_MS = 15 * 60 * 1000L

    fun resolveClientPackage(cfg: FaserfRuntimeConfig, isPhone: Boolean): String =
        cfg.jellyfinClientPackage.trim().ifBlank {
            if (isPhone) DEFAULT_PHONE_CLIENT else DEFAULT_TV_CLIENT
        }

    fun peekCached(): List<JellyfinRecItem> = cachedItems

    fun clearCache() {
        cachedUserId = null
        cachedItems = emptyList()
        lastFetchMs = 0L
    }

    /**
     * Pure deterministic scorer & blender:
     * - 40% fresh arrivals (`latest`)
     * - 60% taste-matched back-catalog (`catalog`) ranked by watched-genre affinity + community/critic ratings
     * - Deduplicates by item id & caps consecutive same-genre saturation.
     */
    fun scoreAndBlend(
        latest: List<JellyfinRecItem>,
        catalog: List<JellyfinRecItem>,
        watchedGenres: Map<String, Int>,
        limit: Int = 16,
    ): List<JellyfinRecItem> {
        val targetTotal = limit.coerceIn(1, 30)
        val newQuota = ((targetTotal * 0.4).toInt()).coerceAtLeast(1)
        val maxWeight = watchedGenres.values.maxOrNull()?.coerceAtLeast(1) ?: 1

        fun score(item: JellyfinRecItem): Double {
            val genreBoost = item.genres.maxOfOrNull { g ->
                (watchedGenres[g.lowercase(Locale.ROOT)] ?: 0).toDouble() / maxWeight
            } ?: 0.0
            val imdbScore = item.imdb.toDoubleOrNull()?.div(10.0) ?: 0.5
            val rtScore = item.rottenTomatoes.removeSuffix("%").toDoubleOrNull()?.div(100.0) ?: imdbScore
            return (genreBoost * 0.55) + (imdbScore * 0.25) + (rtScore * 0.20)
        }

        val seen = LinkedHashSet<String>()
        val result = mutableListOf<JellyfinRecItem>()

        latest.distinctBy { it.id }
            .sortedByDescending { score(it) }
            .take(newQuota)
            .forEach { item ->
                if (seen.add(item.id)) {
                    result.add(item.copy(isNew = true, reasonTag = item.reasonTag.ifBlank { "NEW" }, score = score(item)))
                }
            }

        val remainingQuota = (targetTotal - result.size).coerceAtLeast(0)
        val genreCounts = mutableMapOf<String, Int>()
        val rankedCatalog = catalog
            .filter { it.id !in seen }
            .distinctBy { it.id }
            .map { item ->
                val s = score(item)
                val topMatch = item.genres.maxByOrNull { watchedGenres[it.lowercase(Locale.ROOT)] ?: 0 }
                val reason = if (topMatch != null && (watchedGenres[topMatch.lowercase(Locale.ROOT)] ?: 0) > 0) {
                    "BECAUSE $topMatch".uppercase(Locale.ROOT)
                } else "FOR YOU"
                item.copy(isNew = false, reasonTag = reason, score = s)
            }
            .sortedByDescending { it.score }

        for (item in rankedCatalog) {
            if (result.size >= targetTotal || remainingQuota == 0) break
            val primaryGenre = item.genres.firstOrNull()?.lowercase(Locale.ROOT)
            if (primaryGenre != null && (genreCounts[primaryGenre] ?: 0) >= 4 && rankedCatalog.size > targetTotal) {
                continue
            }
            if (seen.add(item.id)) {
                result.add(item)
                if (primaryGenre != null) genreCounts[primaryGenre] = (genreCounts[primaryGenre] ?: 0) + 1
            }
        }
        return result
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
        val latestArr = getJsonArray(
            "$base/Users/$userId/Items/Latest?Limit=15&IncludeItemTypes=Movie,Series&Fields=Genres,CommunityRating,CriticRating,ProductionYear,Overview,MediaStreams",
            key,
        ).let { arr ->
            if (arr.length() > 0) arr else getJsonObjectArray(
                "$base/Items?Recursive=true&IncludeItemTypes=Movie,Series&SortBy=DateCreated&SortOrder=Descending&Limit=16&Fields=Genres,CommunityRating,CriticRating,ProductionYear,Overview,MediaStreams",
                key,
            )
        }
        val playedArr = getJsonObjectArray(
            "$base/Users/$userId/Items?Filters=IsPlayed&Recursive=true&IncludeItemTypes=Movie,Series&Limit=40&Fields=Genres",
            key,
        )
        val catalogArr = getJsonObjectArray(
            "$base/Users/$userId/Items?Filters=IsUnplayed&Recursive=true&IncludeItemTypes=Movie,Series&SortBy=CommunityRating,Random&SortOrder=Descending&Limit=50&Fields=Genres,CommunityRating,CriticRating,ProductionYear,Overview,MediaStreams",
            key,
        )

        val watchedGenres = mutableMapOf<String, Int>()
        for (i in 0 until playedArr.length()) {
            val gArr = playedArr.optJSONObject(i)?.optJSONArray("Genres") ?: continue
            for (j in 0 until gArr.length()) {
                val g = gArr.optString(j).trim().lowercase(Locale.ROOT)
                if (g.isNotBlank()) watchedGenres[g] = (watchedGenres[g] ?: 0) + 1
            }
        }

        val latest = parseItems(latestArr, base, key, isNew = true)
        val catalog = parseItems(catalogArr, base, key, isNew = false)
        val blended = scoreAndBlend(latest, catalog, watchedGenres, limit)
        if (blended.isNotEmpty()) {
            cachedItems = blended
            lastFetchMs = now
            FaserfLogger.i("JellyfinRecs", "Loaded ${blended.size} personalized recommendations (${blended.count { it.isNew }} new)")
        }
        blended.ifEmpty { cachedItems }
    }

    private fun resolveUserId(base: String, apiKey: String): String? {
        cachedUserId?.takeIf { it.isNotBlank() }?.let { return it }
        return runCatching {
            val req = Request.Builder().url("$base/Users").header("X-Emby-Token", apiKey).build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val arr = JSONArray(resp.body?.string().orEmpty())
                var firstId: String? = null
                for (i in 0 until arr.length()) {
                    val u = arr.optJSONObject(i) ?: continue
                    val id = u.optString("Id").trim()
                    if (id.isBlank()) continue
                    if (firstId == null) firstId = id
                    if (u.optJSONObject("Policy")?.optBoolean("IsAdministrator", false) == true) {
                        cachedUserId = id
                        return@use id
                    }
                }
                cachedUserId = firstId
                firstId
            }
        }.getOrNull()
    }

    private fun getJsonArray(url: String, apiKey: String): JSONArray = runCatching {
        val req = Request.Builder().url(url).header("X-Emby-Token", apiKey).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) JSONArray() else JSONArray(resp.body?.string().orEmpty())
        }
    }.getOrDefault(JSONArray())

    private fun getJsonObjectArray(url: String, apiKey: String): JSONArray = runCatching {
        val req = Request.Builder().url(url).header("X-Emby-Token", apiKey).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) JSONArray() else JSONObject(resp.body?.string().orEmpty()).optJSONArray("Items") ?: JSONArray()
        }
    }.getOrDefault(JSONArray())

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
