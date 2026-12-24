// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine.enhancements

import de.faserf.common.FaserfLogger
import de.faserf.videoengine.RydStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** LRU-cached Return YouTube Dislike API client. */
class ReturnYouTubeDislikeClient(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val httpClient: OkHttpClient = defaultClient,
    maxCacheEntries: Int = 256,
) {
    private val cache = object : LinkedHashMap<String, RydStats>(maxCacheEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RydStats>?): Boolean =
            size > maxCacheEntries
    }

    suspend fun fetchVotes(videoId: String): RydStats? = withContext(Dispatchers.IO) {
        if (videoId.isBlank()) return@withContext null
        synchronized(cache) { cache[videoId]?.let { return@withContext it } }

        val url = "${baseUrl.trimEnd('/')}/votes?videoId=$videoId"
        val req = Request.Builder().url(url).build()
        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    FaserfLogger.w(TAG, "RYD HTTP ${resp.code} for $videoId")
                    return@withContext null
                }
                val parsed = parseRydJson(videoId, resp.body?.string().orEmpty())
                if (parsed != null) {
                    synchronized(cache) { cache[videoId] = parsed }
                }
                parsed
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "RYD fetch failed for $videoId: ${err.message}", err)
        }.getOrNull()
    }

    fun clearCache() = synchronized(cache) { cache.clear() }

    companion object {
        private const val TAG = "ReturnYouTubeDislike"
        const val DEFAULT_BASE_URL = "https://returnyoutubedislikeapi.com"

        private val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(6, TimeUnit.SECONDS)
                .build()
        }

        fun parseRydJson(videoId: String, raw: String): RydStats? {
            if (raw.isBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                RydStats(
                    videoId = obj.optString("id", videoId),
                    likes = obj.optLong("likes", 0L),
                    dislikes = obj.optLong("dislikes", 0L),
                    rating = obj.optDouble("rating", 0.0),
                    viewCount = obj.optLong("viewCount", 0L),
                    deleted = obj.optBoolean("deleted", false),
                )
            }.onFailure { err ->
                FaserfLogger.w(TAG, "RYD JSON parse error for $videoId: ${err.message}", err)
            }.getOrNull()
        }
    }
}
