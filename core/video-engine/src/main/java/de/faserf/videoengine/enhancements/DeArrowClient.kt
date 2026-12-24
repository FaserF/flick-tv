// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine.enhancements

import de.faserf.common.FaserfLogger
import de.faserf.videoengine.DeArrowMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** LRU-cached DeArrow branding API client replacing clickbait titles and thumbnails. */
class DeArrowClient(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val thumbnailCdnBase: String = DEFAULT_THUMB_CDN,
    private val httpClient: OkHttpClient = defaultClient,
    maxCacheEntries: Int = 256,
) {
    private val cache = object : LinkedHashMap<String, DeArrowMetadata>(maxCacheEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DeArrowMetadata>?): Boolean =
            size > maxCacheEntries
    }

    suspend fun fetchBranding(videoId: String): DeArrowMetadata? = withContext(Dispatchers.IO) {
        if (videoId.isBlank()) return@withContext null
        synchronized(cache) { cache[videoId]?.let { return@withContext it } }

        val url = "${baseUrl.trimEnd('/')}/api/branding?videoID=$videoId"
        val req = Request.Builder().url(url).build()
        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 404) return@withContext null
                if (!resp.isSuccessful) {
                    FaserfLogger.w(TAG, "DeArrow HTTP ${resp.code} for $videoId")
                    return@withContext null
                }
                val parsed = parseDeArrowJson(videoId, resp.body?.string().orEmpty(), thumbnailCdnBase)
                if (parsed != null) {
                    synchronized(cache) { cache[videoId] = parsed }
                }
                parsed
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "DeArrow fetch failed for $videoId: ${err.message}", err)
        }.getOrNull()
    }

    fun clearCache() = synchronized(cache) { cache.clear() }

    companion object {
        private const val TAG = "DeArrowClient"
        const val DEFAULT_BASE_URL = "https://sponsor.ajay.app"
        private const val DEFAULT_THUMB_CDN = "https://dearrow-thumb.ajay.app"

        private val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(6, TimeUnit.SECONDS)
                .build()
        }

        fun parseDeArrowJson(
            videoId: String,
            raw: String,
            thumbnailCdnBase: String = DEFAULT_THUMB_CDN,
        ): DeArrowMetadata? {
            if (raw.isBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                val titles = obj.optJSONArray("titles")
                val topTitle = titles?.optJSONObject(0)
                val cleanTitle = topTitle?.optString("title")?.trim()?.takeIf { it.isNotEmpty() }
                val isOriginal = topTitle?.optBoolean("original", false) ?: false

                val thumbs = obj.optJSONArray("thumbnails")
                val topThumb = thumbs?.optJSONObject(0)
                val thumbTs = if (topThumb != null && topThumb.has("timestamp") && !topThumb.isNull("timestamp")) {
                    topThumb.optDouble("timestamp").takeIf { it >= 0.0 }
                } else {
                    null
                }
                val thumbUrl = if (thumbTs != null) {
                    "${thumbnailCdnBase.trimEnd('/')}/api/v1/getThumbnail?videoID=$videoId&time=$thumbTs"
                } else {
                    null
                }
                if (cleanTitle == null && thumbTs == null) return null
                DeArrowMetadata(
                    videoId = videoId,
                    title = cleanTitle,
                    thumbnailTimestampSec = thumbTs,
                    thumbnailUrl = thumbUrl,
                    original = isOriginal,
                )
            }.onFailure { err ->
                FaserfLogger.w(TAG, "DeArrow JSON parse error for $videoId: ${err.message}", err)
            }.getOrNull()
        }
    }
}
