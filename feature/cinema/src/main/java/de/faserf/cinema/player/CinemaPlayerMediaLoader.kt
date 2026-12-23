package de.faserf.cinema.player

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
import de.faserf.cinemaproto.settings.ShaderPreset

/** Result of resolving a remote Jellyfin/Emby playback or Live TV stream. */
internal sealed interface RemoteLoadOutcome {
    data class LaunchExternal(val url: String, val title: String, val packageName: String) : RemoteLoadOutcome

    data class LiveReady(
        val client: MediaServerApiClient,
        val loadRequest: LoadRequest,
    ) : RemoteLoadOutcome

    data class ItemReady(
        val client: MediaServerApiClient,
        val mediaSourceId: String,
        val playSessionId: String?,
        val seriesId: String?,
        val title: String,
        val subtitle: String,
        val chapters: List<MediaChapter>,
        val segments: List<MediaSegment>,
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

    suspend fun resolveRemote(
        req: CinemaPlayerLaunchRequest,
        vaultManager: CinemaVaultManager,
        settingsStore: CinemaSettingsStore,
        playbackOutput: CinemaPlaybackOutput,
        isTvMode: Boolean,
    ): RemoteLoadOutcome {
        val server = vaultManager.resolveProfile(req.profile, req.serverId)
            ?: throw IllegalStateException("No Jellyfin or Emby server configured")
        val client = vaultManager.clientFor(server)
        val s = settingsStore.current
        if (req.isLive && !req.channelId.isNullOrBlank()) {
            val url = client.liveTv.buildTuneUrl(req.channelId)
            if (s.useExternalPlayer) {
                return RemoteLoadOutcome.LaunchExternal(url, req.title ?: "Live TV", s.externalPlayerPackage)
            }
            return RemoteLoadOutcome.LiveReady(
                client = client,
                loadRequest = LoadRequest(url = url, title = req.title ?: "Live TV", autoPlay = true),
            )
        }
        val itemId = req.itemId ?: throw IllegalArgumentException("Missing itemId")
        val details = client.browse.getItemDetails(itemId)
        val resolution = client.playback.resolvePlayback(
            itemId = itemId,
            mediaSourceId = req.mediaSourceId,
            quality = s.defaultQualityPreset,
            startPositionMs = req.startMs,
        )
        if (s.useExternalPlayer) {
            return RemoteLoadOutcome.LaunchExternal(resolution.streamUrl, details.name, s.externalPlayerPackage)
        }
        val segments = runCatching { client.playback.getMediaSegments(itemId, details.chapters) }.getOrDefault(emptyList())
        val formFactor = if (isTvMode) DeviceFormFactor.TV else DeviceFormFactor.PHONE
        val display = playbackOutput.display()
        val cfg = settingsStore.toEngineConfig()
        val videoStream = resolution.mediaSource.streams.firstOrNull { it.type.equals("Video", ignoreCase = true) }
        val serverStream = ServerStream(
            frameRate = videoStream?.frameRate,
            width = videoStream?.width,
            height = videoStream?.height,
            dynamicRange = if (details.badges.hasDolbyVision) DynamicRange.DOLBY_VISION else DynamicRange.SDR,
            transcode = resolution.isHlsTranscode,
        )
        OutputPolicy.preOpenVideo(serverStream, cfg, formFactor)?.let { info ->
            playbackOutput.apply(OutputPolicy.plan(info, display, cfg, formFactor, fullscreen = true))
        }
        val badgesText = details.badges.labels.joinToString(" · ")
        val summary = buildString {
            append(if (resolution.isDirectPlay) "Direct Play" else "HLS Transcode")
            resolution.container?.let { append(" ($it)") }
            if (badgesText.isNotBlank()) append(" · $badgesText")
        }
        val startMs = req.startMs.takeIf { it > 0L } ?: details.playbackPositionMs
        return RemoteLoadOutcome.ItemReady(
            client = client,
            mediaSourceId = resolution.mediaSourceId,
            playSessionId = resolution.playSessionId,
            seriesId = details.seriesId,
            title = details.seriesName?.let { sn -> "$sn — ${details.name}" } ?: details.name,
            subtitle = details.overview.orEmpty().take(120),
            chapters = details.chapters,
            segments = segments,
            fileInfoSummary = summary,
            loadRequest = LoadRequest(
                url = resolution.streamUrl,
                title = details.name,
                startSeconds = startMs / 1000.0,
                server = serverStream,
                autoPlay = true,
            ),
        )
    }
}
