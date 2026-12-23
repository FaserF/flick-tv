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

data class MediaRatings(
    val imdb: String = "",
    val rottenTomatoes: String = "",
    val rtAudience: String = "",
    val tmdb: String = "",
    val year: String = "",
    val runtimeMin: Int = 0,
    val qualityTag: String = "",
) {
    val hasAny: Boolean
        get() = imdb.isNotBlank() ||
            rottenTomatoes.isNotBlank() ||
            rtAudience.isNotBlank() ||
            tmdb.isNotBlank() ||
            year.isNotBlank() ||
            runtimeMin > 0 ||
            qualityTag.isNotBlank()
}

/**
 * Jellyfin-Enhanced-grade media rating lookup using direct self-hosted APIs first:
 *  1. Jellyfin API (`/Items?SearchTerm=...`) for CommunityRating, CriticRating, Year, Runtime & 4K/HDR.
 *  2. Seerr API (`/api/v1/search` + `/ratings` or `/ratingscombined`) for RT Critic, RT Audience, IMDb & TMDB.
 *  3. Optional OMDb / MDBList APIs strictly as key-gated fallbacks.
 */
object MediaRatingsEngine {
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    private const val MAX_CACHE = 200
    private val cache = ConcurrentHashMap<String, MediaRatings>()

    fun parseJellyfinItemsResponse(rawJson: String, cleanTitle: String): MediaRatings? = runCatching {
        val items = JSONObject(rawJson).optJSONArray("Items") ?: return@runCatching null
        if (items.length() == 0) return@runCatching null
        val target = cleanTitle.trim().lowercase(Locale.ROOT)
        var chosen: JSONObject? = null
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val name = item.optString("Name").trim().lowercase(Locale.ROOT)
            if (name == target) {
                chosen = item
                break
            }
            if (chosen == null && name.isNotBlank() && (name.startsWith(target) || target.startsWith(name))) {
                chosen = item
            }
        }
        if (chosen == null && items.length() > 0) chosen = items.optJSONObject(0)
        val item = chosen ?: return@runCatching null
        val community = item.optDouble("CommunityRating", 0.0)
        val imdb = if (community > 0.0) String.format(Locale.US, "%.1f", community) else ""
        val critic = item.optDouble("CriticRating", -1.0)
        val rt = if (critic >= 0.0) "${critic.toInt()}%" else ""
        val yearInt = item.optInt("ProductionYear", 0)
        val year = if (yearInt in 1900..2100) yearInt.toString() else ""
        val ticks = item.optLong("RunTimeTicks", 0L)
        val runtimeMin = if (ticks > 0L) (ticks / 600_000_000L).toInt() else 0
        val qualityTag = extractQualityTag(item.optJSONArray("MediaStreams"))
        MediaRatings(
            imdb = imdb,
            rottenTomatoes = rt,
            year = year,
            runtimeMin = runtimeMin,
            qualityTag = qualityTag,
        ).takeIf { it.hasAny }
    }.getOrNull()

    private fun extractQualityTag(streams: JSONArray?): String {
        if (streams == null) return ""
        var is4k = false
        var is1080 = false
        var isHdr = false
        for (i in 0 until streams.length()) {
            val s = streams.optJSONObject(i) ?: continue
            if (!s.optString("Type").equals("Video", ignoreCase = true)) continue
            val width = s.optInt("Width", 0)
            if (width >= 3800) is4k = true else if (width >= 1900) is1080 = true
            val range = s.optString("VideoRange").uppercase(Locale.ROOT)
            val rangeType = s.optString("VideoRangeType").uppercase(Locale.ROOT)
            if (range.contains("HDR") || rangeType.contains("HDR") || rangeType.contains("DOVI")) isHdr = true
        }
        return when {
            is4k && isHdr -> "4K HDR"
            is4k -> "4K"
            is1080 && isHdr -> "HDR"
            is1080 -> "1080p"
            else -> ""
        }
    }

    fun parseSeerrRatingsResponse(searchItemJson: JSONObject, ratingsJson: String?): MediaRatings? = runCatching {
        val date = searchItemJson.optString("releaseDate")
            .ifBlank { searchItemJson.optString("firstAirDate") }
        val year = Regex("""\d{4}""").find(date)?.value.orEmpty()
        val vote = searchItemJson.optDouble("voteAverage", 0.0)
        val tmdb = if (vote > 0.0) String.format(Locale.US, "%.1f", vote) else ""
        var imdb = ""
        var rtCritic = ""
        var rtAudience = ""

        if (!ratingsJson.isNullOrBlank()) {
            val obj = JSONObject(ratingsJson)
            val rtObj = obj.optJSONObject("rt") ?: obj
            val cScore = rtObj.optInt("criticsScore", -1)
            if (cScore >= 0) rtCritic = "$cScore%"
            val aScore = rtObj.optInt("audienceScore", -1)
            if (aScore >= 0) rtAudience = "$aScore%"
            val imdbRating = obj.optJSONObject("imdb")?.optDouble("rating", 0.0) ?: 0.0
            if (imdbRating > 0.0) imdb = String.format(Locale.US, "%.1f", imdbRating)
        }

        MediaRatings(
            imdb = imdb,
            rottenTomatoes = rtCritic,
            rtAudience = rtAudience,
            tmdb = tmdb,
            year = year,
        ).takeIf { it.hasAny }
    }.getOrNull()

    fun parseOmdbResponse(rawJson: String): MediaRatings? = runCatching {
        val obj = JSONObject(rawJson)
        if (!obj.optString("Response").equals("True", ignoreCase = true)) return@runCatching null
        val imdb = obj.optString("imdbRating").trim().takeIf { it.isNotBlank() && !it.equals("N/A", true) }.orEmpty()
        var rt = ""
        val ratings = obj.optJSONArray("Ratings")
        if (ratings != null) {
            for (i in 0 until ratings.length()) {
                val r = ratings.optJSONObject(i) ?: continue
                if (r.optString("Source").contains("Rotten Tomatoes", ignoreCase = true)) {
                    val v = r.optString("Value").trim()
                    if (v.isNotBlank() && !v.equals("N/A", true)) rt = v
                }
            }
        }
        val yearRaw = obj.optString("Year").trim()
        val year = Regex("""\d{4}""").find(yearRaw)?.value.orEmpty()
        MediaRatings(imdb = imdb, rottenTomatoes = rt, year = year).takeIf { it.hasAny }
    }.getOrNull()

    fun parseMdblistResponse(rawJson: String): MediaRatings? = runCatching {
        val obj = JSONObject(rawJson)
        val first = obj.optJSONArray("search")?.optJSONObject(0) ?: obj
        val year = first.optString("year").trim().takeIf { it.length == 4 && it.all(Char::isDigit) }.orEmpty()
        var imdb = ""
        var rt = ""
        val ratings = first.optJSONArray("ratings")
        if (ratings != null) {
            for (i in 0 until ratings.length()) {
                val r = ratings.optJSONObject(i) ?: continue
                val src = r.optString("source").lowercase(Locale.ROOT)
                val valStr = r.optString("value").trim()
                if (valStr.isBlank() || valStr == "null" || valStr == "0") continue
                when {
                    src == "imdb" && imdb.isBlank() -> imdb = valStr
                    src == "tomatoes" && rt.isBlank() -> rt = if (valStr.endsWith("%")) valStr else "$valStr%"
                }
            }
        }
        MediaRatings(imdb = imdb, rottenTomatoes = rt, year = year).takeIf { it.hasAny }
    }.getOrNull()

    private fun merge(base: MediaRatings?, extra: MediaRatings?): MediaRatings? {
        if (base == null) return extra
        if (extra == null) return base
        return MediaRatings(
            imdb = base.imdb.ifBlank { extra.imdb },
            rottenTomatoes = base.rottenTomatoes.ifBlank { extra.rottenTomatoes },
            rtAudience = base.rtAudience.ifBlank { extra.rtAudience },
            tmdb = base.tmdb.ifBlank { extra.tmdb },
            year = base.year.ifBlank { extra.year },
            runtimeMin = if (base.runtimeMin > 0) base.runtimeMin else extra.runtimeMin,
            qualityTag = base.qualityTag.ifBlank { extra.qualityTag },
        ).takeIf { it.hasAny }
    }

    suspend fun resolveRatings(cfg: FaserfRuntimeConfig, title: String): MediaRatings? = withContext(Dispatchers.IO) {
        val hasJellyfin = cfg.jellyfinUrl.isNotBlank() && cfg.jellyfinApiKey.isNotBlank()
        val hasSeerr = cfg.seerrUrl.isNotBlank() && cfg.seerrApiKey.isNotBlank()
        val omdbKey = cfg.omdbApiKey.trim()
        val mdbKey = cfg.mdblistApiKey.trim()
        if (!hasJellyfin && !hasSeerr && omdbKey.isBlank() && mdbKey.isBlank()) return@withContext null

        val clean = SeerrWallpaperEngine.cleanMediaTitle(title)
        if (clean.isBlank()) return@withContext null
        val key = clean.lowercase(Locale.ROOT)
        cache[key]?.let { return@withContext it.takeIf { r -> r.hasAny } }

        val encoded = URLEncoder.encode(clean, "UTF-8")
        var result: MediaRatings? = null

        if (hasJellyfin) {
            result = fetchFromJellyfin(cfg, clean, encoded)
        }

        if (hasSeerr && (result == null || result.rottenTomatoes.isBlank() || result.imdb.isBlank() || result.year.isBlank())) {
            result = merge(result, fetchFromSeerr(cfg, clean, encoded))
        }

        if ((result == null || result.imdb.isBlank() || result.rottenTomatoes.isBlank()) && omdbKey.isNotBlank()) {
            val omdb = runCatching {
                val req = Request.Builder().url("https://www.omdbapi.com/?t=$encoded&apikey=$omdbKey").build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null else parseOmdbResponse(resp.body?.string().orEmpty())
                }
            }.getOrNull()
            result = merge(result, omdb)
        }

        if ((result == null || result.rottenTomatoes.isBlank()) && mdbKey.isNotBlank()) {
            val mdb = runCatching {
                val req = Request.Builder().url("https://api.mdblist.com/search/movie?query=$encoded&apikey=$mdbKey").build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null else parseMdblistResponse(resp.body?.string().orEmpty())
                }
            }.getOrNull()
            result = merge(result, mdb)
        }

        if (cache.size >= MAX_CACHE) {
            val it = cache.keys.iterator()
            var removed = 0
            while (it.hasNext() && removed < 40) {
                it.next()
                it.remove()
                removed++
            }
        }
        cache[key] = result ?: MediaRatings()
        result
    }

    private fun fetchFromJellyfin(cfg: FaserfRuntimeConfig, clean: String, encoded: String): MediaRatings? = runCatching {
        val base = cfg.jellyfinUrl.trimEnd('/')
        val url = "$base/Items?SearchTerm=$encoded&Recursive=true&IncludeItemTypes=Movie,Series&Limit=5&Fields=CommunityRating,CriticRating,ProductionYear,RunTimeTicks,MediaStreams"
        val req = Request.Builder()
            .url(url)
            .header("X-Emby-Token", cfg.jellyfinApiKey.trim())
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else parseJellyfinItemsResponse(resp.body?.string().orEmpty(), clean)
        }
    }.onFailure {
        FaserfLogger.d("MediaRatings", "Jellyfin lookup failed for '$clean': ${it.message}")
    }.getOrNull()

    private fun fetchFromSeerr(cfg: FaserfRuntimeConfig, clean: String, encoded: String): MediaRatings? = runCatching {
        val base = cfg.seerrUrl.trimEnd('/')
        val apiKey = cfg.seerrApiKey.trim()
        val searchReq = Request.Builder()
            .url("$base/api/v1/search?query=$encoded&page=1")
            .header("X-Api-Key", apiKey)
            .build()
        val matchedItem = http.newCall(searchReq).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val results = JSONObject(resp.body?.string().orEmpty()).optJSONArray("results") ?: return@use null
            val lower = clean.lowercase(Locale.ROOT)
            var fallback: JSONObject? = null
            for (i in 0 until results.length()) {
                val o = results.optJSONObject(i) ?: continue
                val mediaType = o.optString("mediaType", o.optString("media_type"))
                if (mediaType != "movie" && mediaType != "tv") continue
                val title = o.optString("title").ifBlank { o.optString("name") }.trim().lowercase(Locale.ROOT)
                if (title == lower) return@use o
                if (fallback == null && (title.startsWith(lower) || lower.startsWith(title) || title.contains(lower))) {
                    fallback = o
                }
            }
            fallback ?: results.optJSONObject(0)?.takeIf {
                val mt = it.optString("mediaType", it.optString("media_type"))
                mt == "movie" || mt == "tv"
            }
        } ?: return@runCatching null

        val id = matchedItem.optInt("id", 0)
        val mediaType = matchedItem.optString("mediaType", matchedItem.optString("media_type", "movie"))
        val ratingsJson = if (id > 0) {
            val endpoint = if (mediaType == "movie") "ratingscombined" else "ratings"
            runCatching {
                val rReq = Request.Builder()
                    .url("$base/api/v1/$mediaType/$id/$endpoint")
                    .header("X-Api-Key", apiKey)
                    .build()
                http.newCall(rReq).execute().use { rResp ->
                    if (rResp.isSuccessful) rResp.body?.string() else null
                }
            }.getOrNull()
        } else null

        parseSeerrRatingsResponse(matchedItem, ratingsJson)
    }.onFailure {
        FaserfLogger.d("MediaRatings", "Seerr lookup failed for '$clean': ${it.message}")
    }.getOrNull()

    fun clearCache() {
        cache.clear()
    }
}
