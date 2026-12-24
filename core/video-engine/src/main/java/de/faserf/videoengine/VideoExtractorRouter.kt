// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine

import de.faserf.common.FaserfLogger
import de.faserf.videoengine.config.RuntimeExtractorConfigStore
import de.faserf.videoengine.enhancements.ContentFilterEngine
import de.faserf.videoengine.enhancements.DeArrowClient
import de.faserf.videoengine.enhancements.ReturnYouTubeDislikeClient
import de.faserf.videoengine.enhancements.SponsorBlockClient
import de.faserf.videoengine.innertube.InnerTubeClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Tiered Video Extractor orchestrator:
 * - Tier 0: Built-in InnerTube client
 * - Tier 1: Media Hub `/api/v1/video/*` sidecar
 * - Tier 2: Piped REST fallback instances
 * Plus SponsorBlock, DeArrow, RYD, and ContentFilter enrichment.
 */
class VideoExtractorRouter(
    private val configStore: RuntimeExtractorConfigStore = RuntimeExtractorConfigStore(),
    private val innerTube: InnerTubeClient = InnerTubeClient(configStore),
    private val sponsorBlock: SponsorBlockClient = SponsorBlockClient(),
    private val deArrow: DeArrowClient = DeArrowClient(),
    private val ryd: ReturnYouTubeDislikeClient = ReturnYouTubeDislikeClient(),
    private val httpClient: OkHttpClient = defaultHttpClient,
    private val mediaHubUrlProvider: () -> String = { "" },
    private val mediaHubTokenProvider: () -> String = { "" },
) {
    suspend fun resolveFeed(
        browseId: String = "FEwhat_to_watch",
        continuation: String = "",
        settings: VideoSettingsConfig = VideoSettingsConfig.DEFAULT,
    ): Pair<List<VideoFeedCard>, String> {
        val raw = when (settings.backendMode) {
            VideoBackendMode.SERVER_ONLY -> fetchMediaHubFeed(browseId, continuation)
            VideoBackendMode.NATIVE_ONLY -> innerTube.browse(browseId, continuation)
            VideoBackendMode.NATIVE_AUTO, VideoBackendMode.EXTERNAL_BRIDGE -> {
                val t0 = innerTube.browse(browseId, continuation)
                when {
                    t0.first.isNotEmpty() -> t0
                    settings.serverSidecarFallback -> fetchMediaHubFeed(browseId, continuation).takeIf { it.first.isNotEmpty() }
                        ?: fetchPipedTrending()
                    else -> fetchPipedTrending()
                }
            }
        }
        val filtered = ContentFilterEngine.filter(raw.first, settings)
        val enriched = if (settings.deArrowEnabled && (settings.deArrowTitles || settings.deArrowThumbnails)) {
            enrichFeedCardsWithDeArrow(filtered, settings)
        } else {
            filtered
        }
        return enriched to raw.second
    }

    suspend fun search(
        query: String,
        continuation: String = "",
        settings: VideoSettingsConfig = VideoSettingsConfig.DEFAULT,
    ): Pair<List<VideoFeedCard>, String> {
        if (query.isBlank() && continuation.isBlank()) return emptyList<VideoFeedCard>() to ""
        val raw = when (settings.backendMode) {
            VideoBackendMode.SERVER_ONLY -> fetchMediaHubSearch(query, continuation)
            VideoBackendMode.NATIVE_ONLY -> innerTube.search(query, continuation)
            VideoBackendMode.NATIVE_AUTO, VideoBackendMode.EXTERNAL_BRIDGE -> {
                val t0 = innerTube.search(query, continuation)
                when {
                    t0.first.isNotEmpty() -> t0
                    settings.serverSidecarFallback -> fetchMediaHubSearch(query, continuation).takeIf { it.first.isNotEmpty() }
                        ?: fetchPipedSearch(query)
                    else -> fetchPipedSearch(query)
                }
            }
        }
        return ContentFilterEngine.filter(raw.first, settings) to raw.second
    }

    suspend fun resolvePlayback(
        videoId: String,
        settings: VideoSettingsConfig = VideoSettingsConfig.DEFAULT,
    ): VideoPlaybackBundle? = coroutineScope {
        if (videoId.isBlank()) return@coroutineScope null
        val sbDeferred = if (settings.sponsorBlockEnabled) {
            async { sponsorBlock.fetchSegments(videoId) }
        } else {
            null
        }
        val daDeferred = if (settings.deArrowEnabled) {
            async { deArrow.fetchBranding(videoId) }
        } else {
            null
        }
        val rydDeferred = if (settings.rydEnabled) {
            async { ryd.fetchVotes(videoId) }
        } else {
            null
        }

        val bundle = when (settings.backendMode) {
            VideoBackendMode.SERVER_ONLY -> fetchMediaHubPlayback(videoId)
            VideoBackendMode.NATIVE_ONLY -> innerTube.player(videoId)
            VideoBackendMode.NATIVE_AUTO, VideoBackendMode.EXTERNAL_BRIDGE -> {
                innerTube.player(videoId)
                    ?: (if (settings.serverSidecarFallback) fetchMediaHubPlayback(videoId) else null)
                    ?: fetchPipedPlayback(videoId)
            }
        } ?: return@coroutineScope null

        val segments = sbDeferred?.await().orEmpty()
        val branding = daDeferred?.await()
        val stats = rydDeferred?.await()
        val title = if (settings.deArrowTitles && !branding?.title.isNullOrBlank()) branding!!.title!! else bundle.title
        val thumb = if (settings.deArrowThumbnails && !branding?.thumbnailUrl.isNullOrBlank()) branding!!.thumbnailUrl!! else bundle.thumbnailUrl
        bundle.copy(
            title = title,
            thumbnailUrl = thumb,
            sponsorSegments = segments,
            deArrow = branding,
            rydStats = stats,
            relatedVideos = ContentFilterEngine.filter(bundle.relatedVideos, settings),
        )
    }

    suspend fun fetchComments(
        videoId: String,
        continuation: String,
        settings: VideoSettingsConfig = VideoSettingsConfig.DEFAULT,
    ): Pair<List<VideoComment>, String> {
        if (settings.backendMode == VideoBackendMode.SERVER_ONLY) {
            return fetchMediaHubComments(videoId, continuation)
        }
        val native = innerTube.fetchComments(continuation)
        if (native.first.isNotEmpty() || settings.backendMode == VideoBackendMode.NATIVE_ONLY) return native
        return if (settings.serverSidecarFallback) fetchMediaHubComments(videoId, continuation) else native
    }

    suspend fun checkHealth(): List<VideoExtractorHealth> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis() / 1000L
        val results = ArrayList<VideoExtractorHealth>()
        val t0Start = System.currentTimeMillis()
        val t0Ok = runCatching { innerTube.browse("FEwhat_to_watch").first.isNotEmpty() }
            .onFailure { FaserfLogger.d(TAG, "Tier 0 health probe failed: ${it.message}") }
            .getOrDefault(false)
        results.add(
            VideoExtractorHealth(
                tier = "innertube",
                available = t0Ok,
                latencyMs = System.currentTimeMillis() - t0Start,
                activeProfile = configStore.current().profiles.firstOrNull()?.id.orEmpty(),
                detail = if (t0Ok) "OK" else "Unavailable",
                checkedAtEpochSec = now,
            ),
        )
        val hubUrl = mediaHubUrlProvider().trim().trimEnd('/')
        if (hubUrl.isNotBlank()) {
            val t1Start = System.currentTimeMillis()
            val t1Ok = probeHttpOk("$hubUrl/api/v1/video/health", mediaHubTokenProvider())
            results.add(
                VideoExtractorHealth(
                    tier = "media_hub",
                    available = t1Ok,
                    latencyMs = System.currentTimeMillis() - t1Start,
                    detail = if (t1Ok) "OK" else "Unreachable",
                    checkedAtEpochSec = now,
                ),
            )
        }
        val pipedBase = configStore.current().pipedFallbackInstances.firstOrNull().orEmpty()
        if (pipedBase.isNotBlank()) {
            val t2Start = System.currentTimeMillis()
            val t2Ok = probeHttpOk("$pipedBase/trending?region=US", "")
            results.add(
                VideoExtractorHealth(
                    tier = "piped",
                    available = t2Ok,
                    latencyMs = System.currentTimeMillis() - t2Start,
                    detail = if (t2Ok) "OK" else "Unreachable",
                    checkedAtEpochSec = now,
                ),
            )
        }
        results
    }

    private suspend fun enrichFeedCardsWithDeArrow(
        cards: List<VideoFeedCard>,
        settings: VideoSettingsConfig,
    ): List<VideoFeedCard> = coroutineScope {
        cards.mapIndexed { idx, card ->
            if (idx >= 12) return@mapIndexed async { card }
            async {
                val da = deArrow.fetchBranding(card.id) ?: return@async card
                card.copy(
                    title = if (settings.deArrowTitles && !da.title.isNullOrBlank()) da.title else card.title,
                    thumbnailUrl = if (settings.deArrowThumbnails && !da.thumbnailUrl.isNullOrBlank()) da.thumbnailUrl else card.thumbnailUrl,
                    deArrowApplied = true,
                )
            }
        }.map { it.await() }
    }

    private suspend fun fetchMediaHubFeed(browseId: String, continuation: String): Pair<List<VideoFeedCard>, String> {
        val hub = mediaHubUrlProvider().trim().trimEnd('/')
        if (hub.isBlank()) return emptyList<VideoFeedCard>() to ""
        val q = "browse_id=${enc(browseId)}&continuation=${enc(continuation)}"
        val json = getJson("$hub/api/v1/video/feed?$q", mediaHubTokenProvider()) ?: return emptyList<VideoFeedCard>() to ""
        return parseGenericCards(json.optJSONArray("items")) to json.optString("continuation", "")
    }

    private suspend fun fetchMediaHubSearch(query: String, continuation: String): Pair<List<VideoFeedCard>, String> {
        val hub = mediaHubUrlProvider().trim().trimEnd('/')
        if (hub.isBlank()) return emptyList<VideoFeedCard>() to ""
        val q = "q=${enc(query)}&continuation=${enc(continuation)}"
        val json = getJson("$hub/api/v1/video/search?$q", mediaHubTokenProvider()) ?: return emptyList<VideoFeedCard>() to ""
        return parseGenericCards(json.optJSONArray("items")) to json.optString("continuation", "")
    }

    private suspend fun fetchMediaHubPlayback(videoId: String): VideoPlaybackBundle? {
        val hub = mediaHubUrlProvider().trim().trimEnd('/')
        if (hub.isBlank()) return null
        val json = getJson("$hub/api/v1/video/playback/${enc(videoId)}", mediaHubTokenProvider()) ?: return null
        return VideoPlaybackBundle(
            videoId = json.optString("videoId", videoId),
            title = json.optString("title"),
            channelName = json.optString("channelName"),
            channelId = json.optString("channelId"),
            durationSec = json.optLong("durationSec", 0L),
            thumbnailUrl = json.optString("thumbnailUrl"),
            hlsManifestUrl = json.optString("hlsManifestUrl"),
            sourceTier = "media_hub",
        )
    }

    private suspend fun fetchMediaHubComments(videoId: String, continuation: String): Pair<List<VideoComment>, String> {
        val hub = mediaHubUrlProvider().trim().trimEnd('/')
        if (hub.isBlank()) return emptyList<VideoComment>() to ""
        val json = getJson("$hub/api/v1/video/comments/${enc(videoId)}?continuation=${enc(continuation)}", mediaHubTokenProvider())
            ?: return emptyList<VideoComment>() to ""
        val arr = json.optJSONArray("comments") ?: return emptyList<VideoComment>() to ""
        val list = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            VideoComment(
                id = o.optString("id"), author = o.optString("author"), authorAvatarUrl = o.optString("authorAvatarUrl"),
                text = o.optString("text"), publishedText = o.optString("publishedText"),
                likeCountText = o.optString("likeCountText"), replyCount = o.optInt("replyCount", 0),
                isPinned = o.optBoolean("isPinned", false), isCreator = o.optBoolean("isCreator", false),
            )
        }
        return list to json.optString("continuation", "")
    }

    private suspend fun fetchPipedTrending(): Pair<List<VideoFeedCard>, String> {
        for (inst in configStore.current().pipedFallbackInstances) {
            val arr = getJsonArray("${inst.trimEnd('/')}/trending?region=US") ?: continue
            val cards = parsePipedCards(arr)
            if (cards.isNotEmpty()) return cards to ""
        }
        return emptyList<VideoFeedCard>() to ""
    }

    private suspend fun fetchPipedSearch(query: String): Pair<List<VideoFeedCard>, String> {
        for (inst in configStore.current().pipedFallbackInstances) {
            val obj = getJson("${inst.trimEnd('/')}/search?q=${enc(query)}&filter=videos", "") ?: continue
            val cards = parsePipedCards(obj.optJSONArray("items"))
            if (cards.isNotEmpty()) return cards to obj.optString("nextpage", "")
        }
        return emptyList<VideoFeedCard>() to ""
    }

    private suspend fun fetchPipedPlayback(videoId: String): VideoPlaybackBundle? {
        for (inst in configStore.current().pipedFallbackInstances) {
            val obj = getJson("${inst.trimEnd('/')}/streams/${enc(videoId)}", "") ?: continue
            val hls = obj.optString("hls")
            val streams = obj.optJSONArray("videoStreams")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    val s = arr.optJSONObject(i) ?: return@mapNotNull null
                    val url = s.optString("url")
                    if (url.isBlank()) return@mapNotNull null
                    VideoStreamFormat(
                        itag = s.optInt("itag", 0),
                        url = url,
                        mimeType = s.optString("mimeType"),
                        width = s.optInt("width", 0),
                        height = s.optInt("height", 0),
                        fps = s.optInt("fps", 0),
                        bitrate = s.optLong("bitrate", 0L),
                        qualityLabel = s.optString("quality"),
                        isMuxed = !s.optBoolean("videoOnly", true),
                    )
                }
            }.orEmpty()
            if (hls.isNotBlank() || streams.isNotEmpty()) {
                return VideoPlaybackBundle(
                    videoId = videoId,
                    title = obj.optString("title"),
                    channelName = obj.optString("uploader"),
                    description = obj.optString("description"),
                    durationSec = obj.optLong("duration", 0L),
                    viewCount = obj.optLong("views", 0L),
                    isLive = obj.optBoolean("livestream", false),
                    thumbnailUrl = obj.optString("thumbnailUrl"),
                    hlsManifestUrl = hls,
                    videoStreams = streams,
                    sourceTier = "piped",
                )
            }
        }
        return null
    }

    private fun parsePipedCards(arr: JSONArray?): List<VideoFeedCard> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("url").substringAfter("v=").substringBefore("&").trim()
            if (id.isEmpty()) return@mapNotNull null
            VideoFeedCard(
                id = id,
                title = o.optString("title"),
                channelName = o.optString("uploaderName"),
                thumbnailUrl = o.optString("thumbnail"),
                durationSec = o.optLong("duration", 0L),
                viewCountText = o.optLong("views", 0L).takeIf { it > 0 }?.toString().orEmpty(),
                publishedText = o.optString("uploadedDate"),
                isShort = o.optBoolean("isShort", false),
                isLive = o.optLong("duration", 0L) <= 0L && o.optString("uploadedDate").contains("live", ignoreCase = true),
            )
        }
    }

    private fun parseGenericCards(arr: JSONArray?): List<VideoFeedCard> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").ifBlank { o.optString("videoId") }
            if (id.isBlank()) return@mapNotNull null
            VideoFeedCard(
                id = id,
                title = o.optString("title"),
                channelName = o.optString("channelName"),
                channelId = o.optString("channelId"),
                thumbnailUrl = o.optString("thumbnailUrl"),
                durationText = o.optString("durationText"),
                durationSec = o.optLong("durationSec", 0L),
                viewCountText = o.optString("viewCountText"),
                publishedText = o.optString("publishedText"),
                isLive = o.optBoolean("isLive", false),
                isShort = o.optBoolean("isShort", false),
            )
        }
    }

    private suspend fun getJson(url: String, bearer: String): JSONObject? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).apply { if (bearer.isNotBlank()) header("Authorization", "Bearer $bearer") }.build()
        runCatching {
            httpClient.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return@withContext null
                JSONObject(r.body?.string().orEmpty())
            }
        }.onFailure { FaserfLogger.w(TAG, "GET $url failed: ${it.message}", it) }.getOrNull()
    }

    private suspend fun getJsonArray(url: String): JSONArray? = withContext(Dispatchers.IO) {
        runCatching {
            httpClient.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) return@withContext null
                JSONArray(r.body?.string().orEmpty())
            }
        }.onFailure { FaserfLogger.w(TAG, "GET $url failed: ${it.message}", it) }.getOrNull()
    }

    private fun probeHttpOk(url: String, bearer: String): Boolean = runCatching {
        val req = Request.Builder().url(url).apply { if (bearer.isNotBlank()) header("Authorization", "Bearer $bearer") }.build()
        httpClient.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    private fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    companion object {
        private const val TAG = "VideoExtractorRouter"
        private val defaultHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
        }
    }
}
