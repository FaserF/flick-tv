package de.faserf.videohub

import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.videobridge.VideoFeedItem
import de.faserf.videobridge.VideoFeedKind
import de.faserf.videobridge.VideoFeedShelf
import de.faserf.videobridge.VideoSearchResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * REST fallback feed & search provider for smartphones and retail Google TV devices where
 * `TvContractCompat` (`READ_EPG_DATA`) returns empty shelves. Queries Media Hub `/api/v1/video/...`
 * first and falls back to Piped REST API.
 */
object VideoRestFeedProvider {
    private const val TAG = "VideoRestFeedProvider"
    private const val DEFAULT_PIPED_BASE = "https://pipedapi.kavin.rocks"

    private val defaultHttp = FaserfHttpPool.client(connectTimeoutMs = 6_000, readTimeoutMs = 9_000)

    suspend fun fetchFallbackShelves(
        mediaHubUrl: String = "",
        mediaHubToken: String = "",
        pipedBaseUrl: String = DEFAULT_PIPED_BASE,
        httpClient: OkHttpClient = defaultHttp,
    ): List<VideoFeedShelf> = withContext(Dispatchers.IO) {
        val hub = mediaHubUrl.trim().trimEnd('/')
        if (hub.isNotBlank()) {
            val fromHub = fetchHubFeed(httpClient, hub, mediaHubToken.trim(), "recommended")
            if (fromHub.isNotEmpty()) {
                return@withContext listOf(
                    VideoFeedShelf(
                        id = "rest_recommended",
                        title = "Recommended & Trending",
                        kind = VideoFeedKind.RECOMMENDED,
                        sourcePackage = "mediahub",
                        items = fromHub,
                    ),
                )
            }
        }
        val piped = pipedBaseUrl.trim().trimEnd('/').ifBlank { DEFAULT_PIPED_BASE }
        val fromPiped = fetchPipedTrending(httpClient, piped)
        if (fromPiped.isEmpty()) emptyList()
        else listOf(
            VideoFeedShelf(
                id = "piped_trending",
                title = "Trending",
                kind = VideoFeedKind.RECOMMENDED,
                sourcePackage = "piped",
                items = fromPiped,
            ),
        )
    }

    suspend fun searchFallback(
        query: String,
        mediaHubUrl: String = "",
        mediaHubToken: String = "",
        pipedBaseUrl: String = DEFAULT_PIPED_BASE,
        httpClient: OkHttpClient = defaultHttp,
    ): List<VideoSearchResult> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        val hub = mediaHubUrl.trim().trimEnd('/')
        if (hub.isNotBlank()) {
            val fromHub = searchHub(httpClient, hub, mediaHubToken.trim(), clean)
            if (fromHub.isNotEmpty()) return@withContext fromHub
        }
        val piped = pipedBaseUrl.trim().trimEnd('/').ifBlank { DEFAULT_PIPED_BASE }
        searchPiped(httpClient, piped, clean)
    }

    private fun fetchHubFeed(http: OkHttpClient, hub: String, token: String, kind: String): List<VideoFeedItem> =
        runCatching {
            val reqBuilder = Request.Builder().url("$hub/api/v1/video/feed?kind=${URLEncoder.encode(kind, "UTF-8")}&limit=24")
            if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer $token")
            http.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("items") ?: JSONArray()
                parseNormalizedItems(arr)
            }
        }.onFailure { FaserfLogger.w(TAG, "Hub video feed failed", it) }.getOrDefault(emptyList())

    private fun searchHub(http: OkHttpClient, hub: String, token: String, query: String): List<VideoSearchResult> =
        runCatching {
            val q = URLEncoder.encode(query, "UTF-8")
            val reqBuilder = Request.Builder().url("$hub/api/v1/video/search?q=$q&limit=24")
            if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer $token")
            http.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("items") ?: JSONArray()
                parseNormalizedSearch(arr)
            }
        }.onFailure { FaserfLogger.w(TAG, "Hub video search failed", it) }.getOrDefault(emptyList())

    private fun fetchPipedTrending(http: OkHttpClient, piped: String): List<VideoFeedItem> = runCatching {
        val req = Request.Builder().url("$piped/trending?region=DE").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use emptyList()
            val arr = JSONArray(resp.body?.string().orEmpty())
            parsePipedArray(arr).take(24)
        }
    }.onFailure { FaserfLogger.w(TAG, "Piped trending failed", it) }.getOrDefault(emptyList())

    private fun searchPiped(http: OkHttpClient, piped: String, query: String): List<VideoSearchResult> = runCatching {
        val q = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder().url("$piped/search?q=$q&filter=videos").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use emptyList()
            val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("items") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val vid = de.faserf.videobridge.VideoBridgeResolver.extractYouTubeVideoId(o.optString("url")) ?: continue
                    val title = o.optString("title").trim()
                    if (title.isBlank()) continue
                    add(
                        VideoSearchResult(
                            id = vid,
                            videoId = vid,
                            title = title,
                            description = o.optString("uploaderName"),
                            thumbnailUrl = o.optString("thumbnail"),
                            durationMillis = o.optLong("duration", 0L).coerceAtLeast(0L) * 1000L,
                            sourcePackage = "piped",
                            playbackUrl = "https://www.youtube.com/watch?v=$vid",
                        ),
                    )
                }
            }
        }
    }.onFailure { FaserfLogger.w(TAG, "Piped search failed", it) }.getOrDefault(emptyList())

    private fun parseNormalizedItems(arr: JSONArray): List<VideoFeedItem> = buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val vid = o.optString("video_id").ifBlank { o.optString("id") }.trim()
            val title = o.optString("title").trim()
            if (vid.isBlank() || title.isBlank()) continue
            add(
                VideoFeedItem(
                    id = vid,
                    videoId = vid,
                    title = title,
                    channelName = o.optString("channel_name"),
                    thumbnailUrl = o.optString("thumbnail_url"),
                    durationMillis = o.optLong("duration_ms", 0L),
                    isLive = o.optBoolean("is_live", false),
                    playbackUrl = o.optString("watch_url", "https://www.youtube.com/watch?v=$vid"),
                    kind = VideoFeedKind.RECOMMENDED,
                    sourcePackage = "mediahub",
                ),
            )
        }
    }

    private fun parseNormalizedSearch(arr: JSONArray): List<VideoSearchResult> = buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val vid = o.optString("video_id").ifBlank { o.optString("id") }.trim()
            val title = o.optString("title").trim()
            if (vid.isBlank() || title.isBlank()) continue
            add(
                VideoSearchResult(
                    id = vid,
                    videoId = vid,
                    title = title,
                    description = o.optString("channel_name"),
                    thumbnailUrl = o.optString("thumbnail_url"),
                    durationMillis = o.optLong("duration_ms", 0L),
                    sourcePackage = "mediahub",
                    playbackUrl = o.optString("watch_url", "https://www.youtube.com/watch?v=$vid"),
                ),
            )
        }
    }

    private fun parsePipedArray(arr: JSONArray): List<VideoFeedItem> = buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val vid = de.faserf.videobridge.VideoBridgeResolver.extractYouTubeVideoId(o.optString("url")) ?: continue
            val title = o.optString("title").trim()
            if (title.isBlank()) continue
            val durSec = o.optLong("duration", 0L)
            add(
                VideoFeedItem(
                    id = vid,
                    videoId = vid,
                    title = title,
                    channelName = o.optString("uploaderName"),
                    thumbnailUrl = o.optString("thumbnail"),
                    durationMillis = durSec.coerceAtLeast(0L) * 1000L,
                    isLive = durSec < 0L,
                    playbackUrl = "https://www.youtube.com/watch?v=$vid",
                    kind = VideoFeedKind.RECOMMENDED,
                    sourcePackage = "piped",
                ),
            )
        }
    }
}
