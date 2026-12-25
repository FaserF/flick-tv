// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.cast.model.CastItem
import de.faserf.cinema.engine.mpv.LoadRequest
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinemaproto.api.EmbyBifScrubParser
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.api.MediaStream
import de.faserf.cinemaproto.api.StreamQualityPreset
import de.faserf.cinemaproto.vault.MediaServerKind
import de.faserf.common.FaserfLogger
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Pure JVM-testable helpers extracted from [CinemaPlayerController]:
 * quality preset resolution, remote subtitle hot-attach diffing, Emby BIF URL lookup,
 * and Universal Handoff payload construction.
 */
internal object CinemaPlayerExtras {
    private const val TAG = "CinemaPlayerExtras"

    /** Maps a UI quality identifier (`direct`, `original`, `1080p_10m`, `720p_4m`, etc.) to [StreamQualityPreset]. */
    fun resolveQualityPreset(qualityId: String): StreamQualityPreset {
        val norm = qualityId.trim().lowercase()
        return when (norm) {
            "direct", "original", "auto" -> StreamQualityPreset.ORIGINAL
            "4k", "2160p", "4k_40m" -> StreamQualityPreset.Q_4K_40M
            "1080p", "1080p_20m", "high" -> StreamQualityPreset.Q_1080P_20M
            "1080p_10m", "medium_high" -> StreamQualityPreset.Q_1080P_10M
            "720p", "720p_4m", "medium" -> StreamQualityPreset.Q_720P_4M
            "480p", "480p_1_5m", "low" -> StreamQualityPreset.Q_480P_1_5M
            else -> StreamQualityPreset.fromWire(norm)
        }
    }

    /** Re-resolves the active playback stream at [qualityId] and seeks to [resumePositionMs]. */
    suspend fun reresolveStreamForQuality(
        client: MediaServerApiClient,
        itemId: String,
        mediaSourceId: String?,
        qualityId: String,
        resumePositionMs: Long,
        title: String,
        headers: Map<String, String>,
    ): Pair<LoadRequest, String>? {
        return try {
            val preset = resolveQualityPreset(qualityId)
            val resolved = client.playback.resolvePlayback(
                itemId = itemId,
                mediaSourceId = mediaSourceId,
                quality = preset,
                startPositionMs = resumePositionMs.coerceAtLeast(0L),
            )
            val targetUrl = if (preset != StreamQualityPreset.ORIGINAL && resolved.isDirectPlay) {
                client.playback.buildHlsTranscodeUrl(
                    itemId = itemId,
                    mediaSourceId = resolved.mediaSourceId,
                    playSessionId = resolved.playSessionId,
                    quality = preset,
                )
            } else {
                resolved.streamUrl
            }
            val summary = "${preset.label} · ${if (resolved.isDirectPlay && preset == StreamQualityPreset.ORIGINAL) "Direct Play" else "HLS"}"
            LoadRequest(
                url = targetUrl,
                title = title,
                startSeconds = resumePositionMs.coerceAtLeast(0L) / 1000.0,
                headers = headers,
                autoPlay = true,
            ) to summary
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w(TAG, "Quality re-resolve failed for $itemId ($qualityId)", ex)
            null
        }
    }

    /** Selects the newly downloaded external subtitle stream descriptor by comparing stream indices before/after download. */
    fun findNewlyDownloadedSubtitle(
        beforeIndices: Set<Int>,
        afterStreams: List<MediaStream>,
        preferredLanguage: String? = null,
    ): MediaStream? {
        val subs = afterStreams.filter { it.type.equals("Subtitle", ignoreCase = true) && it.isExternal }
        val added = subs.filter { it.index !in beforeIndices }
        return added.maxByOrNull { it.index }
            ?: subs.firstOrNull { !preferredLanguage.isNullOrBlank() && it.language.equals(preferredLanguage, ignoreCase = true) }
            ?: subs.maxByOrNull { it.index }
    }

    /** Builds a local subtitle stream URL for hot-attaching after `downloadRemoteSubtitle`. */
    fun buildHotAttachSubtitleDescriptor(
        client: MediaServerApiClient,
        itemId: String,
        mediaSourceId: String,
        stream: MediaStream,
    ): ExternalSubtitleDescriptor {
        val rawUrl = stream.deliveryUrl?.takeIf { it.isNotBlank() }?.let { d ->
            if (d.startsWith("http", ignoreCase = true)) d
            else "${client.transport.currentBaseUrl.trimEnd('/')}/${d.trimStart('/')}"
        } ?: client.playback.buildSubtitleStreamUrl(
            itemId = itemId,
            mediaSourceId = mediaSourceId,
            streamIndex = stream.index,
            format = stream.codec?.lowercase()?.takeIf { it in setOf("srt", "ass", "ssa", "vtt") } ?: "srt",
        )
        return ExternalSubtitleDescriptor(
            url = rawUrl,
            title = stream.displayTitle ?: stream.title ?: "Subtitle",
            language = stream.language,
            streamIndex = stream.index,
            isDefault = true,
        )
    }

    /** Fetches Emby BIF archive URL/preview when standard Jellyfin Trickplay manifest is absent. */
    suspend fun fetchEmbyBifUrl(
        client: MediaServerApiClient,
        itemId: String,
        mediaSourceId: String?,
    ): String? = withContext(Dispatchers.IO) {
        if (client.config.kind != MediaServerKind.EMBY) return@withContext null
        try {
            EmbyBifScrubParser.buildBifUrl(client.transport, itemId, width = 320, mediaSourceId = mediaSourceId)
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.d(TAG, "Emby BIF URL unavailable for $itemId: ${ex.message}")
            null
        }
    }

    fun buildUniversalHandoffPayload(
        client: MediaServerApiClient?,
        req: CinemaPlayerLaunchRequest?,
        state: CinemaPlayerUiState,
        resolvedItemId: String?,
        mediaSourceId: String?,
        streamUrl: String?,
        audioIdx: Int?,
        subIdx: Int?,
    ): UniversalHandoffPayload? {
        val server = client?.config ?: return null
        val activeReq = req ?: return null
        val isLive = activeReq.isLive && !activeReq.channelId.isNullOrBlank()
        val itemId = if (isLive) activeReq.channelId else resolvedItemId ?: return null
        val baseUrl = server.normalizedBaseUrls.firstOrNull()?.trimEnd('/').orEmpty()
        val artworkUrl = if (baseUrl.isNotBlank() && !itemId.isNullOrBlank()) "$baseUrl/Items/$itemId/Images/Primary" else ""
        return UniversalHandoffPayload(
            kind = if (isLive) HandoffContentKind.LIVE_TV else HandoffContentKind.CINEMA_VIDEO,
            title = state.title.ifBlank { activeReq.title.orEmpty().ifBlank { if (isLive) "Live TV" else "Cinema" } },
            subtitle = state.subtitle,
            artworkUrl = artworkUrl,
            streamUrl = streamUrl.orEmpty(),
            contentType = if (isLive) "application/x-mpegURL" else "video/mp4",
            positionMs = if (isLive) 0L else state.positionMs.coerceAtLeast(0L),
            durationMs = state.durationMs.coerceAtLeast(0L),
            isPlaying = !state.isPaused,
            serverId = server.id,
            itemId = itemId,
            mediaSourceId = mediaSourceId,
            audioStreamIndex = audioIdx,
            subtitleStreamIndex = subIdx,
            virtualAppId = "cinema",
        )
    }

    fun openCastHandoff(
        coordinator: CinemaSessionCoordinator,
        payload: UniversalHandoffPayload?,
        client: MediaServerApiClient?,
        req: CinemaPlayerLaunchRequest?,
        resolvedItemId: String?,
        mediaSourceId: String?,
        streamUrl: String?,
        state: CinemaPlayerUiState,
        audioIdx: Int?,
        subIdx: Int?,
        onCastStarted: () -> Unit,
    ) {
        val bridge = UniversalHandoffBridgeHost.instance
        if (bridge != null && payload != null) {
            bridge.requestHandoff(payload, payload.title)
            return
        }
        val peer = coordinator.castPeerRegistry.peers.value.firstOrNull() ?: return
        val server = client?.config ?: return
        val activeReq = req ?: return
        val castItem = when {
            activeReq.isLive && !activeReq.channelId.isNullOrBlank() -> CastItem.LiveTv(activeReq.channelId, activeReq.channelNumber)
            resolvedItemId != null -> CastItem.Video(
                itemId = resolvedItemId,
                startMs = state.positionMs,
                mediaSourceId = mediaSourceId,
                audioStreamIndex = audioIdx,
                subtitleStreamIndex = subIdx,
                streamUrl = streamUrl,
                title = state.title.takeIf { it.isNotBlank() },
            )
            else -> return
        }
        coordinator.castItemToPeer(peer, server, castItem).onSuccess { onCastStarted() }
    }

    fun startTogetherMode(req: CinemaPlayerLaunchRequest?, resolvedItemId: String?, state: CinemaPlayerUiState) {
        val bridge = UniversalHandoffBridgeHost.instance ?: return
        val activeReq = req ?: return
        val isLive = activeReq.isLive && !activeReq.channelId.isNullOrBlank()
        val itemId = if (isLive) activeReq.channelId.orEmpty() else resolvedItemId.orEmpty()
        if (itemId.isBlank()) return
        bridge.startTogetherRoom(
            mediaKind = if (isLive) "live_tv" else "cinema",
            itemId = itemId,
            title = state.title.ifBlank { activeReq.title.orEmpty().ifBlank { "Cinema" } },
            positionMs = if (isLive) 0L else state.positionMs.coerceAtLeast(0L),
        )
    }

    fun shouldAdvanceFromEpisode(stateHasEof: Boolean, inOutro: Boolean, cancelled: Boolean, seriesId: String?): Boolean =
        (stateHasEof || inOutro) && !cancelled && seriesId != null

    fun resolveNextItem(currentItemId: String, episodes: List<MediaItem>): MediaItem? {
        val idx = episodes.indexOfFirst { it.id == currentItemId }
        return if (idx >= 0 && idx + 1 < episodes.size) episodes[idx + 1] else episodes.firstOrNull { !it.played && it.id != currentItemId }
    }
}
