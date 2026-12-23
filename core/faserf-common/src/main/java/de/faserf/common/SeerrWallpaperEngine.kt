package de.faserf.common

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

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
)

/**
 * Dynamic, zero-hardcoding Seerr recommendation wallpaper engine:
 * - Auto-detects the primary Seerr user (`/api/v1/user` first admin or `/api/v1/auth/me`)
 *   with optional manual override in Settings.
 * - Fetches trending/recommended movies & shows via Media Hub broker OR direct Seerr API.
 * - Feeds on-device IMDb/TMDB-style 16:9 wallpaper overlays with title, year, rating & tagline.
 */
object SeerrWallpaperEngine {
    private const val TMDB_BACKDROP_BASE = "https://image.tmdb.org/t/p/w1280"

    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var cachedUser: String? = null

    @Volatile
    private var cachedItems: List<SeerrWallpaperItem> = emptyList()

    @Volatile
    private var lastFetchMs: Long = 0L

    private const val CACHE_TTL_MS = 10 * 60 * 1000L
    private const val MAX_TITLE_ARTWORK_CACHE = 200
    private val titleArtworkCache = ConcurrentHashMap<String, String>()
    private val episodeSuffixRegex = Regex("""(?i)\s*(?:[-–—:]\s*)?\bS\d{1,2}\s*E\d{1,3}\b.*$""")
    private val yearSuffixRegex = Regex("""\s*\(\d{4}\)\s*$""")

    fun cleanMediaTitle(raw: String): String {
        var s = raw
            .trim()
            .replace(episodeSuffixRegex, "")
            .replace(yearSuffixRegex, "")
            .trim()
        // Handle truncated TV launcher titles like "MASHLE: MAGIC A..." or "Teach You a Les..."
        val wasTruncated = s.endsWith("...") || s.endsWith("…")
        if (wasTruncated) {
            s = s.removeSuffix("...").removeSuffix("…").trimEnd()
            if (s.contains(' ')) {
                val dropped = s.substringBeforeLast(' ').trimEnd(':', '-', '–', ' ')
                if (dropped.length >= 4) s = dropped
            }
        }
        return s.trim()
    }

    suspend fun resolveArtworkUrl(cfg: FaserfRuntimeConfig, title: String): String? = withContext(Dispatchers.IO) {
        val clean = cleanMediaTitle(title)
        if (clean.isBlank()) return@withContext null
        val key = clean.lowercase(Locale.ROOT)
        titleArtworkCache[key]?.let { return@withContext it.ifBlank { null } }

        cachedItems.firstOrNull { it.title.equals(clean, ignoreCase = true) && it.backdropUrl.isNotBlank() }?.let { hit ->
            cacheTitleArtwork(key, hit.backdropUrl)
            return@withContext hit.backdropUrl
        }

        val encoded = URLEncoder.encode(clean, "UTF-8")
        val resolved = fetchArtworkFromSeerr(cfg, clean, encoded)
            .ifBlank { fetchArtworkFromMediaHub(cfg, clean, encoded) }
            .ifBlank { fetchArtworkFromTvMaze(encoded) }
            .ifBlank { fetchArtworkFromItunes(encoded) }

        cacheTitleArtwork(key, resolved)
        if (resolved.isNotBlank()) {
            FaserfLogger.i("SeerrArtwork", "Resolved banner for '$clean'")
        }
        resolved.ifBlank { null }
    }

    private fun fetchArtworkFromSeerr(cfg: FaserfRuntimeConfig, clean: String, encoded: String): String {
        val base = cfg.seerrUrl.trimEnd('/')
        val apiKey = cfg.seerrApiKey.trim()
        if (base.isBlank() || apiKey.isBlank()) return ""
        return runCatching {
            val req = Request.Builder()
                .url("$base/api/v1/search?query=$encoded&page=1")
                .header("X-Api-Key", apiKey)
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    FaserfLogger.d("SeerrArtwork", "Search HTTP ${resp.code} for '$clean'")
                    return@use ""
                }
                val results = JSONObject(resp.body?.string().orEmpty()).optJSONArray("results") ?: return@use ""
                pickBestArtworkUrl(results, clean)
            }
        }.onFailure {
            FaserfLogger.d("SeerrArtwork", "Seerr search failed for '$clean': ${it.message}")
        }.getOrDefault("")
    }

    private fun fetchArtworkFromMediaHub(cfg: FaserfRuntimeConfig, clean: String, encoded: String): String {
        val base = cfg.mediaHubUrl.trimEnd('/')
        if (base.isBlank()) return ""
        return runCatching {
            val req = Request.Builder().url("$base/api/v1/ecosystem/seerr/search?query=$encoded").apply {
                if (cfg.mediaHubToken.isNotBlank()) header("Authorization", "Bearer ${cfg.mediaHubToken}")
            }.build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                val results = JSONObject(resp.body?.string().orEmpty()).optJSONArray("results") ?: return@use ""
                pickBestArtworkUrl(results, clean)
            }
        }.onFailure {
            FaserfLogger.d("SeerrArtwork", "Media Hub search failed for '$clean': ${it.message}")
        }.getOrDefault("")
    }

    private fun fetchArtworkFromTvMaze(encoded: String): String = runCatching {
        val req = Request.Builder()
            .url("https://api.tvmaze.com/singlesearch/shows?q=$encoded&embed=images")
            .header("User-Agent", "SmartHomeLauncher/1.0")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use ""
            val root = JSONObject(resp.body?.string().orEmpty())
            val embedded = root.optJSONObject("_embedded")?.optJSONArray("images")
            if (embedded != null) {
                for (i in 0 until embedded.length()) {
                    val img = embedded.optJSONObject(i) ?: continue
                    if (img.optString("type").equals("background", ignoreCase = true)) {
                        val res = img.optJSONObject("resolutions")
                        val url = res?.optJSONObject("original")?.optString("url").orEmpty()
                            .ifBlank { res?.optJSONObject("medium")?.optString("url").orEmpty() }
                        if (url.startsWith("http")) return@use url
                    }
                }
            }
            val image = root.optJSONObject("image")
            image?.optString("original").orEmpty()
                .ifBlank { image?.optString("medium").orEmpty() }
                .takeIf { it.startsWith("http") }
                .orEmpty()
        }
    }.onFailure {
        FaserfLogger.d("SeerrArtwork", "TVMaze lookup failed: ${it.message}")
    }.getOrDefault("")

    private fun fetchArtworkFromItunes(encoded: String): String = runCatching {
        val req = Request.Builder()
            .url("https://itunes.apple.com/search?term=$encoded&entity=tvSeason,movie&limit=1")
            .header("User-Agent", "SmartHomeLauncher/1.0")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use ""
            val first = JSONObject(resp.body?.string().orEmpty()).optJSONArray("results")?.optJSONObject(0)
                ?: return@use ""
            first.optString("artworkUrl100")
                .takeIf { it.startsWith("http") }
                ?.replace("100x100bb", "600x600bb")
                .orEmpty()
        }
    }.onFailure {
        FaserfLogger.d("SeerrArtwork", "iTunes lookup failed: ${it.message}")
    }.getOrDefault("")

    private fun pickBestArtworkUrl(results: JSONArray, cleanTitle: String): String {
        var exactBackdrop = ""
        var firstBackdrop = ""
        var firstPoster = ""
        for (i in 0 until results.length()) {
            val o = results.optJSONObject(i) ?: continue
            val mediaType = o.optString("mediaType", o.optString("media_type"))
            if (mediaType == "person") continue
            val itemTitle = o.optString("title").ifBlank { o.optString("name") }.trim()
            val backdrop = o.optString("backdropPath").trim()
            val poster = o.optString("posterPath").trim()
            if (backdrop.isNotBlank()) {
                val url = "https://image.tmdb.org/t/p/w780${if (backdrop.startsWith("/")) backdrop else "/$backdrop"}"
                if (itemTitle.equals(cleanTitle, ignoreCase = true) && exactBackdrop.isBlank()) {
                    exactBackdrop = url
                }
                if (firstBackdrop.isBlank()) firstBackdrop = url
            }
            if (poster.isNotBlank() && firstPoster.isBlank()) {
                firstPoster = "https://image.tmdb.org/t/p/w500${if (poster.startsWith("/")) poster else "/$poster"}"
            }
        }
        return exactBackdrop.ifBlank { firstBackdrop }.ifBlank { firstPoster }
    }

    private fun cacheTitleArtwork(key: String, url: String) {
        if (titleArtworkCache.size >= MAX_TITLE_ARTWORK_CACHE) {
            val iterator = titleArtworkCache.keys.iterator()
            var removed = 0
            while (iterator.hasNext() && removed < 40) {
                iterator.next()
                iterator.remove()
                removed++
            }
        }
        titleArtworkCache[key] = url
    }

    private val genreLabels = mapOf(
        28 to "Action", 12 to "Adventure", 16 to "Animation", 35 to "Comedy",
        80 to "Crime", 99 to "Documentary", 18 to "Drama", 10751 to "Family",
        14 to "Fantasy", 36 to "History", 27 to "Horror", 10402 to "Music",
        9648 to "Mystery", 10749 to "Romance", 878 to "Sci-Fi", 53 to "Thriller",
        10752 to "War", 37 to "Western", 10759 to "Action & Adventure",
        10765 to "Sci-Fi & Fantasy",
    )

    fun peekCached(): List<SeerrWallpaperItem> = cachedItems

    suspend fun fetchRecommendations(
        cfg: FaserfRuntimeConfig,
        forceRefresh: Boolean = false,
    ): List<SeerrWallpaperItem> = withContext(Dispatchers.IO) {
        if (!cfg.seerrConnected) return@withContext emptyList()
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedItems.isNotEmpty() && (now - lastFetchMs) < CACHE_TTL_MS) {
            return@withContext cachedItems
        }

        val primaryUser = resolvePrimaryUser(cfg)
        val fromDirect = fetchDirectSeerr(cfg, primaryUser)
        val items = fromDirect.ifEmpty { fetchViaMediaHub(cfg, primaryUser) }
        if (items.isNotEmpty()) {
            cachedItems = items
            lastFetchMs = now
            FaserfLogger.i("SeerrWallpaper", "Loaded ${items.size} recommendation wallpapers for '$primaryUser'")
        }
        items.ifEmpty { cachedItems }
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
                val rating = if (vote > 0.0) String.format(java.util.Locale.US, "%.1f", vote) else ""
                val gIds = o.optJSONArray("genreIds") ?: JSONArray()
                val genres = (0 until minOf(gIds.length(), 2)).mapNotNull { genreLabels[gIds.optInt(it)] }
                add(
                    SeerrWallpaperItem(
                        id = "${mediaType}_${o.optInt("id", i)}",
                        title = title,
                        year = year,
                        rating = rating,
                        genres = genres,
                        overview = o.optString("overview").trim(),
                        backdropUrl = backdropUrl,
                        recommendedFor = user,
                        mediaType = mediaType,
                    ),
                )
            }
        }.take(20)
    }

    fun clearCache() {
        cachedUser = null
        cachedItems = emptyList()
        lastFetchMs = 0L
    }
}
