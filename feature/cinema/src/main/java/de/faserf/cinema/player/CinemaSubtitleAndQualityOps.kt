// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import android.content.Context
import de.faserf.cinema.engine.CinemaMpvEngine
import de.faserf.cinema.engine.mpv.AudioChannels
import de.faserf.cinema.engine.mpv.Downmix
import de.faserf.cinema.engine.mpv.LoadRequest
import de.faserf.cinema.engine.mpv.SubtitleStyle
import de.faserf.cinema.engine.mpv.TrackInfo
import de.faserf.cinema.state.CinemaOfflineStore
import de.faserf.cinema.state.CinemaSettingsStore
import de.faserf.cinemaproto.api.BifArchive
import de.faserf.cinemaproto.api.EmbyBifScrubParser
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.api.StreamQualityPreset
import de.faserf.cinemaproto.api.VideoCodecCapabilities
import de.faserf.cinemaproto.settings.AudioChannelLimit
import de.faserf.cinemaproto.settings.CinemaSettings
import de.faserf.cinemaproto.settings.TrackMemoryEntry
import de.faserf.cinemaproto.vault.MediaServerKind
import de.faserf.common.FaserfLogger
import de.faserf.mediacore.engine.SpatialAudioProbeResult
import de.faserf.mediacore.engine.SpatialAudioTier
import de.faserf.mediacore.engine.TvSpatialAudioBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Result of re-resolving stream quality with full [de.faserf.cinemaproto.api.JellyfinDeviceProfile]. */
internal data class QualitySwitchResult(
    val loadRequest: LoadRequest,
    val mediaSourceId: String,
    val playSessionId: String?,
    val preset: StreamQualityPreset,
    val fileInfoSummary: String,
    val isDirectPlay: Boolean,
)

/** Result of downloading a remote subtitle and hot-attaching it to the active player engine. */
internal data class SubtitleHotAttachResult(
    val descriptor: ExternalSubtitleDescriptor,
    val localPath: String,
)

/**
 * Extracted quality switching, remote subtitle download & live hot-attach, Emby BIF scrub archive
 * fetching, and track memory operations — keeps [CinemaPlayerController] concise and JVM-testable.
 */
internal object CinemaSubtitleAndQualityOps {
    private const val TAG = "CinemaSubQualityOps"

    /**
     * Re-resolves playback via [de.faserf.cinemaproto.api.PlaybackApi.resolvePlayback] with the
     * requested [StreamQualityPreset] + full [VideoCodecCapabilities] (`JellyfinDeviceProfile`),
     * preserving [resumePositionMs], active audio/subtitle indices, and pause state.
     */
    suspend fun reresolveQuality(
        client: MediaServerApiClient,
        itemId: String,
        mediaSourceId: String?,
        qualityId: String,
        resumePositionMs: Long,
        title: String,
        headers: Map<String, String>,
        audioStreamIndex: Int? = null,
        subtitleStreamIndex: Int? = null,
        wasPaused: Boolean = false,
        codecCaps: VideoCodecCapabilities = VideoCodecCapabilities.DEFAULT,
    ): QualitySwitchResult? = try {
        val preset = CinemaPlayerExtras.resolveQualityPreset(qualityId)
        val safePosMs = resumePositionMs.coerceAtLeast(0L)
        val resolved = client.playback.resolvePlayback(
            itemId = itemId,
            mediaSourceId = mediaSourceId,
            quality = preset,
            audioStreamIndex = audioStreamIndex,
            subtitleStreamIndex = subtitleStreamIndex,
            startPositionMs = safePosMs,
            codecCaps = codecCaps,
            isLiveTv = false,
            preferFmp4Hls = true,
        )
        val targetUrl = if (preset != StreamQualityPreset.ORIGINAL && resolved.isDirectPlay) {
            client.playback.buildHlsTranscodeUrl(
                itemId = itemId,
                mediaSourceId = resolved.mediaSourceId,
                playSessionId = resolved.playSessionId,
                quality = preset,
                audioStreamIndex = audioStreamIndex,
                subtitleStreamIndex = subtitleStreamIndex,
            )
        } else {
            resolved.streamUrl
        }
        val effectiveDirect = resolved.isDirectPlay && preset == StreamQualityPreset.ORIGINAL
        val summary = "${preset.label} · ${if (effectiveDirect) "Direct Play" else "HLS Transcode"}"
        QualitySwitchResult(
            loadRequest = LoadRequest(
                url = targetUrl,
                title = title,
                startSeconds = safePosMs / 1000.0,
                headers = headers,
                autoPlay = !wasPaused,
            ),
            mediaSourceId = resolved.mediaSourceId,
            playSessionId = resolved.playSessionId,
            preset = preset,
            fileInfoSummary = summary,
            isDirectPlay = effectiveDirect,
        )
    } catch (ex: CancellationException) {
        throw ex
    } catch (ex: Exception) {
        FaserfLogger.w(TAG, "Quality re-resolve failed for $itemId ($qualityId)", ex)
        null
    }

    /**
     * Downloads [subtitleId] on the media server, polls item metadata for up to 15s (every 1.5s)
     * until the newly added external subtitle appears, fetches it via [fetchSidecar], and live-attaches it.
     */
    suspend fun downloadAndAttachRemoteSubtitle(
        client: MediaServerApiClient,
        itemId: String,
        mediaSourceId: String,
        subtitleId: String,
        streamUrl: String,
        authHeaders: Map<String, String>,
        beforeExternalIndices: Set<Int>,
        maxWaitMs: Long = 15_000L,
        pollIntervalMs: Long = 1_500L,
        fetchSidecar: suspend (subUrl: String, streamUrl: String, headers: Map<String, String>) -> String?,
        attachTrack: (localPath: String, descriptor: ExternalSubtitleDescriptor) -> Unit,
    ): SubtitleHotAttachResult? {
        if (!CinemaPlayerRemoteOps.downloadRemoteSubtitle(client, itemId, subtitleId)) return null
        return try {
            var elapsedMs = 0L
            while (elapsedMs <= maxWaitMs) {
                val refreshed = client.browse.getItemDetails(itemId)
                val src = refreshed.mediaSources.firstOrNull { it.id == mediaSourceId }
                    ?: refreshed.mediaSources.firstOrNull()
                val newSub = src?.let { CinemaPlayerExtras.findNewlyDownloadedSubtitle(beforeExternalIndices, it.streams) }
                if (src != null && newSub != null) {
                    val descriptor = CinemaPlayerExtras.buildHotAttachSubtitleDescriptor(client, itemId, src.id, newSub)
                    val localPath = fetchSidecar(descriptor.url, streamUrl, authHeaders) ?: return null
                    attachTrack(localPath, descriptor)
                    return SubtitleHotAttachResult(descriptor = descriptor, localPath = localPath)
                }
                if (pollIntervalMs <= 0L || elapsedMs + pollIntervalMs > maxWaitMs) break
                delay(pollIntervalMs)
                elapsedMs += pollIntervalMs
            }
            null
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w(TAG, "Failed hot-attaching downloaded subtitle $subtitleId", ex)
            null
        }
    }

    /** Fetches and parses an Emby BIF binary archive for scrub thumbnail previews. */
    suspend fun fetchEmbyBifArchive(
        client: MediaServerApiClient,
        itemId: String,
        mediaSourceId: String?,
        width: Int = 320,
    ): BifArchive? = withContext(Dispatchers.IO) {
        if (client.config.kind != MediaServerKind.EMBY) return@withContext null
        try {
            EmbyBifScrubParser.fetchBif(client.transport, itemId, width = width, mediaSourceId = mediaSourceId)
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.d(TAG, "Emby BIF archive unavailable for $itemId: ${ex.message}")
            null
        }
    }

    /** Applies remembered or preferred audio/subtitle/speed choices once engine tracks load. */
    fun applyPreferredAndRememberedTracks(
        tracks: List<TrackInfo>,
        settingsStore: CinemaSettingsStore,
        serverId: String,
        itemId: String,
        seriesId: String?,
        onSelectAudio: (Long) -> Unit,
        onSelectSubtitle: (Long?) -> Unit,
        onSetSpeed: (Double) -> Unit,
    ) {
        val remembered = settingsStore.resolveTrackSelection(serverId, itemId, seriesId)
        val s = settingsStore.current
        if (remembered?.audioStreamIndex != null) {
            onSelectAudio(remembered.audioStreamIndex!!.toLong())
        } else if (s.audioPreferredLanguage.isNotBlank()) {
            tracks.firstOrNull { it.type == "audio" && it.language.equals(s.audioPreferredLanguage, ignoreCase = true) }
                ?.let { onSelectAudio(it.id) }
        }
        if (remembered?.subtitleStreamIndex != null) {
            onSelectSubtitle(remembered.subtitleStreamIndex!!.toLong())
        } else if (s.subtitlePreferredLanguage.isNotBlank()) {
            tracks.firstOrNull { it.type == "sub" && it.language.equals(s.subtitlePreferredLanguage, ignoreCase = true) }
                ?.let { onSelectSubtitle(it.id) }
        }
        remembered?.playbackSpeed?.let(onSetSpeed)
    }

    fun persistTrackChoice(
        settingsStore: CinemaSettingsStore,
        serverId: String?,
        itemId: String?,
        seriesId: String?,
        audioIdx: Int? = null,
        subIdx: Int? = null,
        speed: Double? = null,
    ) {
        if (serverId == null || itemId == null) return
        val prev = settingsStore.resolveTrackSelection(serverId, itemId, seriesId) ?: TrackMemoryEntry()
        settingsStore.rememberTrackSelection(
            serverId,
            itemId,
            seriesId,
            prev.copy(
                audioStreamIndex = audioIdx ?: prev.audioStreamIndex,
                subtitleStreamIndex = subIdx ?: prev.subtitleStreamIndex,
                playbackSpeed = speed ?: prev.playbackSpeed,
                updatedAtEpochMs = System.currentTimeMillis(),
            ),
        )
    }

    /** Applies initial audio channel layout, normalization, center boost, and subtitle styling to [engine]. */
    fun applyInitialEngineAudioAndSubtitleStyle(engine: CinemaMpvEngine, s: CinemaSettings) {
        val channels = when (s.audioChannelLimit) {
            AudioChannelLimit.AUTO -> AudioChannels.AUTO
            AudioChannelLimit.SURROUND_5_1 -> AudioChannels.SURROUND_51
            AudioChannelLimit.STEREO -> AudioChannels.STEREO
        }
        engine.setAudioChannels(channels, if (s.centerChannelBoostDb > 0.0) Downmix.CENTER_BOOST else Downmix.DEFAULT)
        engine.setCenterChannelBoost(s.centerChannelBoostDb)
        engine.setAudioNormalization(s.downmixNormalize)
        engine.setSubtitleStyle(
            SubtitleStyle(
                fontSize = s.subtitleFontSize,
                textColor = s.subtitleTextColorHex,
                borderColor = s.subtitleBorderColorHex,
                backgroundColor = s.subtitleBackgroundColorHex,
                borderSize = s.subtitleBorderWidth,
                pos = s.subtitlePositionPercent,
                marginY = s.subtitleMarginVertical,
                marginX = s.subtitleMarginHorizontal,
                alignY = s.subtitleAnchor.wireName,
                scale = s.subtitleRenderScale,
                assOverride = s.subtitleAssOverride.wireName,
            ),
        )
    }

    /** Probes TV 16 IAMF/Eclipsa, Spatializer, HDMI Atmos/DTS-HD, or DSP fallback and aligns mpv audio routing. */
    fun applySpatialAudioTier(
        engine: CinemaMpvEngine,
        context: Context,
        preferredDspFallbackId: String = "wide_stereo",
    ): SpatialAudioProbeResult {
        val probe = TvSpatialAudioBridge.probe(context, preferredDspFallbackId)
        FaserfLogger.i(TAG, "Spatial audio tier=${probe.tier} (iamf=${probe.hasIamfEclipsaCodec || probe.hasIamfAudioEncoding}, atmos=${probe.hasHdmiAtmos}, dtsHd=${probe.hasHdmiDtsHd})")
        when (probe.tier) {
            SpatialAudioTier.IAMF_ECLIPSA_NATIVE,
            SpatialAudioTier.PLATFORM_SPATIALIZER,
            SpatialAudioTier.HDMI_PASSTHROUGH_ATMOS,
            SpatialAudioTier.HDMI_PASSTHROUGH_DTS_HD -> engine.setAudioChannels(AudioChannels.AUTO, Downmix.DEFAULT)
            SpatialAudioTier.DSP_VIRTUAL_FALLBACK -> Unit
        }
        return probe
    }

    /** Reports progress/stopped state to Jellyfin/Emby or falls back to the offline watched outbox. */
    suspend fun reportRemotePlayState(
        client: MediaServerApiClient,
        offlineStore: CinemaOfflineStore,
        isLive: Boolean,
        liveChannelId: String?,
        itemId: String,
        mediaSourceId: String,
        playSessionId: String?,
        positionMs: Long,
        paused: Boolean,
        stopped: Boolean,
    ) {
        if (isLive && stopped) {
            CinemaPlayerRemoteOps.closeLiveStream(client, liveChannelId)
            return
        }
        try {
            if (stopped) client.playback.reportStopped(itemId, mediaSourceId, playSessionId, positionMs)
            else client.playback.reportProgress(itemId, mediaSourceId, playSessionId, positionMs, paused)
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w(TAG, "Queued offline progress fallback for $itemId", ex)
            offlineStore.enqueueWatchedMutation(client.serverId, itemId, played = null, positionMs = positionMs)
        }
    }
}
