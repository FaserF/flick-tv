package de.faserf.cinema.player

import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.api.RemoteSubtitleResult
import de.faserf.cinemaproto.api.TrickplayManifest
import de.faserf.cinemaproto.continuity.EpisodeContinuityEngine
import de.faserf.cinemaproto.continuity.EpisodeContinuityInfo
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * External subtitle track resolved from Jellyfin/Emby `MediaSource.streams` (`isExternal = true`).
 */
data class ExternalSubtitleDescriptor(
    val url: String,
    val title: String?,
    val language: String?,
    val streamIndex: Int,
    val isDefault: Boolean,
)

/**
 * Auxiliary remote playback operations extracted from [CinemaPlayerActivity]:
 * Trickplay manifest lookup, Next Up resolution, remote subtitle search/download,
 * and Live TV tuner close reporting.
 */
internal object CinemaPlayerRemoteOps {
    private const val TAG = "CinemaPlayerRemoteOps"

    suspend fun fetchTrickplayManifest(
        client: MediaServerApiClient,
        itemId: String,
        mediaSourceId: String,
    ): TrickplayManifest? = withContext(Dispatchers.IO) {
        try {
            val json = client.transport.getJsonObject(
                "/${"Users"}/${client.transport.userId}/Items/$itemId",
                mapOf("Fields" to "Trickplay"),
            )
            val tpObj = json.optJSONObject("Trickplay") ?: return@withContext null
            client.playback.parseTrickplayManifest(itemId, mediaSourceId, tpObj).firstOrNull()
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.d(TAG, "No trickplay manifest for $itemId: ${ex.message}")
            null
        }
    }

    suspend fun resolveNextEpisode(
        client: MediaServerApiClient,
        seriesId: String,
        currentItemId: String,
    ): MediaItem? {
        return try {
            val nextUp = client.browse.getNextUp(limit = 10, seriesId = seriesId)
                .firstOrNull { it.id != currentItemId }
            if (nextUp != null) return nextUp
            val episodes = client.browse.getEpisodes(seriesId)
            val currentIdx = episodes.indexOfFirst { it.id == currentItemId }
            if (currentIdx >= 0 && currentIdx + 1 < episodes.size) {
                episodes[currentIdx + 1]
            } else {
                episodes.firstOrNull { !it.played && it.id != currentItemId }
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w(TAG, "Failed resolving next episode for series $seriesId", ex)
            null
        }
    }

    suspend fun resolveEpisodeContinuity(
        client: MediaServerApiClient,
        seriesId: String,
        currentItemId: String,
    ): Pair<MediaItem?, EpisodeContinuityInfo?> = try {
        val episodes = client.browse.getEpisodes(seriesId)
        val current = episodes.firstOrNull { it.id == currentItemId } ?: return null to null
        EpisodeContinuityEngine.resolveNextEpisodeWithContinuity(current, episodes)
    } catch (ex: CancellationException) {
        throw ex
    } catch (ex: Exception) {
        FaserfLogger.w(TAG, "Failed resolving continuity for series $seriesId", ex)
        null to null
    }

    suspend fun resolvePlayableItemForSeries(
        client: MediaServerApiClient,
        seriesId: String,
    ): MediaItem? = try {
        client.browse.getNextUp(limit = 1, seriesId = seriesId).firstOrNull()
            ?: client.browse.getEpisodes(seriesId).let { eps ->
                eps.firstOrNull { !it.played } ?: eps.firstOrNull()
            }
    } catch (ex: CancellationException) {
        throw ex
    } catch (ex: Exception) {
        FaserfLogger.w(TAG, "Failed resolving episode for Series $seriesId", ex)
        null
    }

    suspend fun searchSubtitles(
        client: MediaServerApiClient,
        itemId: String,
        language: String,
    ): List<RemoteSubtitleResult> = try {
        client.playback.searchRemoteSubtitles(itemId, language.ifBlank { "eng" })
    } catch (ex: CancellationException) {
        throw ex
    } catch (ex: Exception) {
        FaserfLogger.w(TAG, "Remote subtitle search failed for $itemId", ex)
        emptyList()
    }

    suspend fun downloadRemoteSubtitle(
        client: MediaServerApiClient,
        itemId: String,
        subtitleId: String,
    ): Boolean = try {
        client.playback.downloadRemoteSubtitle(itemId, subtitleId)
        true
    } catch (ex: CancellationException) {
        throw ex
    } catch (ex: Exception) {
        FaserfLogger.w(TAG, "Remote subtitle download failed for $subtitleId", ex)
        false
    }

    suspend fun closeLiveStream(client: MediaServerApiClient, liveStreamId: String?) {
        if (liveStreamId.isNullOrBlank()) return
        try {
            val payload = JSONObject().put("LiveStreamId", liveStreamId)
            client.transport.postJson("/LiveTv/LiveStreams/Close", payload)
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.d(TAG, "Live TV tuner close skipped: ${ex.message}")
        }
    }

    suspend fun fetchRemoteTrailers(
        client: MediaServerApiClient,
        itemId: String,
        httpClient: OkHttpClient = client.transport.httpClient,
    ): List<String> = withContext(Dispatchers.IO) {
        try {
            val url = client.transport.buildUrl(
                "/${"Users"}/${client.transport.userId}/Items/$itemId",
                mapOf("Fields" to "RemoteTrailers"),
            )
            val req = Request.Builder()
                .url(url)
                .header("Authorization", client.transport.authHeader)
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("RemoteTrailers")
                    ?: return@withContext emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        val u = arr.optJSONObject(i)?.optString("Url")?.takeIf { it.isNotBlank() } ?: continue
                        add(u)
                    }
                }
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.d(TAG, "RemoteTrailers lookup failed for $itemId: ${ex.message}")
            emptyList()
        }
    }
}
