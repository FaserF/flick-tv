package de.faserf.videohub

import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class VideoSponsorSegment(
    val category: String,
    val startMs: Long,
    val endMs: Long,
)

data class ResolvedVideoStream(
    val videoId: String,
    val streamUrl: String,
    val mimeType: String = "",
    val headers: Map<String, String> = emptyMap(),
    val title: String = "",
    val channelName: String = "",
    val thumbnailUrl: String = "",
    val durationMs: Long = 0L,
    val isLive: Boolean = false,
    val watchUrl: String = "",
    val sponsorSegments: List<VideoSponsorSegment> = emptyList(),
)

/**
 * Resolves direct playable MP4/HLS/DASH stream URLs and SponsorBlock chapters via
 * Media Hub `/api/v1/video/resolve` with Piped REST fallback.
 * Returns `null` when unresolved so callers can seamlessly launch SmartTube/NewPipe/ReVanced/YouTube.
 */
object VideoStreamResolver {
    private const val TAG = "VideoStreamResolver"
    private const val DEFAULT_PIPED_BASE = "https://pipedapi.kavin.rocks"
    private const val SPONSORBLOCK_API = "https://sponsor.ajay.app/api/skipSegments"
    private val VIDEO_ID_RE = Regex("^[A-Za-z0-9_-]{11}$")
    private val URL_ID_RE = Regex("(?:v=|youtu\\.be/|/shorts/|/embed/)([A-Za-z0-9_-]{11})")

    private val defaultHttp = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    fun extractVideoId(raw: String): String? {
        val clean = raw.trim()
        if (VIDEO_ID_RE.matches(clean)) return clean
        return URL_ID_RE.find(clean)?.groupValues?.getOrNull(1)
    }

    fun findSkipTargetMs(positionMs: Long, segments: List<VideoSponsorSegment>): Long? {
        val seg = segments.firstOrNull { positionMs in it.startMs until (it.endMs - 250L) } ?: return null
        return seg.endMs
    }

    suspend fun resolve(
        urlOrId: String,
        mediaHubUrl: String = "",
        mediaHubToken: String = "",
        pipedBaseUrl: String = DEFAULT_PIPED_BASE,
        httpClient: OkHttpClient = defaultHttp,
    ): ResolvedVideoStream? = withContext(Dispatchers.IO) {
        val trimmed = urlOrId.trim()
        if (trimmed.isBlank()) return@withContext null
        // Already a direct HTTP video/HLS/DASH stream (e.g. Jellyfin / IPTV).
        val low = trimmed.lowercase()
        if ((low.startsWith("http://") || low.startsWith("https://")) &&
            (low.contains(".m3u8") || low.contains(".mpd") || low.contains(".mp4") || low.contains("/videos/"))
        ) {
            return@withContext ResolvedVideoStream(
                videoId = trimmed.hashCode().toString(),
                streamUrl = trimmed,
                mimeType = when {
                    low.contains(".m3u8") -> "application/x-mpegURL"
                    low.contains(".mpd") -> "application/dash+xml"
                    else -> "video/mp4"
                },
                watchUrl = trimmed,
            )
        }
        val videoId = extractVideoId(trimmed) ?: return@withContext null
        val hub = mediaHubUrl.trim().trimEnd('/')
        if (hub.isNotBlank()) {
            resolveViaMediaHub(httpClient, hub, mediaHubToken.trim(), videoId)?.let { return@withContext it }
        }
        val piped = pipedBaseUrl.trim().trimEnd('/').ifBlank { DEFAULT_PIPED_BASE }
        resolveViaPiped(httpClient, piped, videoId)
    }

    private fun resolveViaMediaHub(
        http: OkHttpClient,
        hubBase: String,
        token: String,
        videoId: String,
    ): ResolvedVideoStream? = runCatching {
        val encoded = URLEncoder.encode(videoId, "UTF-8")
        val reqBuilder = Request.Builder().url("$hubBase/api/v1/video/resolve?id=$encoded")
        if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer $token")
        http.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val o = JSONObject(resp.body?.string().orEmpty())
            val url = o.optString("stream_url").trim()
            if (!o.optBoolean("resolved", false) || url.isBlank()) return@use null
            val hdrObj = o.optJSONObject("headers")
            val headers = buildMap {
                if (hdrObj != null) {
                    val keys = hdrObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        put(k, hdrObj.optString(k))
                    }
                }
            }
            val segsArr = o.optJSONArray("sponsor_segments") ?: JSONArray()
            val segs = buildList {
                for (i in 0 until segsArr.length()) {
                    val s = segsArr.optJSONObject(i) ?: continue
                    val startMs = (s.optDouble("start_sec", 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                    val endMs = (s.optDouble("end_sec", 0.0) * 1000.0).toLong().coerceAtLeast(startMs)
                    if (endMs > startMs) add(VideoSponsorSegment(s.optString("category", "sponsor"), startMs, endMs))
                }
            }
            ResolvedVideoStream(
                videoId = videoId,
                streamUrl = url,
                mimeType = o.optString("mime_type"),
                headers = headers,
                title = o.optString("title"),
                channelName = o.optString("channel_name"),
                thumbnailUrl = o.optString("thumbnail_url"),
                durationMs = o.optLong("duration_ms", 0L),
                isLive = o.optBoolean("is_live", false),
                watchUrl = o.optString("watch_url", "https://www.youtube.com/watch?v=$videoId"),
                sponsorSegments = segs,
            )
        }
    }.onFailure { FaserfLogger.w(TAG, "Media Hub video resolve failed for $videoId", it) }.getOrNull()

    private fun resolveViaPiped(
        http: OkHttpClient,
        pipedBase: String,
        videoId: String,
    ): ResolvedVideoStream? = runCatching {
        val req = Request.Builder().url("$pipedBase/streams/$videoId").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val o = JSONObject(resp.body?.string().orEmpty())
            val hls = o.optString("hls").trim()
            var streamUrl = ""
            var mime = ""
            if (hls.startsWith("http://") || hls.startsWith("https://")) {
                streamUrl = hls
                mime = "application/x-mpegURL"
            } else {
                val streams = o.optJSONArray("videoStreams") ?: JSONArray()
                var bestHeight = -1
                for (i in 0 until streams.length()) {
                    val s = streams.optJSONObject(i) ?: continue
                    if (s.optBoolean("videoOnly", true)) continue
                    val u = s.optString("url").trim()
                    val h = s.optInt("height", 0)
                    if (u.startsWith("http") && h > bestHeight) {
                        bestHeight = h
                        streamUrl = u
                        mime = s.optString("mimeType", "video/mp4")
                    }
                }
            }
            if (streamUrl.isBlank()) return@use null
            val segs = fetchSponsorSegments(http, videoId)
            ResolvedVideoStream(
                videoId = videoId,
                streamUrl = streamUrl,
                mimeType = mime,
                title = o.optString("title"),
                channelName = o.optString("uploader"),
                thumbnailUrl = o.optString("thumbnailUrl"),
                durationMs = o.optLong("duration", 0L).coerceAtLeast(0L) * 1000L,
                isLive = o.optBoolean("livestream", false),
                watchUrl = "https://www.youtube.com/watch?v=$videoId",
                sponsorSegments = segs,
            )
        }
    }.onFailure { FaserfLogger.w(TAG, "Piped stream resolve failed for $videoId", it) }.getOrNull()

    private fun fetchSponsorSegments(http: OkHttpClient, videoId: String): List<VideoSponsorSegment> = runCatching {
        val cats = URLEncoder.encode("""["sponsor","selfpromo","interaction","intro","outro"]""", "UTF-8")
        val req = Request.Builder().url("$SPONSORBLOCK_API?videoID=$videoId&categories=$cats").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use emptyList()
            val arr = JSONArray(resp.body?.string().orEmpty())
            buildList {
                for (i in 0 until arr.length()) {
                    val entry = arr.optJSONObject(i) ?: continue
                    val seg = entry.optJSONArray("segment") ?: continue
                    if (seg.length() < 2) continue
                    val startMs = (seg.optDouble(0, 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                    val endMs = (seg.optDouble(1, 0.0) * 1000.0).toLong().coerceAtLeast(startMs)
                    if (endMs > startMs) add(VideoSponsorSegment(entry.optString("category", "sponsor"), startMs, endMs))
                }
            }
        }
    }.getOrDefault(emptyList())
}
