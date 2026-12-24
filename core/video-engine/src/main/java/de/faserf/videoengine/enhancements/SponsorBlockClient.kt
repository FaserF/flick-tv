// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine.enhancements

import de.faserf.common.FaserfLogger
import de.faserf.videoengine.SponsorAction
import de.faserf.videoengine.SponsorCategory
import de.faserf.videoengine.SponsorSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/** LRU-cached SponsorBlock API client plus pure-JVM 9-category segment policy evaluator. */
class SponsorBlockClient(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val httpClient: OkHttpClient = defaultClient,
    maxCacheEntries: Int = 128,
) {
    private val cache = object : LinkedHashMap<String, List<SponsorSegment>>(maxCacheEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<SponsorSegment>>?): Boolean =
            size > maxCacheEntries
    }

    suspend fun fetchSegments(
        videoId: String,
        categories: Collection<SponsorCategory> = SponsorCategory.entries,
    ): List<SponsorSegment> = withContext(Dispatchers.IO) {
        if (videoId.isBlank() || categories.isEmpty()) return@withContext emptyList()
        val key = "$videoId:${categories.joinToString(",") { it.slug }}"
        synchronized(cache) { cache[key]?.let { return@withContext it } }

        val catsJson = JSONArray(categories.map { it.slug }).toString()
        val encodedCats = URLEncoder.encode(catsJson, StandardCharsets.UTF_8.name())
        val url = "${baseUrl.trimEnd('/')}/api/skipSegments?videoID=$videoId&categories=$encodedCats"
        val req = Request.Builder().url(url).build()

        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 404) return@withContext emptyList<SponsorSegment>().also {
                    synchronized(cache) { cache[key] = it }
                }
                if (!resp.isSuccessful) {
                    FaserfLogger.w(TAG, "SponsorBlock HTTP ${resp.code} for $videoId")
                    return@withContext emptyList()
                }
                val parsed = parseSegmentsJson(resp.body?.string().orEmpty())
                synchronized(cache) { cache[key] = parsed }
                parsed
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "SponsorBlock fetch failed for $videoId: ${err.message}", err)
        }.getOrDefault(emptyList())
    }

    fun clearCache() = synchronized(cache) { cache.clear() }

    companion object {
        private const val TAG = "SponsorBlockClient"
        const val DEFAULT_BASE_URL = "https://sponsor.ajay.app"

        private val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(6, TimeUnit.SECONDS)
                .build()
        }

        fun parseSegmentsJson(raw: String): List<SponsorSegment> {
            if (raw.isBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val cat = SponsorCategory.fromSlug(obj.optString("category")) ?: continue
                        val segArr = obj.optJSONArray("segment") ?: continue
                        if (segArr.length() < 2) continue
                        val start = segArr.optDouble(0, -1.0)
                        val end = segArr.optDouble(1, -1.0)
                        if (start < 0.0 || end < start) continue
                        add(
                            SponsorSegment(
                                uuid = obj.optString("UUID"),
                                category = cat,
                                startSec = start,
                                endSec = end,
                                actionType = obj.optString("actionType", "skip"),
                                videoDurationSec = obj.optDouble("videoDuration", 0.0),
                            ),
                        )
                    }
                }.sortedBy { it.startSec }
            }.onFailure { err ->
                FaserfLogger.w(TAG, "SponsorBlock JSON parse error: ${err.message}", err)
            }.getOrDefault(emptyList())
        }

        fun findActiveSegment(
            segments: List<SponsorSegment>,
            positionSec: Double,
            policy: Map<SponsorCategory, SponsorAction> = SponsorCategory.defaultPolicy(),
        ): Pair<SponsorSegment, SponsorAction>? {
            for (seg in segments) {
                if (seg.isPointOfInterest) continue
                val action = policy[seg.category] ?: seg.category.defaultAction
                if (action == SponsorAction.OFF) continue
                if (positionSec >= seg.startSec && positionSec < seg.endSec) {
                    return seg to action
                }
            }
            return null
        }

        fun shouldAutoSkip(
            segment: SponsorSegment,
            policy: Map<SponsorCategory, SponsorAction> = SponsorCategory.defaultPolicy(),
        ): Boolean = !segment.isPointOfInterest && (policy[segment.category] ?: segment.category.defaultAction) == SponsorAction.AUTO_SKIP
    }
}
