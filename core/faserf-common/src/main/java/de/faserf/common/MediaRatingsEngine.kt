package de.faserf.common

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class MediaRatings(
    val imdb: String = "",
    val rottenTomatoes: String = "",
    val year: String = "",
) {
    val hasAny: Boolean get() = imdb.isNotBlank() || rottenTomatoes.isNotBlank() || year.isNotBlank()
}

/**
 * Optional, key-gated media rating lookup (IMDb, Rotten Tomatoes, release year)
 * inspired by Jellyfin Enhanced. Strictly performs zero network calls when no
 * OMDb / MDBList API key is configured.
 */
object MediaRatingsEngine {
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    private const val MAX_CACHE = 200
    private val cache = ConcurrentHashMap<String, MediaRatings>()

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

    suspend fun resolveRatings(cfg: FaserfRuntimeConfig, title: String): MediaRatings? = withContext(Dispatchers.IO) {
        val omdbKey = cfg.omdbApiKey.trim()
        val mdbKey = cfg.mdblistApiKey.trim()
        if (omdbKey.isBlank() && mdbKey.isBlank()) return@withContext null

        val clean = SeerrWallpaperEngine.cleanMediaTitle(title)
        if (clean.isBlank()) return@withContext null
        val key = clean.lowercase(Locale.ROOT)
        cache[key]?.let { return@withContext it.takeIf { r -> r.hasAny } }

        val encoded = URLEncoder.encode(clean, "UTF-8")
        var result: MediaRatings? = null

        if (omdbKey.isNotBlank()) {
            result = runCatching {
                val req = Request.Builder()
                    .url("https://www.omdbapi.com/?t=$encoded&apikey=$omdbKey")
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null else parseOmdbResponse(resp.body?.string().orEmpty())
                }
            }.getOrNull()
        }

        if ((result == null || result.rottenTomatoes.isBlank()) && mdbKey.isNotBlank()) {
            val mdb = runCatching {
                val req = Request.Builder()
                    .url("https://api.mdblist.com/search/movie?query=$encoded&apikey=$mdbKey")
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null else parseMdblistResponse(resp.body?.string().orEmpty())
                }
            }.getOrNull()
            if (mdb != null) {
                result = MediaRatings(
                    imdb = result?.imdb.orEmpty().ifBlank { mdb.imdb },
                    rottenTomatoes = result?.rottenTomatoes.orEmpty().ifBlank { mdb.rottenTomatoes },
                    year = result?.year.orEmpty().ifBlank { mdb.year },
                ).takeIf { it.hasAny }
            }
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
        val stored = result ?: MediaRatings()
        cache[key] = stored
        result
    }
}
