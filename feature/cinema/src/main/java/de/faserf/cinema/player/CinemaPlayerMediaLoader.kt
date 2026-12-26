package de.faserf.cinema.player

import android.content.Context
import de.faserf.cinema.engine.CinemaPlaybackOutput
import de.faserf.cinema.engine.mpv.Anime4kMode
import de.faserf.cinema.engine.mpv.Anime4kQuality
import de.faserf.cinema.engine.mpv.ArtCnnModel
import de.faserf.cinema.engine.mpv.ArtCnnVariant
import de.faserf.cinema.engine.mpv.DynamicRange
import de.faserf.cinema.engine.mpv.LoadRequest
import de.faserf.cinema.engine.mpv.ServerStream
import de.faserf.cinema.engine.mpv.ShaderPreset as EngineShaderPreset
import de.faserf.cinema.engine.output.DeviceFormFactor
import de.faserf.cinema.engine.output.OutputPolicy
import de.faserf.cinema.state.CinemaSettingsStore
import de.faserf.cinema.state.CinemaVaultManager
import de.faserf.cinemaproto.api.MediaChapter
import de.faserf.cinemaproto.api.MediaSegment
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.api.MediaStream
import de.faserf.cinemaproto.api.TrickplayManifest
import de.faserf.cinemaproto.settings.PlaybackEngine
import de.faserf.cinemaproto.settings.ShaderPreset

/** Result of resolving a remote Jellyfin/Emby playback or Live TV stream. */
internal sealed interface RemoteLoadOutcome {
    data class LaunchExternal(val url: String, val title: String, val packageName: String) : RemoteLoadOutcome

    data class LiveReady(
        val client: MediaServerApiClient,
        val channelId: String,
        val liveStreamId: String?,
        val playSessionId: String?,
        val mediaSourceId: String?,
        val loadRequest: LoadRequest,
    ) : RemoteLoadOutcome

    data class ItemReady(
        val client: MediaServerApiClient,
        val resolvedItemId: String,
        val mediaSourceId: String,
        val playSessionId: String?,
        val seriesId: String?,
        val title: String,
        val subtitle: String,
        val tmdbId: String? = null,
        val imdbId: String? = null,
        val mediaType: String = "movie",
        val chapters: List<MediaChapter>,
        val segments: List<MediaSegment>,
        val externalSubtitles: List<ExternalSubtitleDescriptor>,
        val trickplayManifest: TrickplayManifest?,
        val authHeaders: Map<String, String>,
        val fileInfoSummary: String,
        val loadRequest: LoadRequest,
    ) : RemoteLoadOutcome
}

internal object CinemaPlayerMediaLoader {
    fun toEngineShaderPreset(preset: ShaderPreset): EngineShaderPreset = when (preset) {
        ShaderPreset.NONE, ShaderPreset.CUSTOM -> EngineShaderPreset.Off
        ShaderPreset.NVSCALER -> EngineShaderPreset.NvScaler
        ShaderPreset.ARTCNN_C4F16 -> EngineShaderPreset.ArtCnn(ArtCnnModel.C4F16, ArtCnnVariant.NEUTRAL)
        ShaderPreset.ANIME4K_FAST -> EngineShaderPreset.Anime4k(Anime4kQuality.FAST, Anime4kMode.A)
        ShaderPreset.ANIME4K_HQ -> EngineShaderPreset.Anime4k(Anime4kQuality.HQ, Anime4kMode.A)
    }

    fun detectDynamicRange(videoStream: MediaStream?, hasDolbyVisionBadge: Boolean, hasHdrBadge: Boolean): DynamicRange {
        val rangeType = videoStream?.videoRangeType.orEmpty().uppercase()
        val range = videoStream?.videoRange.orEmpty().uppercase()
        return when {
            hasDolbyVisionBadge || (videoStream?.dvProfile ?: 0) > 0 || rangeType.contains("DOVI") || rangeType.contains("DOLBY") ->
                DynamicRange.DOLBY_VISION
            rangeType.contains("HLG") -> DynamicRange.HLG
            rangeType.contains("HDR10") || rangeType.contains("PQ") || range == "HDR" || hasHdrBadge ->
                DynamicRange.HDR10
            else -> DynamicRange.SDR
        }
    }

    suspend fun resolveRemote(
        req: CinemaPlayerLaunchRequest,
        vaultManager: CinemaVaultManager,
        settingsStore: CinemaSettingsStore,
        playbackOutput: CinemaPlaybackOutput,
        isTvMode: Boolean,
        context: Context? = null,
    ): RemoteLoadOutcome {
        val initialServer = vaultManager.resolveProfile(req.profile, req.serverId)
            ?: throw IllegalStateException("No Jellyfin or Emby server configured")
        val server = vaultManager.ensureUserIdResolved(initialServer.id) ?: initialServer
        val client = vaultManager.clientFor(server)
        val s = settingsStore.current
        val wantsExternal = req.forceExternal || s.useExternalPlayer || s.playbackEngine == PlaybackEngine.EXTERNAL

        if (req.isLive && !req.channelId.isNullOrBlank()) {
            val session = runCatching { client.liveTv.openLiveStream(req.channelId) }.getOrNull()
            val url = session?.streamUrl ?: client.liveTv.buildTuneUrl(req.channelId)
            if (wantsExternal) {
                return RemoteLoadOutcome.LaunchExternal(url, req.title ?: "Live TV", s.externalPlayerPackage)
            }
            return RemoteLoadOutcome.LiveReady(
                client = client,
                channelId = req.channelId,
                liveStreamId = session?.liveStreamId,
                playSessionId = session?.playSessionId,
                mediaSourceId = session?.mediaSourceId,
                loadRequest = LoadRequest(
                    url = url,
                    title = req.title ?: "Live TV",
                    headers = buildAuthHeaders(client),
                    autoPlay = true,
                ),
            )
        }

        val rawItemId = req.itemId ?: throw IllegalArgumentException("Missing itemId")
        var details = client.browse.getItemDetails(rawItemId)
        var targetItemId = rawItemId
        if (details.type.equals("Series", ignoreCase = true)) {
            val ep = CinemaPlayerRemoteOps.resolvePlayableItemForSeries(client, rawItemId)
                ?: throw IllegalStateException("No playable episodes found for ${details.name}")
            targetItemId = ep.id
            details = client.browse.getItemDetails(ep.id)
        }

        val isMetered = context?.let(CinemaNetworkQualityResolver::isMeteredOrCellular) ?: false
        val isRemoteNetwork = !CinemaNetworkQualityResolver.isLanServerUrl(client.transport.currentBaseUrl)
        val effectiveQuality = CinemaNetworkQualityResolver.resolveStreamQuality(
            settings = s,
            isMeteredOrCellular = isMetered,
            isRemoteNetwork = isRemoteNetwork,
        )
        val rawResolution = client.playback.resolvePlayback(
            itemId = targetItemId,
            mediaSourceId = if (targetItemId == rawItemId) req.mediaSourceId else null,
            quality = effectiveQuality,
            startPositionMs = req.startMs,
        )
        val resolution = if (CinemaNetworkQualityResolver.shouldForceHlsTranscode(s, rawResolution)) {
            val hlsUrl = client.playback.buildHlsTranscodeUrl(
                itemId = targetItemId,
                mediaSourceId = rawResolution.mediaSourceId,
                playSessionId = rawResolution.playSessionId,
                quality = effectiveQuality,
            )
            rawResolution.copy(
                streamUrl = hlsUrl,
                isDirectPlay = false,
                isHlsTranscode = true,
                container = "hls",
            )
        } else {
            rawResolution
        }
        if (wantsExternal) {
            return RemoteLoadOutcome.LaunchExternal(resolution.streamUrl, details.name, s.externalPlayerPackage)
        }

        val authHeaders = buildAuthHeaders(client)
        val segments = runCatching { client.playback.getMediaSegments(targetItemId, details.chapters) }.getOrDefault(emptyList())
        val trickplay = CinemaPlayerRemoteOps.fetchTrickplayManifest(client, targetItemId, resolution.mediaSourceId)
        val formFactor = if (isTvMode) DeviceFormFactor.TV else DeviceFormFactor.PHONE
        val display = playbackOutput.display()
        val cfg = settingsStore.toEngineConfig()
        val videoStream = resolution.mediaSource.streams.firstOrNull { it.type.equals("Video", ignoreCase = true) }
        val dynamicRange = detectDynamicRange(
            videoStream = videoStream,
            hasDolbyVisionBadge = details.badges.hasDolbyVision,
            hasHdrBadge = details.badges.labels.any { it.contains("HDR", ignoreCase = true) || it.contains("HLG", ignoreCase = true) },
        )
        val serverStream = ServerStream(
            frameRate = videoStream?.frameRate,
            width = videoStream?.width,
            height = videoStream?.height,
            dynamicRange = dynamicRange,
            transcode = resolution.isHlsTranscode,
        )
        OutputPolicy.preOpenVideo(serverStream, cfg, formFactor)?.let { info ->
            playbackOutput.apply(OutputPolicy.plan(info, display, cfg, formFactor, fullscreen = true))
        }

        val externalSubs = resolution.mediaSource.streams
            .filter { it.type.equals("Subtitle", ignoreCase = true) && it.isExternal }
            .mapNotNull { st ->
                val rawUrl = st.deliveryUrl?.takeIf { it.isNotBlank() }?.let { d ->
                    if (d.startsWith("http", ignoreCase = true)) d else "${client.transport.currentBaseUrl.trimEnd('/')}/${d.trimStart('/')}"
                } ?: client.playback.buildSubtitleStreamUrl(
                    itemId = targetItemId,
                    mediaSourceId = resolution.mediaSourceId,
                    streamIndex = st.index,
                    format = st.codec?.lowercase()?.takeIf { it in setOf("srt", "ass", "ssa", "vtt") } ?: "srt",
                )
                ExternalSubtitleDescriptor(
                    url = rawUrl,
                    title = st.displayTitle ?: st.title,
                    language = st.language,
                    streamIndex = st.index,
                    isDefault = st.isDefault,
                )
            }

        val badgesText = details.badges.labels.joinToString(" · ")
        val summary = buildString {
            append(if (resolution.isDirectPlay) "Direct Play" else "HLS Transcode")
            resolution.container?.let { append(" ($it)") }
            if (dynamicRange != DynamicRange.SDR) append(" · ${dynamicRange.name}")
            if (badgesText.isNotBlank()) append(" · $badgesText")
        }
        val startMs = req.startMs.takeIf { it > 0L } ?: details.playbackPositionMs
        return RemoteLoadOutcome.ItemReady(
            client = client,
            resolvedItemId = targetItemId,
            mediaSourceId = resolution.mediaSourceId,
            playSessionId = resolution.playSessionId,
            seriesId = details.seriesId,
            title = details.seriesName?.let { sn -> "$sn — ${details.name}" } ?: details.name,
            subtitle = details.overview.orEmpty().take(120),
            tmdbId = details.externalIds.tmdbId,
            imdbId = details.externalIds.imdbId,
            mediaType = details.type.lowercase(),
            chapters = details.chapters,
            segments = segments,
            externalSubtitles = externalSubs,
            trickplayManifest = trickplay,
            authHeaders = authHeaders,
            fileInfoSummary = summary,
            loadRequest = LoadRequest(
                url = resolution.streamUrl,
                title = details.name,
                startSeconds = startMs / 1000.0,
                headers = authHeaders,
                server = serverStream,
                autoPlay = true,
            ),
        )
    }

    private fun buildAuthHeaders(client: MediaServerApiClient): Map<String, String> = buildMap {
        put("Authorization", client.transport.authHeader)
        client.config.token?.takeIf { it.isNotBlank() }?.let { token ->
            put("X-Emby-Token", token)
            put("X-MediaBrowser-Token", token)
        }
    }
}
