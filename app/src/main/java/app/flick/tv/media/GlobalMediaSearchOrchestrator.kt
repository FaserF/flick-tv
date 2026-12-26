// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.apps.AppEntry
import de.faserf.cinemaproto.api.SearchApi
import de.faserf.common.FaserfLogger
import de.faserf.mediahub.controller.MediaHubCatalogParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder
import java.util.Locale

enum class GlobalMediaProvider(val label: String) {
    CINEMA("Cinema"),
    SEERR("Seerr"),
    VIDEO("Video"),
    MUSIC("Music"),
    STREAMING("Streaming"),
    LIVE_TV("Live TV"),
    APP("Apps"),
}

data class GlobalMediaSearchHit(
    val id: String,
    val title: String,
    val subtitle: String,
    val provider: GlobalMediaProvider,
    val imageUrl: String? = null,
    val deepLinkUri: String = "",
    val score: Double = 0.0,
    val serverId: String = "",
    val year: Int? = null,
    val mediaType: String = "",
    val packageName: String = "",
)

data class GlobalMediaSearchResult(
    val query: String = "",
    val hits: List<GlobalMediaSearchHit> = emptyList(),
    val countsByProvider: Map<GlobalMediaProvider, Int> = emptyMap(),
    val isPartial: Boolean = false,
) {
    val isEmpty: Boolean get() = hits.isEmpty()
}

/**
 * Unified cross-provider media search orchestrator fanning out concurrently across:
 * Cinema multi-server vault, Seerr, Video Hub (YouTube), Music Hub (Spotify/YTM/SoundCloud/Radio),
 * Streaming Hub (Disney+/Prime/Netflix), Live TV channels, and installed Apps.
 */
object GlobalMediaSearchOrchestrator {
    private const val TAG = "GlobalMediaSearch"
    private const val PROVIDER_TIMEOUT_MS = 2_400L

    suspend fun searchAll(
        query: String,
        ecosystem: FaserfEcosystemHost,
        installedApps: List<AppEntry> = emptyList(),
        providerFilter: GlobalMediaProvider? = null,
    ): GlobalMediaSearchResult = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.length < 2) return@withContext GlobalMediaSearchResult(query = q)
        var partial = false

        val collected = coroutineScope {
            val cinemaDef = if (providerFilter == null || providerFilter == GlobalMediaProvider.CINEMA || providerFilter == GlobalMediaProvider.LIVE_TV) {
                async {
                    val res = withTimeoutOrNull(PROVIDER_TIMEOUT_MS) { searchCinemaAndLive(ecosystem, q) }
                    if (res == null) { partial = true; emptyList() } else res
                }
            } else null

            val seerrDef = if (providerFilter == null || providerFilter == GlobalMediaProvider.SEERR) {
                async {
                    val res = withTimeoutOrNull(PROVIDER_TIMEOUT_MS) { searchSeerr(ecosystem, q) }
                    if (res == null) { partial = true; emptyList() } else res
                }
            } else null

            val videoDef = if (providerFilter == null || providerFilter == GlobalMediaProvider.VIDEO) {
                async {
                    val res = withTimeoutOrNull(PROVIDER_TIMEOUT_MS) { searchVideoHub(ecosystem, q) }
                    if (res == null) { partial = true; emptyList() } else res
                }
            } else null

            val musicDef = if (providerFilter == null || providerFilter == GlobalMediaProvider.MUSIC) {
                async {
                    val res = withTimeoutOrNull(PROVIDER_TIMEOUT_MS) { searchMusicHub(ecosystem, q) }
                    if (res == null) { partial = true; emptyList() } else res
                }
            } else null

            val streamingDef = if (providerFilter == null || providerFilter == GlobalMediaProvider.STREAMING) {
                async {
                    val res = withTimeoutOrNull(PROVIDER_TIMEOUT_MS) { searchStreamingHub(ecosystem, q) }
                    if (res == null) { partial = true; emptyList() } else res
                }
            } else null

            val appHits = if (providerFilter == null || providerFilter == GlobalMediaProvider.APP) {
                searchInstalledApps(installedApps, q)
            } else emptyList()

            buildList {
                addAll(cinemaDef?.await().orEmpty())
                addAll(seerrDef?.await().orEmpty())
                addAll(videoDef?.await().orEmpty())
                addAll(musicDef?.await().orEmpty())
                addAll(streamingDef?.await().orEmpty())
                addAll(appHits)
            }
        }

        val filtered = if (providerFilter != null) collected.filter { it.provider == providerFilter } else collected
        val ranked = rankAndMerge(q, filtered)
        GlobalMediaSearchResult(
            query = q,
            hits = ranked,
            countsByProvider = ranked.groupingBy { it.provider }.eachCount(),
            isPartial = partial,
        )
    }

    /** Pure JVM-testable relevance scorer, provider-diversity balancer, and deduplicator. */
    fun rankAndMerge(query: String, rawHits: List<GlobalMediaSearchHit>): List<GlobalMediaSearchHit> {
        val qLower = query.trim().lowercase(Locale.ROOT)
        if (qLower.isEmpty() || rawHits.isEmpty()) return emptyList()

        val scored = rawHits.map { hit ->
            val tLower = hit.title.trim().lowercase(Locale.ROOT)
            val sLower = hit.subtitle.trim().lowercase(Locale.ROOT)
            val textBonus = when {
                tLower == qLower -> 100.0
                tLower.startsWith(qLower) -> 78.0
                tLower.contains(qLower) -> 55.0
                sLower.contains(qLower) -> 28.0
                else -> 10.0
            }
            val providerPrior = when (hit.provider) {
                GlobalMediaProvider.APP -> 16.0
                GlobalMediaProvider.CINEMA -> 14.0
                GlobalMediaProvider.MUSIC -> 10.0
                GlobalMediaProvider.VIDEO -> 9.0
                GlobalMediaProvider.STREAMING -> 9.0
                GlobalMediaProvider.LIVE_TV -> 8.0
                GlobalMediaProvider.SEERR -> 7.0
            }
            hit.copy(score = hit.score + textBonus + providerPrior)
        }

        val deduped = LinkedHashMap<String, GlobalMediaSearchHit>()
        for (hit in scored.sortedByDescending { it.score }) {
            val key = "${hit.provider.name}:${hit.title.trim().lowercase(Locale.ROOT)}:${hit.id}"
            if (!deduped.containsKey(key)) deduped[key] = hit
        }
        return deduped.values.toList()
    }

    private suspend fun searchCinemaAndLive(ecosystem: FaserfEcosystemHost, query: String): List<GlobalMediaSearchHit> =
        try {
            val clients = ecosystem.cinemaCoordinator.vaultManager.allClients()
            if (clients.isEmpty()) return emptyList()
            val res = SearchApi.searchAcrossServers(
                clients = clients,
                query = query,
                preferredServerId = ecosystem.cinemaCoordinator.vaultManager.activeServer?.id,
            )
            res.items.take(12).map { dedup ->
                val item = dedup.primary
                val isLive = item.type.equals("TvChannel", ignoreCase = true) || item.type.equals("LiveTvChannel", ignoreCase = true)
                val encId = URLEncoder.encode(item.id, "UTF-8")
                val encSrv = URLEncoder.encode(item.serverId, "UTF-8")
                GlobalMediaSearchHit(
                    id = item.id,
                    title = item.name,
                    subtitle = listOfNotNull(item.seriesName, item.type, item.productionYear?.toString()).joinToString(" · "),
                    provider = if (isLive) GlobalMediaProvider.LIVE_TV else GlobalMediaProvider.CINEMA,
                    imageUrl = item.primaryImageUrl ?: item.backdropImageUrl,
                    deepLinkUri = "faserf-app://cinema?id=$encId&server=$encSrv",
                    serverId = item.serverId,
                    year = item.productionYear,
                    mediaType = item.type,
                )
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.d(TAG, "Cinema search skipped: ${ex.message}")
            emptyList()
        }

    private suspend fun searchSeerr(ecosystem: FaserfEcosystemHost, query: String): List<GlobalMediaSearchHit> =
        try {
            val client = ecosystem.cinemaCoordinator.seerrClient() ?: return emptyList()
            val paged = client.search(query, page = 1)
            paged.items.take(8).map { item ->
                val sub = listOfNotNull(item.mediaType.wireName.uppercase(Locale.ROOT), item.year?.toString(), item.status.label).joinToString(" · ")
                GlobalMediaSearchHit(
                    id = "tmdb:${item.tmdbId ?: item.id}",
                    title = item.title,
                    subtitle = sub,
                    provider = GlobalMediaProvider.SEERR,
                    imageUrl = item.posterUrl ?: item.backdropUrl,
                    deepLinkUri = "faserf-app://cinema?id=${item.tmdbId ?: item.id}",
                    year = item.year,
                    mediaType = item.mediaType.wireName,
                )
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.d(TAG, "Seerr search skipped: ${ex.message}")
            emptyList()
        }

    private suspend fun searchVideoHub(ecosystem: FaserfEcosystemHost, query: String): List<GlobalMediaSearchHit> =
        try {
            ecosystem.videoHubController.searchQuietly(query).take(8).map { vid ->
                val vidId = vid.videoId.ifBlank { vid.id }
                val enc = URLEncoder.encode(vidId, "UTF-8")
                GlobalMediaSearchHit(
                    id = vidId,
                    title = vid.title,
                    subtitle = vid.channelName.orEmpty().ifBlank { "YouTube" },
                    provider = GlobalMediaProvider.VIDEO,
                    imageUrl = vid.thumbnailUrl,
                    deepLinkUri = "faserf-app://video/play?videoId=$enc",
                    mediaType = "video",
                )
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.d(TAG, "Video Hub search skipped: ${ex.message}")
            emptyList()
        }

    private suspend fun searchMusicHub(ecosystem: FaserfEcosystemHost, query: String): List<GlobalMediaSearchHit> =
        try {
            val res = ecosystem.playbackController.api.search(query)
            if (!res.ok) return emptyList()
            MediaHubCatalogParser.parseSearchTracks(res.body).take(8).map { track ->
                val enc = URLEncoder.encode(track.id, "UTF-8")
                GlobalMediaSearchHit(
                    id = track.id,
                    title = track.title,
                    subtitle = listOf(track.artist, track.source.ifBlank { "Music" }).filter { it.isNotBlank() }.joinToString(" · "),
                    provider = GlobalMediaProvider.MUSIC,
                    imageUrl = track.artworkUrl.takeIf { it.isNotBlank() },
                    deepLinkUri = "faserf-app://music?trackId=$enc",
                    mediaType = "audio",
                )
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.d(TAG, "Music Hub search skipped: ${ex.message}")
            emptyList()
        }

    private suspend fun searchStreamingHub(ecosystem: FaserfEcosystemHost, query: String): List<GlobalMediaSearchHit> =
        try {
            ecosystem.pluginRuntime.streamingHubController.search(query).take(8).map { title ->
                GlobalMediaSearchHit(
                    id = title.id,
                    title = title.title,
                    subtitle = listOfNotNull(title.service.displayName, title.year?.toString()).joinToString(" · "),
                    provider = GlobalMediaProvider.STREAMING,
                    imageUrl = title.posterUrl ?: title.backdropUrl,
                    deepLinkUri = title.deepLinkUri?.takeIf { it.isNotBlank() } ?: "faserf-app://streaming-hub",
                    year = title.year,
                    mediaType = title.contentType.wireName,
                )
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.d(TAG, "Streaming Hub search skipped: ${ex.message}")
            emptyList()
        }

    private fun searchInstalledApps(apps: List<AppEntry>, query: String): List<GlobalMediaSearchHit> {
        val ql = query.lowercase(Locale.ROOT)
        return apps.asSequence()
            .filter { it.name.lowercase(Locale.ROOT).contains(ql) || it.packageName.lowercase(Locale.ROOT).contains(ql) }
            .take(6)
            .map { app ->
                GlobalMediaSearchHit(
                    id = app.packageName,
                    title = app.name,
                    subtitle = "App · ${app.packageName.substringAfterLast('.')}",
                    provider = GlobalMediaProvider.APP,
                    deepLinkUri = "app://${app.packageName}",
                    packageName = app.packageName,
                    mediaType = "app",
                )
            }.toList()
    }
}
