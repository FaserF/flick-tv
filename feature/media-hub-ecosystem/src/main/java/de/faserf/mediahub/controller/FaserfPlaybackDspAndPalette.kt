package de.faserf.mediahub.controller

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import de.faserf.cinemaproto.api.MusicBitratePreset
import de.faserf.common.FaserfLogger
import de.faserf.designsystem.palette.ArtworkPaletteExtractor
import de.faserf.designsystem.palette.FaserfArtworkPalette
import de.faserf.mediacore.engine.BiquadFilterMath
import de.faserf.mediacore.engine.EqBand
import de.faserf.mediacore.engine.EqPreset
import de.faserf.mediacore.engine.TransitionStyle
import de.faserf.mediacore.queue.QueueDragMath
import de.faserf.mediacore.resolvers.WaterfallStreamResolver
import de.faserf.mediacore.sync.MusicSourceProvider
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.service.FaserfMediaLibraryService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class ResolvedPlayback(val url: String, val headers: Map<String, String> = emptyMap())

internal fun buildEqPreset(name: String, gains: DoubleArray): EqPreset = EqPreset(
    name = name,
    preampDb = 0.0,
    bands = BiquadFilterMath.ISO_10_BAND_HZ.mapIndexed { idx, freq ->
        EqBand(freqHz = freq, gainDb = gains.getOrElse(idx) { 0.0 })
    },
)

/**
 * Cohesive helpers for [FaserfPlaybackController]: DSP/Header/Volume Media3 commands,
 * Coil artwork palette sampling, stream resolution, 100ms ticker, and WS snapshot guard.
 */
internal fun sendDspCommand(
    mediaController: MediaController?,
    enabled: Boolean,
    presetName: String,
    skipSilence: Boolean,
    linearGain: Double = 1.0,
) {
    val mc = mediaController ?: return
    val args = Bundle().apply {
        putBoolean(FaserfMediaLibraryService.EXTRA_DSP_ENABLED, enabled)
        putString(FaserfMediaLibraryService.EXTRA_EQ_PRESET, presetName)
        putBoolean(FaserfMediaLibraryService.EXTRA_SKIP_SILENCE, skipSilence)
        putDouble(FaserfMediaLibraryService.EXTRA_LINEAR_GAIN, linearGain)
    }
    runCatching { mc.sendCustomCommand(SessionCommand(FaserfMediaLibraryService.CMD_SET_DSP, Bundle.EMPTY), args) }
        .onFailure { FaserfLogger.w(FaserfPlaybackController.TAG, "Failed sending DSP command", it) }
}

internal fun sendHeadersCommand(
    mediaController: MediaController?,
    url: String,
    headers: Map<String, String>,
) {
    if (mediaController == null || url.isBlank() || headers.isEmpty()) return
    val json = JSONObject(headers).toString()
    val args = Bundle().apply {
        putString(FaserfMediaLibraryService.EXTRA_URL, url)
        putString(FaserfMediaLibraryService.EXTRA_HEADERS_JSON, json)
    }
    runCatching { mediaController.sendCustomCommand(SessionCommand(FaserfMediaLibraryService.CMD_SET_HEADERS, Bundle.EMPTY), args) }
        .onFailure { FaserfLogger.w(FaserfPlaybackController.TAG, "Failed sending headers command", it) }
}

internal fun sendVolumeCommand(mediaController: MediaController?, volume: Float) {
    val mc = mediaController ?: return
    val clamped = volume.coerceIn(0f, 1f)
    val args = Bundle().apply { putFloat(FaserfMediaLibraryService.EXTRA_VOLUME, clamped) }
    runCatching {
        mc.volume = clamped
        mc.sendCustomCommand(SessionCommand(FaserfMediaLibraryService.CMD_SET_VOLUME, Bundle.EMPTY), args)
    }.onFailure { FaserfLogger.w(FaserfPlaybackController.TAG, "Failed sending volume command", it) }
}

internal suspend fun sampleArtworkPalette(context: Context, artworkUrl: String): FaserfArtworkPalette? {
    val clean = artworkUrl.trim()
    if (clean.isBlank()) return null
    ArtworkPaletteExtractor.getCached(clean)?.let { return it }
    return withContext(Dispatchers.IO) {
        runCatching {
            val request = ImageRequest.Builder(context)
                .data(clean)
                .size(200, 200)
                .allowHardware(false)
                .build()
            val result = context.imageLoader.execute(request)
            val bitmap = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
                ?: return@runCatching null
            ArtworkPaletteExtractor.fromBitmap(bitmap, cacheKey = clean)
        }.onFailure {
            FaserfLogger.w(FaserfPlaybackController.TAG, "Artwork palette extraction failed", it)
        }.getOrNull()
    }
}

internal fun FaserfPlaybackController.launchPaletteSample(track: PlaybackTrack) {
    val url = track.artworkUrl
    if (url.isBlank()) return
    scope.launch {
        val palette = sampleArtworkPalette(appContext, url) ?: return@launch
        if (_uiState.value.track?.id == track.id) {
            _uiState.value = _uiState.value.copy(palette = palette)
        }
    }
}

internal fun FaserfPlaybackController.computeNextQueueIndex(delta: Int): Int? {
    val ui = _uiState.value
    val list = ui.queue
    if (list.isEmpty()) return null
    val idx = list.indexOfFirst { it.id == ui.track?.id }.takeIf { it >= 0 } ?: 0
    if (ui.shuffle && list.size > 1 && delta > 0) {
        val candidates = list.indices.filter { it != idx }
        return candidates.random()
    }
    return ((idx + delta) % list.size + list.size) % list.size
}

internal fun FaserfPlaybackController.pushDspState() {
    val ui = _uiState.value
    val enabled = ui.eqPreset.bands.any { kotlin.math.abs(it.gainDb) > 0.05 } || ui.transitionStyle != TransitionStyle.CUT
    sendDspCommand(mediaController, enabled, ui.eqPreset.name, ui.skipSilence)
}

internal suspend fun FaserfPlaybackController.resolvePlayableUrl(
    track: PlaybackTrack,
    bitrate: MusicBitratePreset,
): ResolvedPlayback? {
    val provider = MusicSourceProvider.fromRaw(track.source)
    if (provider == MusicSourceProvider.JELLYFIN || provider == MusicSourceProvider.EMBY) {
        val url = serverMusicRepo.buildStreamUrl(track.id, bitrate) ?: return null
        return ResolvedPlayback(url)
    }
    if (track.uri.startsWith("http://") || track.uri.startsWith("https://") ||
        track.uri.startsWith("file://") || track.uri.startsWith("content://")
    ) {
        return ResolvedPlayback(track.uri)
    }
    if (!configStore.current.mediaHubConfigured) return null
    val resolved = multiProviderApi.resolveStreamUrl(
        trackId = track.id,
        provider = provider,
        qualityKbps = bitrate.toKbpsOrDefault(),
        title = track.title,
        artist = track.artist,
        album = track.album,
        durationMs = track.durationMs,
    )
    val url = resolved?.url?.takeIf { it.isNotBlank() }
        ?: resolved?.proxyFallbackUrl?.takeIf { it.isNotBlank() }
        ?: api.audioStreamUrl(track.id)
    return ResolvedPlayback(url = url, headers = resolved?.headers.orEmpty())
}

internal fun FaserfPlaybackController.startSocketObserver() {
    scope.launch {
        socket.state.collect { snap ->
            val cur = _uiState.value
            val localActive = cur.outputMode == PlaybackOutputMode.LOCAL_MEDIA3 &&
                (mediaController?.isPlaying == true || (cur.track != null && cur.isPlaying))
            val (reconciledIds, nextPending) = QueueDragMath.reconcile(
                snap.queue.map { it.id }, pendingMove, System.currentTimeMillis(),
            )
            pendingMove = nextPending
            val byId = (snap.queue + cur.queue).associateBy { it.id }
            val nextQueue = reconciledIds.mapNotNull { byId[it] }.ifEmpty { snap.queue.ifEmpty { cur.queue } }
            if (localActive) {
                _uiState.value = cur.copy(queue = nextQueue)
                return@collect
            }
            val track = snap.track ?: cur.track
            progressClock.update(snap.positionMs, snap.durationMs, snap.isPlaying, cur.playbackSpeed)
            _positionMsFlow.value = snap.positionMs
            _uiState.value = cur.copy(
                track = track, isPlaying = snap.isPlaying,
                positionMs = snap.positionMs, durationMs = snap.durationMs,
                queue = nextQueue, shuffle = snap.shuffle, repeatMode = snap.repeat,
            )
            drawSignal.invalidate()
        }
    }
}

internal fun FaserfPlaybackController.launchTickerLoop() = scope.launch {
    // Runs strictly while playing; exits cleanly when paused/stopped for 0 idle wakeups.
    while (_uiState.value.isPlaying) {
        val ui = _uiState.value
        val isLocal = ui.outputMode == PlaybackOutputMode.LOCAL_MEDIA3
        val mc = mediaController
        val pos = (if (isLocal && mc != null) mc.currentPosition else progressClock.currentPositionMs()).coerceAtLeast(0L)
        val dur = (if (isLocal && mc != null && mc.duration > 0L) mc.duration else ui.durationMs).coerceAtLeast(0L)
        progressClock.update(pos, dur, true, ui.playbackSpeed)
        _positionMsFlow.value = pos
        drawSignal.invalidate()
        if (dur > 0L && dur != ui.durationMs) {
            _uiState.value = _uiState.value.copy(durationMs = dur)
        }
        if (isLocal && ui.audioLab.abLoop.isActive) {
            val loopStart = ui.audioLab.abLoop.loopJumpTarget(pos)
            if (loopStart != null) {
                seekToMs(loopStart)
                continue
            }
        }
        if (isLocal && configStore.current.sponsorBlockEnabled && ui.sponsorSegments.isNotEmpty()) {
            val skipTo = WaterfallStreamResolver.findSkipTargetMs(pos, ui.sponsorSegments)
            if (skipTo != null && skipTo != lastSkippedTargetMs) {
                lastSkippedTargetMs = skipTo
                seekToMs(skipTo)
                _uiState.value = _uiState.value.copy(statusMessage = "Skipped SponsorBlock segment")
            }
        }
        val cfMs = deckStateMachine.config.crossfadeSeconds.coerceIn(0, 12) * 1000L
        if (isLocal && cfMs > 0L && dur > cfMs + 2_000L && ui.sleepTimerRemainingSec == 0) {
            val remaining = dur - pos
            if (remaining in 1L..cfMs) {
                sendVolumeCommand(mc, (remaining.toFloat() / cfMs.toFloat()).coerceIn(0.05f, 1f))
            }
        }
        delay(if (uiTickerForeground) 100L else 1_000L)
    }
}

internal fun FaserfPlaybackController.handleTrackEndedInternal() {
    val ui = _uiState.value
    val cur = ui.track ?: return
    when (ui.repeatMode) {
        "one" -> {
            seekToMs(0L)
            mediaController?.play()
        }
        "all" -> {
            val nextIdx = computeNextQueueIndex(1) ?: return
            playTrack(ui.queue[nextIdx], ui.queue)
        }
        else -> {
            val idx = ui.queue.indexOfFirst { it.id == cur.id }
            if (ui.shuffle && ui.queue.size > 1) {
                computeNextQueueIndex(1)?.let { playTrack(ui.queue[it], ui.queue) }
            } else if (idx in 0 until ui.queue.lastIndex) {
                playTrack(ui.queue[idx + 1], ui.queue)
            } else {
                _uiState.value = ui.copy(isPlaying = false, positionMs = ui.durationMs)
                sendVolumeCommand(mediaController, 1f)
            }
        }
    }
}
