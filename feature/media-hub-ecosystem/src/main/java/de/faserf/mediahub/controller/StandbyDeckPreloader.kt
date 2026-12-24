// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import android.content.Context
import androidx.media3.common.util.UnstableApi
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.service.MusicOfflineCacheProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections

enum class PrefetchTier(val priority: Int) {
    /** Immediate next track in active queue (muted standby pre-buffer). */
    NEXT_QUEUE(1),
    /** Next 3 upcoming tracks in active queue. */
    UPCOMING_QUEUE(2),
    /** First visible items from active home/provider shelves. */
    VISIBLE_SHELF(3),
    /** Secondary background warm-up. */
    BACKGROUND(4),
}

data class PrefetchTarget(
    val trackId: String,
    val url: String,
    val tier: PrefetchTier,
)

/**
 * Dual-deck standby preloader + 4-tier prefetch planner for zero-latency skips
 * and offline-first dimming via [MusicOfflineCacheProvider].
 */
object StandbyDeckPreloader {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val warmedUrls: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
    @Volatile
    private var standbyUrl: String? = null

    fun currentStandbyUrl(): String? = standbyUrl

    /**
     * Builds an ordered 4-tier prefetch queue starting with `queue[currentIndex + 1]`.
     */
    fun planPrefetchQueue(
        queue: List<PlaybackTrack>,
        currentIndex: Int,
        shelfTracks: List<PlaybackTrack> = emptyList(),
        maxUpcoming: Int = 3,
        maxShelf: Int = 4,
    ): List<PrefetchTarget> {
        if (queue.isEmpty() && shelfTracks.isEmpty()) return emptyList()
        val seen = mutableSetOf<String>()
        val result = mutableListOf<PrefetchTarget>()
        val start = (currentIndex + 1).coerceAtLeast(0)

        queue.getOrNull(start)?.let { next ->
            val u = next.uri.trim()
            if (u.isNotBlank() && seen.add(u)) {
                result += PrefetchTarget(next.id, u, PrefetchTier.NEXT_QUEUE)
            }
        }
        for (i in (start + 1) until (start + 1 + maxUpcoming).coerceAtMost(queue.size)) {
            val t = queue[i]
            val u = t.uri.trim()
            if (u.isNotBlank() && seen.add(u)) {
                result += PrefetchTarget(t.id, u, PrefetchTier.UPCOMING_QUEUE)
            }
        }
        shelfTracks.take(maxShelf).forEach { t ->
            val u = t.uri.trim()
            if (u.isNotBlank() && seen.add(u)) {
                result += PrefetchTarget(t.id, u, PrefetchTier.VISIBLE_SHELF)
            }
        }
        return result.sortedBy { it.tier.priority }
    }

    /** Records the muted standby deck target and warms the first 256 KB into cache in background. */
    fun prepareNextDeck(
        queue: List<PlaybackTrack>,
        currentIndex: Int,
        headersForUrl: (String) -> Map<String, String> = { emptyMap() },
    ) {
        val targets = planPrefetchQueue(queue, currentIndex)
        val immediate = targets.firstOrNull { it.tier == PrefetchTier.NEXT_QUEUE }
        standbyUrl = immediate?.url
        targets.take(3).forEach { target ->
            if (!warmedUrls.add(target.url)) return@forEach
            scope.launch {
                warmRange(target.url, headersForUrl(target.url))
            }
        }
    }

    /** Checks whether [url] already has cached bytes inside the 256 MB LRU `SimpleCache`. */
    @UnstableApi
    fun isTrackCachedOffline(context: Context, url: String): Boolean {
        if (url.isBlank()) return false
        return runCatching {
            val cache = MusicOfflineCacheProvider.getOrCreateCache(context)
            cache.getCachedBytes(url, 0L, 64L * 1024L) > 0L
        }.getOrDefault(false)
    }

    fun resetWarmed() {
        warmedUrls.clear()
        standbyUrl = null
    }

    private fun warmRange(url: String, headers: Map<String, String>) {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return
        runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4_000
                readTimeout = 4_000
                setRequestProperty("Range", "bytes=0-262143")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            try {
                conn.inputStream.use { it.readBytes() }
            } finally {
                conn.disconnect()
            }
        }
    }
}
