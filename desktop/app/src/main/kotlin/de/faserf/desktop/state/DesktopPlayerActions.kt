// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.cast.model.CastItem
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.api.StreamQualityPreset
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val TAG = "DesktopPlayerActions"

/**
 * Attaches an embedded Win32 `HWND` (or Linux X11 window ID) resolved from the Compose
 * `SwingPanel` AWT `Canvas` to [DesktopAppController.mpvHost].
 */
fun DesktopAppController.attachVideoSurface(hwnd: Long) {
    activeVideoHwnd = hwnd
    val pb = _state.value.playback ?: return
    if (pb.isAudioOnly || hwnd == 0L || mpvHost.attachedHwnd == hwnd) return
    startMpvPlayback(
        url = pb.streamUrl,
        title = pb.title,
        startSeconds = pb.positionSeconds,
        audioStreamIndex = pb.selectedAudioTrackId,
        subtitleStreamIndex = pb.selectedSubTrackId,
        playbackSpeed = pb.speed,
        audioStreamUrl = pb.audioStreamUrl,
        audioOnly = false,
    )
}

fun DesktopAppController.toggleAudioVideoMode() {
    val pb = _state.value.playback ?: return
    val nextAudioOnly = !pb.isAudioOnly
    val vid = pb.videoId
    if (!vid.isNullOrBlank()) {
        val active = videoController.state.value.activeVideo
        videoController.playItem(
            item = DesktopVideoItem(vid, vid, active?.title ?: pb.title, active?.deArrowTitle.orEmpty(), active?.channelName.orEmpty()),
            startSeconds = pb.positionSeconds,
            audioOnly = nextAudioOnly,
        )
        if (nextAudioOnly) {
            musicController.syncExternalPlayback(
                track = DesktopMiniBarTrack(id = vid, title = pb.title, artist = active?.channelName.orEmpty(), streamUrl = pb.audioStreamUrl ?: pb.streamUrl, durationSec = pb.durationSeconds, provider = "youtube_music", videoId = vid),
                paused = pb.paused,
                positionSec = pb.positionSeconds,
                durationSec = pb.durationSeconds,
            )
            navigate(DesktopRoute.MUSIC)
        }
        return
    }
    _state.update { s -> s.copy(playback = pb.copy(isAudioOnly = nextAudioOnly, pipMode = false)) }
    startMpvPlayback(
        url = if (nextAudioOnly && !pb.audioStreamUrl.isNullOrBlank()) pb.audioStreamUrl else pb.streamUrl,
        title = pb.title,
        startSeconds = pb.positionSeconds,
        audioStreamUrl = if (nextAudioOnly) null else pb.audioStreamUrl,
        audioOnly = nextAudioOnly,
    )
    if (nextAudioOnly) {
        musicController.syncExternalPlayback(
            track = DesktopMiniBarTrack(id = pb.mediaItemId ?: pb.streamUrl, title = pb.title, artist = "Desktop Audio", streamUrl = pb.streamUrl, durationSec = pb.durationSeconds),
            paused = pb.paused,
            positionSec = pb.positionSeconds,
            durationSec = pb.durationSeconds,
        )
        navigate(DesktopRoute.MUSIC)
    }
}

fun DesktopAppController.selectQualityPreset(preset: String) {
    val pb = _state.value.playback ?: return
    _state.update { s -> s.copy(playback = pb.copy(qualityPreset = preset)) }
    if (!pb.videoId.isNullOrBlank()) {
        videoController.switchQuality(preset, pb.positionSeconds)
        return
    }
    val itemId = pb.mediaItemId ?: return
    val server = _state.value.vault.activeServer ?: return
    controllerScope.launch {
        runCatching {
            val client = MediaServerApiClient(server, okHttpClient)
            val resolved = client.playback.resolvePlayback(
                itemId = itemId,
                quality = StreamQualityPreset.fromWire(preset),
                startPositionMs = (pb.positionSeconds * 1000.0).toLong(),
            )
            resolved
        }.onSuccess { res ->
            playVideo(
                title = pb.title,
                streamUrl = res.streamUrl,
                startSeconds = pb.positionSeconds,
                tokenHeader = server.token,
                mediaItemId = itemId,
                qualityPreset = preset,
            )
        }.onFailure { err ->
            DesktopLog.w(TAG, err) { "Quality switch failed for $itemId" }
            _state.update { it.copy(toast = "Quality switch failed: ${err.message}") }
        }
    }
}

fun DesktopAppController.selectShaderPreset(preset: ShaderPreset) {
    updateCinemaSettings { it.copy(shaderPreset = preset) }
    val shaderDir = java.nio.file.Paths.get(System.getProperty("user.home", "."), ".faserf", "shaders", preset.name.lowercase())
    val shaderFiles = if (preset == ShaderPreset.NONE || !java.nio.file.Files.isDirectory(shaderDir)) {
        emptyList()
    } else {
        runCatching {
            java.nio.file.Files.list(shaderDir).use { stream ->
                stream.filter { it.toString().endsWith(".glsl", ignoreCase = true) }.sorted().toList()
            }
        }.getOrDefault(emptyList())
    }
    runCatching { mpvHost.setShaderChain(shaderFiles) }
        .onFailure { DesktopLog.w(TAG, it) { "Failed applying shader chain for ${preset.label}" } }
    _state.update { s -> s.copy(playback = s.playback?.copy(shaderPreset = preset)) }
}

fun DesktopAppController.selectAudioTrack(trackId: Int?) {
    mpvHost.setAudioTrack(trackId)
    _state.update { s -> s.copy(playback = s.playback?.copy(selectedAudioTrackId = trackId)) }
}

fun DesktopAppController.selectSubtitleTrack(trackId: Int?) {
    mpvHost.setSubtitleTrack(trackId)
    _state.update { s -> s.copy(playback = s.playback?.copy(selectedSubTrackId = trackId)) }
}

fun DesktopAppController.selectSecondarySubtitleTrack(trackId: Int?) {
    mpvHost.setSecondarySubtitle(trackId)
    _state.update { s -> s.copy(playback = s.playback?.copy(secondarySubTrackId = trackId)) }
}

fun DesktopAppController.cycleSubtitleTrack() {
    val pb = _state.value.playback ?: return
    val subs = pb.subtitleTracks
    if (subs.isEmpty()) return
    val curIdx = subs.indexOfFirst { it.id == pb.selectedSubTrackId }
    val nextId = if (curIdx < 0) subs.first().id else if (curIdx + 1 < subs.size) subs[curIdx + 1].id else null
    selectSubtitleTrack(nextId)
}

fun DesktopAppController.setAudioDelay(seconds: Double) {
    val clamped = seconds.coerceIn(-10.0, 10.0)
    mpvHost.setAudioDelaySeconds(clamped)
    _state.update { s -> s.copy(playback = s.playback?.copy(audioDelaySec = clamped)) }
}

fun DesktopAppController.setSubtitleDelay(seconds: Double) {
    val clamped = seconds.coerceIn(-10.0, 10.0)
    mpvHost.setSubtitleDelaySeconds(clamped)
    _state.update { s -> s.copy(playback = s.playback?.copy(subDelaySec = clamped)) }
}

fun DesktopAppController.setPlaybackSpeed(speed: Double) {
    val clamped = speed.coerceIn(0.25, 3.0)
    mpvHost.setSpeed(clamped)
    _state.update { s -> s.copy(playback = s.playback?.copy(speed = clamped)) }
}

fun DesktopAppController.frameStep(forward: Boolean) {
    mpvHost.frameStep(forward)
    _state.update { s -> s.copy(playback = s.playback?.copy(paused = true)) }
}

fun DesktopAppController.toggleDeinterlace() {
    val next = !(_state.value.playback?.deinterlace ?: false)
    mpvHost.setDeinterlace(next)
    _state.update { s -> s.copy(playback = s.playback?.copy(deinterlace = next)) }
}

fun DesktopAppController.toggleStatsOverlay() {
    val next = !(_state.value.playback?.statsVisible ?: false)
    val summary = if (next && mpvHost.isInitialized) mpvHost.readStatsSummary() else ""
    _state.update { s -> s.copy(playback = s.playback?.copy(statsVisible = next, statsSummary = summary)) }
}

fun DesktopAppController.togglePipMode() {
    _state.update { s -> s.copy(playback = s.playback?.copy(pipMode = !(s.playback.pipMode))) }
}

fun DesktopAppController.setAbLoopPoint(isStart: Boolean) {
    val pb = _state.value.playback ?: return
    val nextStart = if (isStart) pb.positionSeconds else pb.abLoopStartSec
    val nextEnd = if (!isStart) pb.positionSeconds else pb.abLoopEndSec
    mpvHost.setAbLoop(nextStart, nextEnd)
    _state.update { s -> s.copy(playback = pb.copy(abLoopStartSec = nextStart, abLoopEndSec = nextEnd)) }
}

fun DesktopAppController.clearAbLoop() {
    mpvHost.setAbLoop(null, null)
    _state.update { s -> s.copy(playback = s.playback?.copy(abLoopStartSec = null, abLoopEndSec = null)) }
}

fun DesktopAppController.setSleepTimer(minutes: Int) {
    val endEpoch = if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else null
    _state.update { s -> s.copy(playback = s.playback?.copy(sleepTimerMinutes = minutes.coerceAtLeast(0), sleepTimerEndEpochMs = endEpoch)) }
}

fun DesktopAppController.applyLiveMpvConf(raw: String) {
    val count = mpvHost.applyMpvConf(raw)
    _state.update { s ->
        s.copy(
            playback = s.playback?.copy(mpvConfDraft = raw),
            toast = if (count > 0) "Applied $count mpv.conf option(s)" else "Saved mpv.conf",
        )
    }
}

fun DesktopAppController.skipCurrentIntroOrSponsor() {
    val pb = _state.value.playback ?: return
    val target = pb.introSkipTargetSec ?: return
    mpvHost.seekAbsolute(target)
    _state.update { s -> s.copy(playback = pb.copy(positionSeconds = target, introSkipTargetSec = null)) }
}

fun DesktopAppController.cancelNextEpisodeCountdown() {
    _state.update { s -> s.copy(playback = s.playback?.copy(nextEpisodeTitle = null, nextEpisodeCountdownSec = null)) }
}

fun DesktopAppController.seekAbsolute(seconds: Double) {
    val target = seconds.coerceAtLeast(0.0)
    mpvHost.seekAbsolute(target)
    _state.update { s -> s.copy(playback = s.playback?.copy(positionSeconds = target)) }
}

internal fun DesktopAppController.createSharedMusicController(): DesktopMusicController = DesktopMusicController(
    onPlayAudio = { track, startSec ->
        val url = track.streamUrl.ifBlank {
            musicApi.resolveStreamUrl(
                _state.value.preferences.mediaHubBaseUrl,
                DesktopMusicTrack(track.id, track.title, track.artist, track.album, (track.durationSec * 1000).toLong(), DesktopMusicProvider.fromWire(track.provider)),
            )
        }
        val title = "${track.title} — ${track.artist}"
        val musicTrack = DesktopMusicTrack(track.id, track.title, track.artist, track.album, (track.durationSec * 1000).toLong(), DesktopMusicProvider.fromWire(track.provider), track.artworkUrl.ifBlank { null }, url)
        _state.update {
            it.copy(
                activeTrack = musicTrack,
                playback = ActivePlaybackState(
                    title = title,
                    streamUrl = url,
                    positionSeconds = startSec,
                    durationSeconds = track.durationSec,
                    isAudioOnly = true,
                    videoId = track.videoId,
                ),
            )
        }
        startMpvPlayback(url, title, startSeconds = startSec, audioOnly = true)
        publishPresenceAndSmtc(_state.value.playback)
    },
    onSetPaused = { paused ->
        mpvHost.setPaused(paused)
        _state.update { s -> s.copy(playback = s.playback?.copy(paused = paused)) }
        publishPresenceAndSmtc(_state.value.playback)
    },
    onSeekSec = { sec -> seekAbsolute(sec) },
    onSetVolume = { pct ->
        mpvHost.setVolume(pct)
        _state.update { s -> s.copy(playback = s.playback?.copy(volume = pct)) }
    },
    onApplyMpvProps = { props -> props.forEach { (k, v) -> mpvHost.setProperty(k, v) } },
    onSwitchToVideo = { track, posSec ->
        val vid = track.videoId
        if (!vid.isNullOrBlank()) {
            videoController.playItem(DesktopVideoItem(vid, vid, track.title, channelName = track.artist), startSeconds = posSec, audioOnly = false)
        } else if (track.streamUrl.isNotBlank()) {
            playVideo(title = track.title, streamUrl = track.streamUrl, startSeconds = posSec, audioOnly = false)
        }
    },
    proApi = musicProApi,
)

internal suspend fun DesktopAppController.pollPlaybackLoopImpl() {
    while (controllerScope.isActive) {
        delay(1_000L)
        val current = _state.value.playback ?: continue
        val sleepEnd = current.sleepTimerEndEpochMs
        if (sleepEnd != null && System.currentTimeMillis() >= sleepEnd) {
            mpvHost.setPaused(true)
            _state.update { it.copy(playback = it.playback?.copy(paused = true, sleepTimerEndEpochMs = null, sleepTimerMinutes = 0), toast = "Sleep timer paused playback") }
            publishPresenceAndSmtc(_state.value.playback)
            continue
        }
        if (current.paused) continue
        val obs = mpvHost.pollObservedState()
        val pos = obs.timePosSeconds ?: (current.positionSeconds + 1.0)
        val dur = obs.durationSeconds ?: current.durationSeconds
        val stats = if (current.statsVisible && mpvHost.isInitialized) mpvHost.readStatsSummary() else current.statsSummary
        val enriched = current.copy(
            positionSeconds = pos,
            durationSeconds = dur,
            audioTracks = obs.audioTracks.ifEmpty { current.audioTracks },
            subtitleTracks = obs.subtitleTracks.ifEmpty { current.subtitleTracks },
            chapters = obs.chapters.ifEmpty { current.chapters },
            statsSummary = stats,
        )
        stepPlaybackSponsorCheck(enriched, pos)
        if (enriched.isAudioOnly) {
            musicController.tickPlayback(pos, dur)
        }
    }
}

internal fun DesktopAppController.playMusicTrackImpl(track: DesktopMusicTrack, startSeconds: Double) {
    val baseUrl = _state.value.preferences.mediaHubBaseUrl
    val url = musicApi.resolveStreamUrl(baseUrl, track)
    val queue = if (track in _state.value.musicQueue) _state.value.musicQueue else _state.value.musicQueue + track
    val mini = DesktopMiniBarTrack(
        id = track.id, title = track.title, artist = track.artist, album = track.album,
        streamUrl = url, artworkUrl = track.artworkUrl.orEmpty(), durationSec = track.durationMs / 1000.0,
        provider = track.provider.wire, videoId = if (track.provider == DesktopMusicProvider.YOUTUBE_MUSIC) track.id else null,
    )
    val miniQueue = queue.map { q ->
        DesktopMiniBarTrack(q.id, q.title, q.artist, q.album, musicApi.resolveStreamUrl(baseUrl, q), q.artworkUrl.orEmpty(), q.durationMs / 1000.0, q.provider.wire)
    }
    _state.update { it.copy(activeTrack = track, musicQueue = queue) }
    musicController.playTrack(mini, miniQueue, startSeconds)
    controllerScope.launch {
        val lyrics = musicApi.fetchLyrics(baseUrl, track.title, track.artist, track.durationMs)
        val skips = musicApi.fetchSkipSegments(baseUrl, track.id, track.provider)
        _state.update { it.copy(musicLyrics = lyrics, musicSkipSegments = skips) }
    }
}

internal fun DesktopAppController.playVideoImpl(
    title: String,
    streamUrl: String,
    startSeconds: Double,
    tokenHeader: String?,
    audioStreamIndex: Int?,
    subtitleStreamIndex: Int?,
    extraHeaders: Map<String, String>,
    playbackSpeed: Double,
    preservePitch: Boolean,
    audioLanguage: String?,
    statsForNerds: Boolean,
    sponsorSegments: List<DesktopSponsorSegment>,
    audioStreamUrl: String?,
    mediaItemId: String?,
    videoId: String?,
    qualityPreset: String,
    audioOnly: Boolean,
) {
    val cinema = _state.value.preferences.cinema
    val nextPlayback = ActivePlaybackState(
        title = title, streamUrl = streamUrl, positionSeconds = startSeconds, speed = playbackSpeed,
        isAudioOnly = audioOnly, statsVisible = statsForNerds, shaderPreset = cinema.shaderPreset,
        passthroughActive = cinema.audioPassthroughEnabled, hdrActive = !cinema.hdrToSdrToneMapping && cinema.dolbyVisionEnabled,
        selectedAudioTrackId = audioStreamIndex, selectedSubTrackId = subtitleStreamIndex, qualityPreset = qualityPreset,
        mediaItemId = mediaItemId, videoId = videoId, audioStreamUrl = audioStreamUrl, videoSponsorSegments = sponsorSegments,
    )
    _state.update { it.copy(musicSkipSegments = emptyList(), playback = nextPlayback) }
    startMpvPlayback(
        url = streamUrl, title = title, startSeconds = startSeconds, tokenHeader = tokenHeader,
        audioStreamIndex = audioStreamIndex, subtitleStreamIndex = subtitleStreamIndex, extraHeaders = extraHeaders,
        playbackSpeed = playbackSpeed, preservePitch = preservePitch, audioLanguage = audioLanguage,
        statsForNerds = statsForNerds, audioStreamUrl = audioStreamUrl, audioOnly = audioOnly,
    )
    publishPresenceAndSmtc(nextPlayback)
}

internal fun DesktopAppController.castCurrentMusicQueueImpl() {
    val server = _state.value.vault.activeServer ?: run {
        _state.update { it.copy(toast = "Configure a media server before casting") }
        return
    }
    val queue = _state.value.musicQueue.ifEmpty { listOfNotNull(_state.value.activeTrack) }
    if (queue.isEmpty()) {
        _state.update { it.copy(toast = "Music queue is empty") }
        return
    }
    val access = server.toCastServerAccess() ?: return
    cast.castItem(CastItem.MusicQueue(trackIds = queue.map { it.id }, startIndex = 0, title = "Desktop Queue"), access)
    _state.update { it.copy(toast = "Cast music queue (${queue.size} tracks)") }
}

internal fun DesktopAppController.castVideoItemImpl(itemId: String, startMs: Long) {
    val server = _state.value.vault.activeServer ?: return
    val access = server.toCastServerAccess() ?: return
    cast.castItem(CastItem.Video(itemId = itemId, startMs = startMs), access)
    _state.update { it.copy(toast = "Casting video $itemId") }
}
