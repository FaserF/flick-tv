// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import de.faserf.recommendation.RecommendationCandidate
import de.faserf.recommendation.RecommendationGenreHelpers
import de.faserf.recommendation.WatchHistoryEntry
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime

/**
 * Shared Jellyfin HTTP & JSON mapping helpers feeding `de.faserf:recommendation-core`.
 */
internal object JellyfinHistoryMapper {
    fun getJsonArray(http: OkHttpClient, url: String, apiKey: String): JSONArray = runCatching {
        val req = Request.Builder().url(url).header("X-Emby-Token", apiKey).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) JSONArray() else JSONArray(resp.body?.string().orEmpty())
        }
    }.onFailure { err ->
        FaserfLogger.d("JellyfinHistory", "GET array failed ($url): ${err.message}")
    }.getOrDefault(JSONArray())

    fun getJsonObjectArray(http: OkHttpClient, url: String, apiKey: String): JSONArray = runCatching {
        val req = Request.Builder().url(url).header("X-Emby-Token", apiKey).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) JSONArray() else JSONObject(resp.body?.string().orEmpty()).optJSONArray("Items") ?: JSONArray()
        }
    }.onFailure { err ->
        FaserfLogger.d("JellyfinHistory", "GET items failed ($url): ${err.message}")
    }.getOrDefault(JSONArray())

    fun resolveUserId(http: OkHttpClient, base: String, apiKey: String): String? = runCatching {
        val meReq = Request.Builder().url("$base/Users/Me").header("X-Emby-Token", apiKey).build()
        http.newCall(meReq).execute().use { resp ->
            if (resp.isSuccessful) {
                val id = runCatching { JSONObject(resp.body?.string().orEmpty()).optString("Id").trim() }.getOrDefault("")
                if (id.isNotBlank()) return@use id
            }
        }
        val req = Request.Builder().url("$base/Users").header("X-Emby-Token", apiKey).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                FaserfLogger.d("JellyfinHistory", "User resolution HTTP ${resp.code} from $base")
                return@use null
            }
            val arr = JSONArray(resp.body?.string().orEmpty())
            var firstId: String? = null
            for (i in 0 until arr.length()) {
                val u = arr.optJSONObject(i) ?: continue
                val id = u.optString("Id").trim()
                if (id.isBlank()) continue
                if (firstId == null) firstId = id
                if (u.optJSONObject("Policy")?.optBoolean("IsAdministrator", false) == true) {
                    return@use id
                }
            }
            firstId
        }
    }.onFailure { err ->
        FaserfLogger.d("JellyfinHistory", "User resolution failed: ${err.message}")
    }.getOrNull()

    fun fetchWatchHistory(http: OkHttpClient, base: String, apiKey: String, userId: String): List<WatchHistoryEntry> {
        val fields = "Genres,Tags,UserData,OriginalLanguage,Path,ProductionYear,ProviderIds,ChildCount,RecursiveItemCount"
        val items = getJsonObjectArray(
            http,
            "$base/Users/$userId/Items?Recursive=true&IncludeItemTypes=Movie,Series&Limit=250&SortBy=DatePlayed&SortOrder=Descending&Fields=$fields",
            apiKey,
        )
        return parseWatchHistory(items)
    }

    internal fun parseWatchHistory(items: JSONArray): List<WatchHistoryEntry> = buildList {
        for (i in 0 until items.length()) {
            val o = items.optJSONObject(i) ?: continue
            val title = o.optString("Name").trim()
            if (title.isBlank()) continue
            val type = o.optString("Type", "Movie").trim()
            val isSeries = type.equals("Series", ignoreCase = true)
            val userData = o.optJSONObject("UserData")
            val played = userData?.optBoolean("Played", false) == true
            val isFavorite = userData?.optBoolean("IsFavorite", false) == true
            val playCount = userData?.optInt("PlayCount", 0) ?: 0
            val playedPct = userData?.optDouble("PlaybackPositionTicks", 0.0) ?: 0.0
            val unplayedCount = if (userData != null && userData.has("UnplayedItemCount") && !userData.isNull("UnplayedItemCount")) {
                userData.optInt("UnplayedItemCount", -1)
            } else {
                -1
            }
            val totalEpisodes = if (isSeries) o.optInt("RecursiveItemCount", o.optInt("ChildCount", 0)).coerceAtLeast(0) else 0
            val playedEpisodes = if (isSeries && totalEpisodes > 0 && unplayedCount >= 0) {
                (totalEpisodes - unplayedCount).coerceIn(0, totalEpisodes)
            } else if (isSeries && played) {
                totalEpisodes
            } else {
                0
            }
            val hasPartial = playedPct > 0.0 || (isSeries && playedEpisodes in 1 until totalEpisodes)
            if (!played && !isFavorite && playCount <= 0 && !hasPartial && playedEpisodes <= 0) continue

            val genres = readStringArray(o.optJSONArray("Genres"))
            val tags = readStringArray(o.optJSONArray("Tags"))
            val lang = o.optString("OriginalLanguage").trim().takeIf { it.isNotEmpty() }
            val path = o.optString("Path").trim().takeIf { it.isNotEmpty() }
            val year = o.optInt("ProductionYear", 0).takeIf { it in 1900..2100 }
            add(
                WatchHistoryEntry(
                    title = title,
                    mediaType = if (isSeries) "series" else "movie",
                    genres = genres,
                    tags = tags,
                    tmdbId = parseTmdbId(o.optJSONObject("ProviderIds")),
                    year = year,
                    isAnime = RecommendationGenreHelpers.isLikelyAnime(genres, lang, path),
                    isFavorite = isFavorite,
                    isPlayed = played,
                    playCount = playCount,
                    playedEpisodes = playedEpisodes,
                    totalEpisodes = totalEpisodes,
                    hasPartialPlayback = hasPartial,
                    lastPlayedEpochMs = parseIsoEpochMs(userData?.optString("LastPlayedDate")),
                    originalLanguage = lang,
                    path = path,
                ),
            )
        }
    }

    internal fun parseCandidates(
        arr: JSONArray,
        base: String,
        apiKey: String,
        isNew: Boolean,
    ): List<RecommendationCandidate> = buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("Id").trim()
            val name = o.optString("Name").trim()
            if (id.isBlank() || name.isBlank()) continue
            val type = o.optString("Type", "Movie").trim()
            val isSeries = type.equals("Series", ignoreCase = true)
            val genres = readStringArray(o.optJSONArray("Genres"))
            val tags = readStringArray(o.optJSONArray("Tags"))
            val lang = o.optString("OriginalLanguage").trim().takeIf { it.isNotEmpty() }
            val path = o.optString("Path").trim().takeIf { it.isNotEmpty() }
            val hasBackdrop = (o.optJSONArray("BackdropImageTags")?.length() ?: 0) > 0
            val imgType = if (hasBackdrop) "Backdrop/0" else "Primary"
            val backdropUrl = "$base/Items/$id/Images/$imgType?maxWidth=780&api_key=$apiKey"
            val community = o.optDouble("CommunityRating", 0.0).takeIf { it > 0.0 }
            val year = o.optInt("ProductionYear", 0).takeIf { it in 1900..2100 }
            val epCount = if (isSeries) o.optInt("RecursiveItemCount", o.optInt("ChildCount", 0)).takeIf { it > 0 } else null
            add(
                RecommendationCandidate(
                    id = id,
                    title = name,
                    mediaType = if (isSeries) "series" else "movie",
                    genres = genres,
                    tags = tags,
                    tmdbId = parseTmdbId(o.optJSONObject("ProviderIds")),
                    year = year,
                    rating = community,
                    episodeCount = epCount,
                    overview = o.optString("Overview").trim().takeIf { it.isNotBlank() },
                    posterUrl = backdropUrl,
                    originalLanguage = lang,
                    isAnime = RecommendationGenreHelpers.isLikelyAnime(genres, lang, path),
                    isLocalLibrary = true,
                    reason = if (isNew) "NEW" else "FOR YOU",
                    metadataSource = "local",
                ),
            )
        }
    }

    internal fun readStringArray(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf(String::isNotEmpty) }
    }

    internal fun parseTmdbId(providerIds: JSONObject?): Int? {
        val raw = providerIds?.optString("Tmdb")?.trim().orEmpty()
        return raw.toIntOrNull()?.takeIf { it > 0 }
    }

    internal fun parseIsoEpochMs(raw: String?): Long? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        return runCatching { Instant.parse(text).toEpochMilli() }
            .recoverCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }
            .getOrNull()
    }
}
