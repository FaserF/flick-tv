// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import de.faserf.recommendation.EveningFeedPayload
import de.faserf.recommendation.RecommendationCandidate
import de.faserf.recommendation.WeeklyDigestPayload
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Unified 3-rail Evening Feed result shared by StreamHub plugin responses,
 * native on-device fallback computation, and SWR disk cache hydration.
 */
data class EveningFeedResult(
    val presetId: String = "all",
    val catchUpNewEpisodes: List<JellyfinRecItem> = emptyList(),
    val localLibraryPicks: List<JellyfinRecItem> = emptyList(),
    val seerrDiscoveryPicks: List<JellyfinRecItem> = emptyList(),
    val signature: String = "",
    val generatedAtIso: String? = null,
    val fromCache: Boolean = false,
    val stale: Boolean = false,
    val source: String = "local_fallback",
) {
    val isEmpty: Boolean
        get() = catchUpNewEpisodes.isEmpty() && localLibraryPicks.isEmpty() && seerrDiscoveryPicks.isEmpty()

    fun toJson(): String = JSONObject().apply {
        put("presetId", presetId)
        put("catchUpNewEpisodes", itemsToJson(catchUpNewEpisodes))
        put("localLibraryPicks", itemsToJson(localLibraryPicks))
        put("seerrDiscoveryPicks", itemsToJson(seerrDiscoveryPicks))
        put("signature", signature)
        if (!generatedAtIso.isNullOrBlank()) put("generatedAtIso", generatedAtIso)
        put("source", source)
    }.toString()

    companion object {
        fun fromJson(raw: String, fromCache: Boolean, stale: Boolean): EveningFeedResult? {
            if (raw.isBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                EveningFeedResult(
                    presetId = obj.optString("presetId", "all").ifBlank { "all" },
                    catchUpNewEpisodes = itemsFromJson(obj.optJSONArray("catchUpNewEpisodes")),
                    localLibraryPicks = itemsFromJson(obj.optJSONArray("localLibraryPicks")),
                    seerrDiscoveryPicks = itemsFromJson(obj.optJSONArray("seerrDiscoveryPicks")),
                    signature = obj.optString("signature", ""),
                    generatedAtIso = obj.optString("generatedAtIso").takeIf { it.isNotBlank() },
                    fromCache = fromCache,
                    stale = stale,
                    source = obj.optString("source", "cache").ifBlank { "cache" },
                )
            }.onFailure { err ->
                FaserfLogger.d("EveningFeed", "Ignoring invalid cached evening feed JSON: ${err.message}")
            }.getOrNull()
        }

        internal fun itemsToJson(items: List<JellyfinRecItem>): JSONArray = JSONArray().apply {
            for (item in items) {
                put(
                    JSONObject().apply {
                        put("id", item.id)
                        put("title", item.title)
                        put("subtitle", item.subtitle)
                        put("year", item.year)
                        put("imdb", item.imdb)
                        put("rottenTomatoes", item.rottenTomatoes)
                        put("qualityTag", item.qualityTag)
                        put("backdropUrl", item.backdropUrl)
                        put("reasonTag", item.reasonTag)
                        put("isNew", item.isNew)
                        put("mediaType", item.mediaType)
                        put("genres", JSONArray(item.genres))
                        put("score", item.score)
                        put("isAnime", item.isAnime)
                        put("isLocalLibrary", item.isLocalLibrary)
                        put("source", item.source)
                        if (item.episodeCount != null) put("episodeCount", item.episodeCount)
                        if (item.episodeRuntimeMin != null) put("episodeRuntimeMin", item.episodeRuntimeMin)
                        put("newRegularEpisodeCount", item.newRegularEpisodeCount)
                        put("hasNewEpisodesWithin30d", item.hasNewEpisodesWithin30d)
                        if (item.voteCount != null) put("voteCount", item.voteCount)
                    },
                )
            }
        }

        internal fun itemsFromJson(arr: JSONArray?): List<JellyfinRecItem> {
            if (arr == null) return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").trim()
                    val title = o.optString("title").trim()
                    if (id.isBlank() || title.isBlank()) continue
                    val gArr = o.optJSONArray("genres")
                    val genres = if (gArr == null) emptyList() else {
                        (0 until gArr.length()).mapNotNull { gArr.optString(it).takeIf(String::isNotBlank) }
                    }
                    add(
                        JellyfinRecItem(
                            id = id,
                            title = title,
                            subtitle = o.optString("subtitle", ""),
                            year = o.optString("year", ""),
                            imdb = o.optString("imdb", ""),
                            rottenTomatoes = o.optString("rottenTomatoes", ""),
                            qualityTag = o.optString("qualityTag", ""),
                            backdropUrl = o.optString("backdropUrl", ""),
                            reasonTag = o.optString("reasonTag", ""),
                            isNew = o.optBoolean("isNew", false),
                            mediaType = o.optString("mediaType", "Movie"),
                            genres = genres,
                            score = o.optDouble("score", 0.0),
                            isAnime = o.optBoolean("isAnime", false),
                            isLocalLibrary = o.optBoolean("isLocalLibrary", true),
                            source = o.optString("source", "local"),
                            episodeCount = if (o.has("episodeCount") && !o.isNull("episodeCount")) o.optInt("episodeCount") else null,
                            episodeRuntimeMin = if (o.has("episodeRuntimeMin") && !o.isNull("episodeRuntimeMin")) o.optInt("episodeRuntimeMin") else null,
                            newRegularEpisodeCount = o.optInt("newRegularEpisodeCount", 0),
                            hasNewEpisodesWithin30d = o.optBoolean("hasNewEpisodesWithin30d", false),
                            voteCount = if (o.has("voteCount") && !o.isNull("voteCount")) o.optInt("voteCount") else null,
                        ),
                    )
                }
            }
        }
    }
}

/**
 * Weekly digest summary returned by StreamHub `/StreamHub/Recommendations/Digest`
 * or synthesized locally from SWR evening feed cache.
 */
data class WeeklyDigestResult(
    val title: String,
    val summary: String,
    val items: List<JellyfinRecItem> = emptyList(),
    val generatedAtIso: String? = null,
    val periodStartIso: String? = null,
    val periodEndIso: String? = null,
    val fromCache: Boolean = false,
    val stale: Boolean = false,
    val source: String = "streamhub",
) {
    fun toJson(): String = JSONObject().apply {
        put("title", title)
        put("summary", summary)
        put("items", EveningFeedResult.itemsToJson(items))
        if (!generatedAtIso.isNullOrBlank()) put("generatedAtIso", generatedAtIso)
        if (!periodStartIso.isNullOrBlank()) put("periodStartIso", periodStartIso)
        if (!periodEndIso.isNullOrBlank()) put("periodEndIso", periodEndIso)
        put("source", source)
    }.toString()

    companion object {
        fun fromPayload(payload: WeeklyDigestPayload, source: String = "streamhub"): WeeklyDigestResult =
            WeeklyDigestResult(
                title = payload.title,
                summary = payload.summary,
                items = payload.items.map { it.toJellyfinRecItem(source = source) },
                generatedAtIso = payload.generatedAtIso,
                periodStartIso = payload.periodStartIso,
                periodEndIso = payload.periodEndIso,
                source = source,
            )

        fun fromJson(raw: String, fromCache: Boolean, stale: Boolean): WeeklyDigestResult? {
            if (raw.isBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                WeeklyDigestResult(
                    title = obj.optString("title", ""),
                    summary = obj.optString("summary", ""),
                    items = EveningFeedResult.itemsFromJson(obj.optJSONArray("items")),
                    generatedAtIso = obj.optString("generatedAtIso").takeIf { it.isNotBlank() },
                    periodStartIso = obj.optString("periodStartIso").takeIf { it.isNotBlank() },
                    periodEndIso = obj.optString("periodEndIso").takeIf { it.isNotBlank() },
                    fromCache = fromCache,
                    stale = stale,
                    source = obj.optString("source", "cache").ifBlank { "cache" },
                )
            }.onFailure { err ->
                FaserfLogger.d("EveningFeed", "Ignoring invalid cached digest JSON: ${err.message}")
            }.getOrNull()
        }
    }
}

internal fun RecommendationCandidate.toJellyfinRecItem(
    overrideReason: String? = null,
    score: Double = 0.0,
    source: String = metadataSource,
): JellyfinRecItem {
    val isNew = hasNewEpisodesWithin30d || reason.equals("NEW", ignoreCase = true) || reason.contains("NEW EP", ignoreCase = true)
    return JellyfinRecItem(
        id = id,
        title = title,
        subtitle = overview.orEmpty().take(90),
        year = year?.toString().orEmpty(),
        imdb = rating?.takeIf { it > 0.0 }?.let { String.format(Locale.US, "%.1f", it) }.orEmpty(),
        backdropUrl = posterUrl.orEmpty(),
        reasonTag = overrideReason ?: reason.ifBlank { "FOR YOU" },
        isNew = isNew,
        mediaType = if (mediaType.equals("movie", ignoreCase = true)) "Movie" else "Series",
        genres = genres,
        score = score,
        isAnime = isAnime,
        isLocalLibrary = isLocalLibrary,
        source = source,
        episodeCount = episodeCount,
        episodeRuntimeMin = episodeRuntimeMin,
        newRegularEpisodeCount = newRegularEpisodeCount,
        hasNewEpisodesWithin30d = hasNewEpisodesWithin30d,
        voteCount = voteCount,
    )
}

internal fun JellyfinRecItem.toCandidate(): RecommendationCandidate = RecommendationCandidate(
    id = id,
    title = title,
    mediaType = if (mediaType.equals("Movie", ignoreCase = true)) "movie" else "series",
    genres = genres,
    year = year.toIntOrNull(),
    rating = imdb.toDoubleOrNull(),
    voteCount = voteCount,
    episodeCount = episodeCount,
    overview = subtitle.takeIf { it.isNotBlank() },
    posterUrl = backdropUrl.takeIf { it.isNotBlank() },
    isAnime = isAnime,
    isLocalLibrary = isLocalLibrary,
    reason = reasonTag,
    metadataSource = source,
    episodeRuntimeMin = episodeRuntimeMin,
    newRegularEpisodeCount = newRegularEpisodeCount,
    hasNewEpisodesWithin30d = hasNewEpisodesWithin30d,
)

internal fun EveningFeedPayload.toResult(seerrItems: List<JellyfinRecItem> = emptyList()): EveningFeedResult {
    val catchUp = continuingItems.map { it.toJellyfinRecItem(overrideReason = it.reason.ifBlank { "NEW EPISODES" }, source = "streamhub") }
    val local = items.filter { it.isLocalLibrary || !it.metadataSource.equals("seerr", ignoreCase = true) }
        .map { it.toJellyfinRecItem(source = "streamhub") }
    val remoteSeerr = items.filter { !it.isLocalLibrary && it.metadataSource.equals("seerr", ignoreCase = true) }
        .map { it.toJellyfinRecItem(source = "seerr") }
    return EveningFeedResult(
        presetId = presetId,
        catchUpNewEpisodes = catchUp,
        localLibraryPicks = local,
        seerrDiscoveryPicks = remoteSeerr.ifEmpty { seerrItems },
        signature = signature,
        generatedAtIso = generatedAtIso,
        fromCache = false,
        stale = stale,
        source = "streamhub",
    )
}
