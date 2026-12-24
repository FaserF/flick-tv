// SPDX-License-Identifier: MIT
package de.faserf.streaminghub

import android.content.Context
import android.database.Cursor
import android.net.Uri
import androidx.tvprovider.media.tv.TvContractCompat
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.ActiveMediaSnapshot
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.streaming.ProviderAvailability
import de.faserf.streaming.StreamingCatalogMerger
import de.faserf.streaming.StreamingConfig
import de.faserf.streaming.StreamingContentType
import de.faserf.streaming.StreamingPlatform
import de.faserf.streaming.StreamingService
import de.faserf.streaming.StreamingShelf
import de.faserf.streaming.StreamingSource
import de.faserf.streaming.StreamingTitle
import de.faserf.streaming.TmdbWatchProviderClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * UI state exposed by [StreamingHubController].
 */
data class StreamingHubUiState(
    val isLoading: Boolean = false,
    val isSearching: Boolean = false,
    val selectedService: StreamingService? = null,
    val enabledServices: Set<StreamingService> = StreamingService.entries.toSet(),
    val searchQuery: String = "",
    val nowPlaying: StreamingTitle? = null,
    val allMerged: List<StreamingTitle> = emptyList(),
    val continueWatching: List<StreamingTitle> = emptyList(),
    val trending: List<StreamingTitle> = emptyList(),
    val searchResults: List<StreamingTitle> = emptyList(),
    val shelves: List<StreamingShelf> = emptyList(),
    val errorMessage: String? = null,
)

/**
 * Coordinates Android TV `TvContract` rows, persisted + reactive `MediaSession` history,
 * and TMDB/Seerr discovery into a deduplicated, ranked streaming catalog for TV and Phone UIs.
 */
class StreamingHubController(
    private val context: Context?,
    private val configProvider: () -> StreamingConfig,
    private val client: TmdbWatchProviderClient = TmdbWatchProviderClient(
        onLog = { level, msg, err ->
            if (level == "W" || level == "E") FaserfLogger.w(LOG_SOURCE, msg, err) else FaserfLogger.d(LOG_SOURCE, msg)
        },
    ),
    private val mediaFlow: StateFlow<ActiveMediaSnapshot> = LauncherNotificationListenerService.media,
    private val tvContractReader: ((StreamingConfig) -> Pair<List<StreamingTitle>, List<StreamingTitle>>)? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val historyFile: File? = context?.let { File(it.filesDir, HISTORY_FILE_NAME) },
    private val observerScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    observeMediaFlow: Boolean = true,
) {
    private val _state = MutableStateFlow(StreamingHubUiState())
    val state: StateFlow<StreamingHubUiState> = _state.asStateFlow()

    private val sessionHistory = ArrayList<StreamingTitle>()
    private var mediaObserverJob: Job? = null

    init {
        loadHistoryFromDisk()
        if (observeMediaFlow) {
            mediaObserverJob = observerScope.launch {
                mediaFlow.drop(1).collectLatest { snapshot ->
                    val config = configProvider()
                    val enabled = config.enabledServices()
                    if (!config.enabled || enabled.isEmpty()) return@collectLatest
                    val mapped = recordActiveMedia(snapshot, enabled, clockMs()) ?: return@collectLatest
                    val historySnapshot = synchronized(sessionHistory) { sessionHistory.toList() }
                    _state.update { cur ->
                        val others = cur.allMerged.filterNot {
                            it.source == StreamingSource.MEDIA_SESSION &&
                                it.service == mapped.service &&
                                it.title.equals(mapped.title, ignoreCase = true)
                        }
                        val merged = StreamingCatalogMerger.merge(
                            watchNext = others.filter { it.source == StreamingSource.WATCH_NEXT },
                            previewChannels = others.filter { it.source == StreamingSource.PREVIEW_CHANNEL },
                            mediaSessionHistory = historySnapshot,
                            tmdbPicks = others.filter {
                                it.source == StreamingSource.TMDB_TRENDING || it.source == StreamingSource.TMDB_SEARCH
                            },
                            enabledServices = enabled,
                            nowMs = clockMs(),
                        )
                        val filtered = StreamingCatalogMerger.filterByService(merged, cur.selectedService)
                        cur.copy(
                            nowPlaying = mapped,
                            allMerged = merged,
                            continueWatching = filtered.filter { it.isInProgress },
                            trending = filtered.filter { !it.isInProgress },
                            shelves = StreamingCatalogMerger.buildShelves(merged, enabled),
                        )
                    }
                }
            }
        }
    }

    fun stopObserving() {
        mediaObserverJob?.cancel()
        mediaObserverJob = null
    }

    suspend fun refresh(): StreamingHubUiState {
        val config = configProvider()
        val enabled = config.enabledServices()
        if (!config.enabled || enabled.isEmpty()) {
            val disabled = StreamingHubUiState(enabledServices = enabled, errorMessage = null)
            _state.value = disabled
            return disabled
        }
        _state.update { it.copy(isLoading = true, enabledServices = enabled, errorMessage = null) }

        val now = clockMs()
        val nowPlaying = recordActiveMedia(mediaFlow.value, enabled, now)

        val (watchNext, previewChannels) = withContext(Dispatchers.IO) {
            when {
                !config.enableTvContract -> emptyList<StreamingTitle>() to emptyList()
                tvContractReader != null -> tvContractReader.invoke(config)
                context != null -> readTvContractPrograms(context, config, enabled)
                else -> emptyList<StreamingTitle>() to emptyList()
            }
        }

        val remoteResult = coroutineScope {
            val moviesDeferred = async { client.fetchTrending(config, StreamingContentType.MOVIE) }
            val tvDeferred = async { client.fetchTrending(config, StreamingContentType.SERIES) }
            val movies = moviesDeferred.await()
            val tv = tvDeferred.await()
            val combined = buildList {
                movies.getOrNull()?.let(::addAll)
                tv.getOrNull()?.let(::addAll)
            }
            val err = if (combined.isEmpty()) movies.exceptionOrNull()?.message ?: tv.exceptionOrNull()?.message else null
            combined to err
        }

        val merged = StreamingCatalogMerger.merge(
            watchNext = watchNext,
            previewChannels = previewChannels,
            mediaSessionHistory = synchronized(sessionHistory) { sessionHistory.toList() },
            tmdbPicks = remoteResult.first,
            enabledServices = enabled,
            nowMs = now,
        )
        val shelves = StreamingCatalogMerger.buildShelves(merged, enabled)
        val filtered = StreamingCatalogMerger.filterByService(merged, _state.value.selectedService)

        val updated = _state.value.copy(
            isLoading = false,
            enabledServices = enabled,
            nowPlaying = nowPlaying,
            allMerged = merged,
            continueWatching = filtered.filter { it.isInProgress },
            trending = filtered.filter { !it.isInProgress },
            shelves = shelves,
            errorMessage = remoteResult.second,
        )
        _state.value = updated
        return updated
    }

    fun selectService(service: StreamingService?) {
        _state.update { cur ->
            val target = if (service != null && service in cur.enabledServices) service else null
            val filtered = StreamingCatalogMerger.filterByService(cur.allMerged, target)
            val searchFiltered = if (cur.searchQuery.isBlank()) emptyList()
            else StreamingCatalogMerger.filterByService(cur.searchResults, target)
            cur.copy(
                selectedService = target,
                continueWatching = filtered.filter { it.isInProgress },
                trending = filtered.filter { !it.isInProgress },
                searchResults = searchFiltered,
            )
        }
    }

    suspend fun search(query: String): List<StreamingTitle> {
        val clean = query.trim()
        if (clean.isEmpty()) {
            clearSearch()
            return emptyList()
        }
        val config = configProvider()
        val enabled = config.enabledServices()
        _state.update { it.copy(searchQuery = clean, isSearching = true, errorMessage = null) }

        val localHits = StreamingCatalogMerger.searchLocal(_state.value.allMerged, clean)
        val remoteRes = client.searchTitles(config, clean)
        val remoteHits = remoteRes.getOrDefault(emptyList())
        val merged = StreamingCatalogMerger.merge(
            mediaSessionHistory = localHits.filter { it.source == StreamingSource.MEDIA_SESSION },
            watchNext = localHits.filter { it.source == StreamingSource.WATCH_NEXT },
            previewChannels = localHits.filter { it.source == StreamingSource.PREVIEW_CHANNEL },
            tmdbPicks = remoteHits + localHits.filter {
                it.source == StreamingSource.TMDB_TRENDING || it.source == StreamingSource.TMDB_SEARCH
            },
            enabledServices = enabled,
            nowMs = clockMs(),
        )
        val visible = StreamingCatalogMerger.filterByService(merged, _state.value.selectedService)
        _state.update {
            it.copy(
                isSearching = false,
                searchResults = visible,
                errorMessage = if (merged.isEmpty()) remoteRes.exceptionOrNull()?.message else null,
            )
        }
        return visible
    }

    fun clearSearch() {
        _state.update { it.copy(searchQuery = "", isSearching = false, searchResults = emptyList()) }
    }

    fun launchTitle(context: Context, title: StreamingTitle, isTv: Boolean): Boolean {
        val platform = if (isTv) StreamingPlatform.ANDROID_TV else StreamingPlatform.ANDROID_PHONE
        return StreamingDeepLinkLauncher.launchTitle(context, title, platform)
    }

    internal fun persistedHistorySnapshot(): List<StreamingTitle> =
        synchronized(sessionHistory) { sessionHistory.toList() }

    private fun recordActiveMedia(
        snapshot: ActiveMediaSnapshot,
        enabledServices: Set<StreamingService>,
        nowMs: Long,
    ): StreamingTitle? {
        val mapped = mapMediaSnapshotToTitle(snapshot, enabledServices, nowMs) ?: return null
        val snapshotCopy = synchronized(sessionHistory) {
            sessionHistory.removeAll { it.title.equals(mapped.title, ignoreCase = true) && it.service == mapped.service }
            sessionHistory.add(0, mapped)
            while (sessionHistory.size > MAX_SESSION_HISTORY) {
                sessionHistory.removeAt(sessionHistory.lastIndex)
            }
            sessionHistory.toList()
        }
        persistHistoryToDisk(snapshotCopy)
        return mapped
    }

    private fun loadHistoryFromDisk() {
        val file = historyFile ?: return
        if (!file.isFile) return
        runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            val loaded = buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val svc = StreamingService.fromId(obj.optString("service")) ?: continue
                    val title = obj.optString("title").trim()
                    if (title.isEmpty()) continue
                    add(
                        StreamingTitle(
                            id = obj.optString("id").ifBlank { "media:${svc.id}:${title.lowercase()}" },
                            title = title,
                            subtitle = obj.optString("subtitle"),
                            service = svc,
                            source = StreamingSource.MEDIA_SESSION,
                            posterUrl = obj.optString("poster_url").ifBlank { null },
                            backdropUrl = obj.optString("backdrop_url").ifBlank { null },
                            deepLinkUri = obj.optString("deep_link_uri").ifBlank { null },
                            progressRatio = if (obj.has("progress_ratio") && !obj.isNull("progress_ratio")) {
                                obj.optDouble("progress_ratio").toFloat().coerceIn(0f, 1f)
                            } else null,
                            lastInteractionMs = obj.optLong("last_interaction_ms", 0L),
                        ),
                    )
                }
            }
            synchronized(sessionHistory) {
                sessionHistory.clear()
                sessionHistory.addAll(loaded.take(MAX_SESSION_HISTORY))
            }
        }.onFailure { err ->
            FaserfLogger.w(LOG_SOURCE, "Failed loading persisted streaming history", err)
        }
    }

    private fun persistHistoryToDisk(entries: List<StreamingTitle>) {
        val file = historyFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val arr = JSONArray()
            entries.take(MAX_SESSION_HISTORY).forEach { title ->
                arr.put(
                    JSONObject()
                        .put("id", title.id)
                        .put("title", title.title)
                        .put("subtitle", title.subtitle)
                        .put("service", title.service.id)
                        .put("poster_url", title.posterUrl ?: JSONObject.NULL)
                        .put("backdrop_url", title.backdropUrl ?: JSONObject.NULL)
                        .put("deep_link_uri", title.deepLinkUri ?: JSONObject.NULL)
                        .put("progress_ratio", title.progressRatio?.toDouble() ?: JSONObject.NULL)
                        .put("last_interaction_ms", title.lastInteractionMs),
                )
            }
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(arr.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(arr.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }.onFailure { err ->
            FaserfLogger.w(LOG_SOURCE, "Failed persisting streaming history", err)
        }
    }

    private fun readTvContractPrograms(
        ctx: Context,
        config: StreamingConfig,
        enabledServices: Set<StreamingService>,
    ): Pair<List<StreamingTitle>, List<StreamingTitle>> {
        val region = config.normalizedRegion()
        val watchNext = queryPrograms(
            ctx,
            TvContractCompat.WatchNextPrograms.CONTENT_URI,
            StreamingSource.WATCH_NEXT,
            enabledServices,
            region,
            TV_WATCH_NEXT_PROJECTION,
            TV_SORT_ORDER,
        )
        // PreviewPrograms on Android TV 11+ does not expose last_engagement_time_utc_millis.
        val preview = queryPrograms(
            ctx,
            TvContractCompat.PreviewPrograms.CONTENT_URI,
            StreamingSource.PREVIEW_CHANNEL,
            enabledServices,
            region,
            TV_PREVIEW_PROJECTION,
            null,
        )
        return watchNext to preview
    }

    private fun queryPrograms(
        ctx: Context,
        uri: Uri,
        source: StreamingSource,
        enabledServices: Set<StreamingService>,
        region: String,
        projection: Array<String>,
        sortOrder: String?,
    ): List<StreamingTitle> = try {
        ctx.contentResolver.query(uri, projection, null, null, sortOrder)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    mapCursorRow(cursor, source, enabledServices, region)?.let(::add)
                }
            }
        }.orEmpty()
    } catch (ex: SecurityException) {
        FaserfLogger.d(LOG_SOURCE, "TvContract permission unavailable for $uri: ${ex.message}")
        emptyList()
    } catch (ex: Exception) {
        FaserfLogger.w(LOG_SOURCE, "Failed querying TvContract $uri", ex)
        emptyList()
    }

    private fun mapCursorRow(cursor: Cursor, source: StreamingSource, enabledServices: Set<StreamingService>, region: String): StreamingTitle? =
        mapTvContractRow(
            rowId = cursor.getLongOrDefault(0, -1L),
            packageName = cursor.getStringOrEmpty(1),
            title = cursor.getStringOrEmpty(2),
            subtitle = cursor.getStringOrEmpty(3),
            posterUri = cursor.getStringOrEmpty(4).ifBlank { null },
            backdropUri = cursor.getStringOrEmpty(5).ifBlank { null },
            intentUri = cursor.getStringOrEmpty(6).ifBlank { null },
            positionMs = cursor.getLongOrDefault(7, 0L),
            durationMs = cursor.getLongOrDefault(8, 0L),
            lastEngagementMs = if (cursor.columnCount > 9) cursor.getLongOrDefault(9, 0L) else 0L,
            source = source,
            enabledServices = enabledServices,
            region = region,
        )

    private fun Cursor.getStringOrEmpty(index: Int): String = if (index >= 0 && !isNull(index)) getString(index).orEmpty().trim() else ""
    private fun Cursor.getLongOrDefault(index: Int, fallback: Long): Long = if (index >= 0 && !isNull(index)) getLong(index) else fallback

    companion object {
        private const val LOG_SOURCE = "StreamingHubController"
        const val HISTORY_FILE_NAME = "streaming_history.json"
        private const val MAX_SESSION_HISTORY = 12
        private const val TV_SORT_ORDER = "last_engagement_time_utc_millis DESC"
        private val TV_PREVIEW_PROJECTION = arrayOf(
            "_id", "package_name", "title", "short_description", "poster_art_uri",
            "thumbnail_uri", "intent_uri", "last_playback_position_millis",
            "duration_millis",
        )
        private val TV_WATCH_NEXT_PROJECTION = arrayOf(
            "_id", "package_name", "title", "short_description", "poster_art_uri",
            "thumbnail_uri", "intent_uri", "last_playback_position_millis",
            "duration_millis", "last_engagement_time_utc_millis",
        )

        fun mapMediaSnapshotToTitle(
            snapshot: ActiveMediaSnapshot,
            enabledServices: Set<StreamingService>,
            nowMs: Long = System.currentTimeMillis(),
        ): StreamingTitle? {
            if (!snapshot.isActive || snapshot.title.isBlank()) return null
            val service = StreamingService.fromPackage(snapshot.packageName) ?: return null
            if (service !in enabledServices) return null
            val ratio = if (snapshot.durationMs > 0L && snapshot.positionMs >= 0L) {
                (snapshot.positionMs.toFloat() / snapshot.durationMs.toFloat()).coerceIn(0f, 1f)
            } else null
            return StreamingTitle(
                id = "media:${service.id}:${snapshot.title.lowercase()}",
                title = snapshot.title.trim(),
                subtitle = snapshot.artist.ifBlank { snapshot.album }.trim(),
                service = service,
                source = StreamingSource.MEDIA_SESSION,
                posterUrl = snapshot.artworkUri.ifBlank { null },
                progressRatio = ratio,
                lastInteractionMs = nowMs,
            )
        }

        fun mapTvContractRow(
            rowId: Long,
            packageName: String,
            title: String,
            subtitle: String,
            posterUri: String?,
            backdropUri: String?,
            intentUri: String?,
            positionMs: Long,
            durationMs: Long,
            lastEngagementMs: Long,
            source: StreamingSource,
            enabledServices: Set<StreamingService>,
            region: String,
        ): StreamingTitle? {
            val cleanTitle = title.trim()
            if (cleanTitle.isEmpty()) return null
            val service = StreamingService.fromPackage(packageName) ?: return null
            if (service !in enabledServices) return null
            val progress = if (durationMs > 0L && positionMs > 0L) {
                (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            } else null
            return StreamingTitle(
                id = "tvcontract:${source.name.lowercase()}:$rowId:${service.id}",
                title = cleanTitle,
                subtitle = subtitle.trim(),
                service = service,
                source = source,
                posterUrl = posterUri?.takeIf { it.isNotBlank() },
                backdropUrl = backdropUri?.takeIf { it.isNotBlank() },
                deepLinkUri = intentUri?.takeIf { it.isNotBlank() },
                progressRatio = progress,
                lastInteractionMs = lastEngagementMs,
                availabilities = listOf(ProviderAvailability(service = service, region = region, deepLinkUrl = intentUri)),
            )
        }
    }
}
