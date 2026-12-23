// SPDX-License-Identifier: MIT
package de.faserf.mediahub

import android.content.Context
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.JellyfinRecItem
import de.faserf.common.JellyfinRecommendationEngine
import de.faserf.ecosystem.cache.SwrCache
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class MediaTabSnapshot(
    val jfItems: List<EcosystemMediaItem> = emptyList(),
    val jfRecs: List<JellyfinRecItem> = emptyList(),
    val iptv: List<IptvChannelItem> = emptyList(),
    val seerrMovies: List<SeerrDiscoverItem> = emptyList(),
    val seerrSeries: List<SeerrDiscoverItem> = emptyList(),
    val seerrTrending: List<SeerrDiscoverItem> = emptyList(),
    val isColdLoading: Boolean = false,
    val isSyncing: Boolean = false,
    val fromCache: Boolean = false,
    val lastUpdatedMs: Long = 0L,
) {
    val hasAnyContent: Boolean
        get() = jfItems.isNotEmpty() || jfRecs.isNotEmpty() || iptv.isNotEmpty() ||
            seerrMovies.isNotEmpty() || seerrSeries.isNotEmpty() || seerrTrending.isNotEmpty()
}

/**
 * Process-scoped SWR repository for the Media tab & For You Seerr shelves.
 * Hydrates instantly from disk (`media_tab_cache_v1.json`) and refreshes in parallel
 * using the shared [FaserfHttpPool].
 */
class MediaTabRepository(
    context: Context,
    private val configStore: EcosystemConfigStore,
    private val client: MediaHubEcosystemClient = MediaHubEcosystemClient(
        configStore = configStore,
        http = FaserfHttpPool.client(connectTimeoutMs = 6_000, readTimeoutMs = 12_000),
    ),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val cache = SwrCache<String>(
        backingFile = File(context.applicationContext.filesDir, "media_tab_cache_v1.json"),
        encode = { it },
        decode = { it },
    )
    private val _state = MutableStateFlow(MediaTabSnapshot(jfRecs = JellyfinRecommendationEngine.peekCached()))
    val state: StateFlow<MediaTabSnapshot> = _state.asStateFlow()

    @Volatile private var hydratedFromDisk = false

    fun getClient(): MediaHubEcosystemClient = client

    suspend fun warmAndRefresh(force: Boolean = false) {
        if (!hydratedFromDisk) {
            hydratedFromDisk = true
            cache.awaitHydrated()
            val cached = cache.peek(CACHE_KEY)?.let { decodeSnapshot(it.value, it.updatedAtMs) }
            if (cached != null && !_state.value.hasAnyContent) {
                _state.value = cached
            }
        }
        val current = _state.value
        val ageMs = System.currentTimeMillis() - current.lastUpdatedMs
        if (!force && current.hasAnyContent && ageMs in 0L..TTL_MS) return

        val cfg = configStore.current
        if (cfg.mediaHubUrl.isBlank() && cfg.jellyfinUrl.isBlank() && cfg.seerrUrl.isBlank()) {
            _state.update { it.copy(isColdLoading = false, isSyncing = false) }
            return
        }

        _state.update {
            it.copy(
                isColdLoading = !it.hasAnyContent,
                isSyncing = true,
            )
        }

        cache.singleFlight(CACHE_KEY) {
            coroutineScope {
                val cwDef = async { client.fetchJellyfinContinueWatching() }
                val recsDef = async { JellyfinRecommendationEngine.fetchRecommendations(cfg) }
                val iptvDef = async { client.fetchIptvChannels() }
                val moviesDef = async { client.fetchSeerrDiscover("movies") }
                val tvDef = async { client.fetchSeerrDiscover("tv") }
                val trendingDef = async { client.fetchSeerrDiscover("trending") }

                val cw = cwDef.await()
                val recs = recsDef.await()
                val iptv = iptvDef.await()
                val trending = trendingDef.await()
                val moviesRaw = moviesDef.await()
                val movies = moviesRaw.ifEmpty { trending.filter { it.mediaType.equals("movie", true) } }
                val series = tvDef.await()

                val now = System.currentTimeMillis()
                val prev = _state.value
                val next = MediaTabSnapshot(
                    jfItems = cw.ifEmpty { prev.jfItems },
                    jfRecs = recs.ifEmpty { prev.jfRecs },
                    iptv = iptv.ifEmpty { prev.iptv },
                    seerrMovies = movies.ifEmpty { prev.seerrMovies },
                    seerrSeries = series.ifEmpty { prev.seerrSeries },
                    seerrTrending = trending.ifEmpty { prev.seerrTrending },
                    isColdLoading = false,
                    isSyncing = false,
                    fromCache = false,
                    lastUpdatedMs = now,
                )
                _state.value = next
                val encoded = encodeSnapshot(next)
                cache.put(CACHE_KEY, encoded, now)
                encoded
            }
        }
        _state.update { it.copy(isColdLoading = false, isSyncing = false) }
    }

    fun refreshAsync(force: Boolean = false) {
        scope.launch { warmAndRefresh(force = force) }
    }

    suspend fun submitSeerrRequest(item: SeerrDiscoverItem): Boolean {
        val ok = client.submitSeerrRequest(item)
        if (ok) {
            _state.update { snap ->
                snap.copy(
                    seerrMovies = snap.seerrMovies.map { if (it.id == item.id) it.copy(status = 2) else it },
                    seerrSeries = snap.seerrSeries.map { if (it.id == item.id) it.copy(status = 2) else it },
                    seerrTrending = snap.seerrTrending.map { if (it.id == item.id) it.copy(status = 2) else it },
                )
            }
        }
        return ok
    }

    private fun encodeSnapshot(s: MediaTabSnapshot): String = JSONObject().apply {
        put("cw", JSONArray().apply {
            s.jfItems.take(20).forEach { i ->
                put(JSONObject().put("id", i.id).put("t", i.title).put("st", i.subtitle).put("src", i.source)
                    .put("img", i.imageUrl).put("u", i.streamUrl).put("p", i.progress.toDouble()).put("mt", i.mediaType)
                    .put("ov", i.overview).put("y", i.year).put("r", i.rating).put("bd", i.backdropUrl))
            }
        })
        put("sm", encodeSeerr(s.seerrMovies.take(20)))
        put("ss", encodeSeerr(s.seerrSeries.take(20)))
        put("tr", encodeSeerr(s.seerrTrending.take(14)))
        put("ip", JSONArray().apply {
            s.iptv.take(30).forEach { c ->
                put(JSONObject().put("id", c.id).put("no", c.number).put("n", c.name)
                    .put("epg", c.currentProgram).put("l", c.logoUrl).put("u", c.streamUrl))
            }
        })
    }.toString()

    private fun encodeSeerr(list: List<SeerrDiscoverItem>): JSONArray = JSONArray().apply {
        list.forEach { d ->
            put(JSONObject().put("id", d.id).put("mt", d.mediaType).put("t", d.title)
                .put("ov", d.overview).put("p", d.posterUrl).put("st", d.status)
                .put("bd", d.backdropUrl).put("y", d.year).put("r", d.rating))
        }
    }

    private fun decodeSnapshot(raw: String, ts: Long): MediaTabSnapshot? = runCatching {
        val o = JSONObject(raw)
        val cwArr = o.optJSONArray("cw") ?: JSONArray()
        val cw = buildList {
            for (i in 0 until cwArr.length()) {
                val x = cwArr.optJSONObject(i) ?: continue
                add(EcosystemMediaItem(
                    id = x.optString("id"), title = x.optString("t"), subtitle = x.optString("st"),
                    source = x.optString("src"), imageUrl = x.optString("img"), streamUrl = x.optString("u"),
                    progress = x.optDouble("p", 0.0).toFloat(), mediaType = x.optString("mt", "movie"),
                    overview = x.optString("ov"), year = x.optString("y"), rating = x.optString("r"),
                    backdropUrl = x.optString("bd"),
                ))
            }
        }
        val ipArr = o.optJSONArray("ip") ?: JSONArray()
        val iptv = buildList {
            for (i in 0 until ipArr.length()) {
                val x = ipArr.optJSONObject(i) ?: continue
                add(IptvChannelItem(x.optString("id"), x.optString("no"), x.optString("n"), x.optString("epg"), x.optString("l"), x.optString("u")))
            }
        }
        MediaTabSnapshot(
            jfItems = cw,
            jfRecs = JellyfinRecommendationEngine.peekCached(),
            iptv = iptv,
            seerrMovies = decodeSeerr(o.optJSONArray("sm")),
            seerrSeries = decodeSeerr(o.optJSONArray("ss")),
            seerrTrending = decodeSeerr(o.optJSONArray("tr")),
            isColdLoading = false,
            isSyncing = false,
            fromCache = true,
            lastUpdatedMs = ts,
        )
    }.getOrNull()

    private fun decodeSeerr(arr: JSONArray?): List<SeerrDiscoverItem> = buildList {
        if (arr == null) return@buildList
        for (i in 0 until arr.length()) {
            val x = arr.optJSONObject(i) ?: continue
            add(SeerrDiscoverItem(
                id = x.optInt("id"), mediaType = x.optString("mt"), title = x.optString("t"),
                overview = x.optString("ov"), posterUrl = x.optString("p"), status = x.optInt("st"),
                backdropUrl = x.optString("bd"), year = x.optString("y"), rating = x.optString("r"),
            ))
        }
    }

    companion object {
        private const val CACHE_KEY = "media_tab_v1"
        private const val TTL_MS = 5 * 60 * 1000L
    }
}
