// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Artwork URL resolution helper extracted from [SeerrWallpaperEngine]
 * supporting Seerr, Media Hub broker, TVMaze, and iTunes fallbacks.
 */
internal class SeerrArtworkResolver(private val http: OkHttpClient) {
    private val titleArtworkCache = ConcurrentHashMap<String, String>()
    private val episodeSuffixRegex = Regex("""(?i)\s*(?:[-–—:]\s*)?\bS\d{1,2}\s*E\d{1,3}\b.*$""")
    private val yearSuffixRegex = Regex("""\s*\(\d{4}\)\s*$""")

    fun cleanMediaTitle(raw: String): String {
        var s = raw
            .trim()
            .replace(episodeSuffixRegex, "")
            .replace(yearSuffixRegex, "")
            .trim()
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

    fun resolve(cfg: FaserfRuntimeConfig, title: String, cachedItems: List<SeerrWallpaperItem>): String? {
        val clean = cleanMediaTitle(title)
        if (clean.isBlank()) return null
        val key = clean.lowercase(Locale.ROOT)
        titleArtworkCache[key]?.let { return it.ifBlank { null } }

        cachedItems.firstOrNull { it.title.equals(clean, ignoreCase = true) && it.backdropUrl.isNotBlank() }?.let { hit ->
            cacheTitleArtwork(key, hit.backdropUrl)
            return hit.backdropUrl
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
        return resolved.ifBlank { null }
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

    companion object {
        private const val MAX_TITLE_ARTWORK_CACHE = 200
    }
}
