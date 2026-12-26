// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.audio.DesktopAudioLabConfig
import de.faserf.desktop.audio.MpvAudioLabBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Unified persistent Desktop music controller driving `DesktopMpvHost` audio playback,
 * dual-deck crossfade/AutoMix, 10-band EQ + 24 FX scenes (`MpvAudioLabBuilder`),
 * Media Hub outbox sync, local folder library, Karaoke lyrics options, Together rooms,
 * and 1-tap Audio ↔ Video switching.
 */
class DesktopMusicController(
    private val onPlayAudio: (DesktopMiniBarTrack, Double) -> Unit = { _, _ -> },
    private val onSetPaused: (Boolean) -> Unit = {},
    private val onSeekSec: (Double) -> Unit = {},
    private val onSetVolume: (Double) -> Unit = {},
    private val onApplyMpvProps: (Map<String, String>) -> Unit = {},
    private val onSwitchToVideo: (DesktopMiniBarTrack, Double) -> Unit = { _, _ -> },
    private val proApi: DesktopMusicProApi = DesktopMusicProApi(),
    val parityClient: DesktopMusicParityClient = DesktopMusicParityClient(),
) {
    private val _state = MutableStateFlow(DesktopMusicUiState())
    val state: StateFlow<DesktopMusicUiState> = _state.asStateFlow()
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private var sleepJob: Job? = null
    private var scrobbleBaseUrl: String = ""
    private var scrobbleToken: String = ""
    private var lastTrackScrobbleSubmittedId: String = ""
    private var lastTrackStartSec: Double = 0.0

    fun configureServer(baseUrl: String, token: String = "") {
        scrobbleBaseUrl = baseUrl.trim()
        scrobbleToken = token
    }

    fun playTrack(track: DesktopMiniBarTrack, newQueue: List<DesktopMiniBarTrack>? = null, startSec: Double = 0.0) {
        val q = if (!newQueue.isNullOrEmpty()) newQueue else {
            val cur = _state.value.queue
            if (cur.any { it.id == track.id }) cur else cur + track
        }
        val idx = q.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        _state.update {
            it.copy(
                currentTrack = track,
                queue = q,
                queueIndex = idx,
                isPlaying = true,
                positionSec = startSec.coerceAtLeast(0.0),
                durationSec = track.durationSec.coerceAtLeast(0.0),
                isCrossfading = false,
                transitionProgress = 0f,
            )
        }
        onPlayAudio(track, startSec)
        onSetVolume(_state.value.volume * 100.0)
        onApplyMpvProps(MpvAudioLabBuilder.buildMpvProperties(_state.value.audioLab))
        enqueueOutbox("play_history", track.id, JSONObject().put("title", track.title).put("artist", track.artist))
        lastTrackStartSec = startSec
        lastTrackScrobbleSubmittedId = ""
        if (scrobbleBaseUrl.isNotBlank()) {
            scope.launch {
                parityClient.submitScrobble(scrobbleBaseUrl, "/api/v1/scrobble/now-playing", track, 0.0, scrobbleToken)
            }
            parityClient.sendTogetherSync(startSec, true, track.id, track.title)
        }
    }

    fun togglePlayPause() {
        val cur = _state.value.currentTrack ?: return
        val nextPlaying = !_state.value.isPlaying
        _state.update { it.copy(isPlaying = nextPlaying) }
        onSetPaused(!nextPlaying)
        if (nextPlaying && _state.value.positionSec <= 0.0 && cur.streamUrl.isNotBlank()) {
            onPlayAudio(cur, 0.0)
        }
    }

    fun seekTo(seconds: Double) {
        val clamped = seconds.coerceAtLeast(0.0)
        _state.update { it.copy(positionSec = clamped) }
        onSeekSec(clamped)
    }

    fun setVolume(volume01: Float) {
        val v = volume01.coerceIn(0f, 1f)
        _state.update { it.copy(volume = v) }
        onSetVolume(v * 100.0)
    }

    fun next() {
        val s = _state.value
        if (s.queue.isEmpty()) return
        val nextIdx = if (s.shuffle && s.queue.size > 1) {
            (s.queue.indices - s.queueIndex).random()
        } else {
            (s.queueIndex + 1) % s.queue.size
        }
        val nextTrack = s.queue[nextIdx]
        val nextDeck = if (s.activeDeck == "A") "B" else "A"
        _state.update {
            it.copy(
                currentTrack = nextTrack,
                queueIndex = nextIdx,
                isPlaying = true,
                positionSec = 0.0,
                durationSec = nextTrack.durationSec,
                activeDeck = nextDeck,
                isCrossfading = false,
                transitionProgress = 0f,
            )
        }
        onPlayAudio(nextTrack, 0.0)
    }

    fun previous() {
        val s = _state.value
        if (s.queue.isEmpty()) return
        if (s.positionSec > 5.0) {
            seekTo(0.0)
            return
        }
        val prevIdx = (s.queueIndex - 1 + s.queue.size) % s.queue.size
        val prevTrack = s.queue[prevIdx]
        _state.update {
            it.copy(
                currentTrack = prevTrack,
                queueIndex = prevIdx,
                isPlaying = true,
                positionSec = 0.0,
                durationSec = prevTrack.durationSec,
            )
        }
        onPlayAudio(prevTrack, 0.0)
    }

    fun toggleShuffle() = _state.update { it.copy(shuffle = !it.shuffle) }

    fun cycleRepeatMode() = _state.update {
        val next = when (it.repeatMode) {
            "off" -> "all"
            "all" -> "one"
            else -> "off"
        }
        it.copy(repeatMode = next)
    }

    fun toggleLike(trackId: String = _state.value.currentTrack?.id.orEmpty()) {
        if (trackId.isBlank()) return
        val liked = _state.value.likedIds.toMutableSet()
        val nowLiked = liked.add(trackId)
        if (!nowLiked) liked.remove(trackId)
        _state.update { it.copy(likedIds = liked) }
        enqueueOutbox(if (nowLiked) "like_add" else "like_remove", trackId)
    }

    fun reorderQueue(fromIdx: Int, toIdx: Int) {
        val q = _state.value.queue.toMutableList()
        if (fromIdx !in q.indices || toIdx !in q.indices) return
        val item = q.removeAt(fromIdx)
        q.add(toIdx, item)
        val curId = _state.value.currentTrack?.id
        val newIdx = q.indexOfFirst { it.id == curId }.coerceAtLeast(0)
        _state.update { it.copy(queue = q, queueIndex = newIdx) }
        enqueueOutbox("queue_reorder", curId.orEmpty(), JSONObject().put("from", fromIdx).put("to", toIdx))
    }

    fun clearQueue() {
        val cur = _state.value.currentTrack
        _state.update { it.copy(queue = listOfNotNull(cur), queueIndex = 0) }
        enqueueOutbox("queue_clear", cur?.id.orEmpty())
    }

    /** Dual-deck crossfade / AutoMix / A-B loop / sleep-timer / scrobble tick driven from libmpv. */
    fun tickPlayback(positionSec: Double, durationSec: Double) {
        val s = _state.value
        val lab = s.audioLab
        val abStart = lab.abLoopStartSec
        val abEnd = lab.abLoopEndSec
        if (abStart != null && abEnd != null && abEnd > abStart && positionSec >= abEnd) {
            seekTo(abStart)
            return
        }
        val effectiveDur = if (durationSec > 0.0) durationSec else s.durationSec
        val cur = s.currentTrack
        // Scrobble submit when listened >= 50% or >= 240s
        if (cur != null && scrobbleBaseUrl.isNotBlank() && lastTrackScrobbleSubmittedId != cur.id) {
            val listened = (positionSec - lastTrackStartSec).coerceAtLeast(0.0)
            if (effectiveDur >= 30.0 && (listened >= effectiveDur * 0.5 || listened >= 240.0)) {
                lastTrackScrobbleSubmittedId = cur.id
                scope.launch {
                    parityClient.submitScrobble(scrobbleBaseUrl, "/api/v1/scrobble/submit", cur, listened, scrobbleToken)
                }
            }
        }
        // Sleep timer: end of current track
        if (s.sleepTimerEndOfTrack && s.isPlaying && effectiveDur > 2.0 && positionSec >= effectiveDur - 0.5) {
            _state.update { it.copy(isPlaying = false, sleepTimerEndOfTrack = false, sleepTimerRemainingSec = 0) }
            onSetPaused(true)
            onSetVolume(s.volume * 100.0)
            return
        }

        val nextTrack = s.queue.getOrNull((s.queueIndex + 1) % s.queue.size.coerceAtLeast(1))
        val sameAlbum = nextTrack != null && cur != null &&
            cur.album.isNotBlank() && cur.album == nextTrack.album
        val xfadeSec = if ((lab.gaplessEnabled && sameAlbum) || lab.crossfadeSeconds <= 0) 0 else lab.crossfadeSeconds
        val remaining = (effectiveDur - positionSec).coerceAtLeast(0.0)
        val crossfading = s.isPlaying && xfadeSec > 0 && effectiveDur > xfadeSec && remaining <= xfadeSec && s.queue.size > 1
        val progress = if (crossfading) (1.0 - remaining / xfadeSec.toDouble()).toFloat().coerceIn(0f, 1f) else 0f

        // Real equal-power dual-deck volume ramp during crossfade window
        if (crossfading) {
            val rampOut = cos(progress * PI * 0.5).toFloat()
            val rampedVol = (s.volume * rampOut.coerceAtLeast(0.08f) * 100.0).coerceIn(0.0, 100.0)
            onSetVolume(rampedVol)
        } else if (s.isCrossfading) {
            onSetVolume(s.volume * 100.0)
        }

        _state.update {
            it.copy(
                positionSec = positionSec,
                durationSec = effectiveDur,
                isCrossfading = crossfading,
                transitionProgress = progress,
            )
        }
        if (crossfading && progress >= 0.99f) {
            val targetVol = s.volume
            next()
            // Smooth incoming deck fade-in ramp over 1.2s
            scope.launch {
                val steps = 12
                for (i in 1..steps) {
                    val gain = sin((i.toFloat() / steps) * PI * 0.5).toFloat()
                    onSetVolume((targetVol * gain * 100.0).coerceIn(0.0, 100.0))
                    delay(100)
                }
                onSetVolume(targetVol * 100.0)
            }
        }
    }

    /** Real coroutine countdown for sleep timer minutes or end-of-track mode. */
    fun startSleepTimer(minutes: Int = 0, endOfTrack: Boolean = false) {
        sleepJob?.cancel()
        sleepJob = null
        if (endOfTrack) {
            _state.update { it.copy(sleepTimerEndOfTrack = true, sleepTimerRemainingSec = 0) }
            return
        }
        val totalSec = (minutes * 60).coerceAtLeast(0)
        if (totalSec == 0) {
            _state.update { it.copy(sleepTimerEndOfTrack = false, sleepTimerRemainingSec = 0) }
            onSetVolume(_state.value.volume * 100.0)
            return
        }
        _state.update { it.copy(sleepTimerEndOfTrack = false, sleepTimerRemainingSec = totalSec) }
        sleepJob = scope.launch {
            var remaining = totalSec
            while (remaining > 0) {
                delay(1_000)
                remaining -= 1
                _state.update { it.copy(sleepTimerRemainingSec = remaining) }
                if (remaining in 1..5) {
                    val fade = remaining / 5.0
                    onSetVolume(_state.value.volume * fade * 100.0)
                }
            }
            _state.update { it.copy(isPlaying = false, sleepTimerRemainingSec = 0) }
            onSetPaused(true)
            onSetVolume(_state.value.volume * 100.0)
        }
    }

    fun syncExternalPlayback(track: DesktopMiniBarTrack?, paused: Boolean, positionSec: Double, durationSec: Double) {
        _state.update {
            it.copy(
                currentTrack = track ?: it.currentTrack,
                isPlaying = !paused && (track != null || it.currentTrack != null),
                positionSec = positionSec,
                durationSec = if (durationSec > 0.0) durationSec else it.durationSec,
            )
        }
    }

    fun updateAudioLab(transform: (DesktopAudioLabConfig) -> DesktopAudioLabConfig): Map<String, String> {
        val next = transform(_state.value.audioLab)
        _state.update { it.copy(audioLab = next) }
        val props = MpvAudioLabBuilder.buildMpvProperties(next)
        onApplyMpvProps(props)
        return props
    }

    fun applyFxScene(sceneId: String): Map<String, String> =
        updateAudioLab { MpvAudioLabBuilder.applyScene(it, sceneId) }

    fun switchCurrentToVideo() {
        val track = _state.value.currentTrack ?: return
        onSwitchToVideo(track, _state.value.positionSec)
    }

    fun toggleRomanization() = _state.update { it.copy(showRomanization = !it.showRomanization) }
    fun toggleTranslation() = _state.update { it.copy(showTranslation = !it.showTranslation) }
    fun adjustLyricsOffset(deltaMs: Int) = _state.update { it.copy(lyricsOffsetMs = (it.lyricsOffsetMs + deltaMs).coerceIn(-10_000, 10_000)) }
    fun setSongMeaning(meaning: String) = _state.update { it.copy(songMeaning = meaning) }
    fun setLyricsTranslations(lines: List<String>) = _state.update { it.copy(lyricsTranslations = lines) }
    fun setRelatedCredits(related: DesktopRelatedCredits) = _state.update { it.copy(relatedCredits = related) }
    fun selectMood(mood: String) = _state.update { it.copy(selectedMood = mood) }

    fun joinOrCreateTogetherRoom(
        code: String,
        displayName: String = "Desktop",
        baseUrl: String = scrobbleBaseUrl,
        token: String = scrobbleToken,
    ) {
        val clean = code.trim().uppercase().ifBlank { UUID.randomUUID().toString().take(8).uppercase() }
        val connected = parityClient.connectTogetherRoom(
            baseUrl = baseUrl,
            roomId = clean,
            token = token,
            onRoomSync = { peers, _ ->
                _state.update { s ->
                    s.copy(togetherPeers = (peers + displayName).distinct(), togetherStatus = "Synced (${peers.size} peer(s))")
                }
            },
            onStatus = { status ->
                _state.update { s -> s.copy(togetherStatus = status) }
            },
        )
        _state.update {
            it.copy(
                togetherRoomCode = if (connected) clean else "",
                togetherPeers = if (connected) listOf(displayName) else emptyList(),
                togetherStatus = if (connected) "Connecting to $clean…" else "Configure Media Hub URL to connect Listen Together",
            )
        }
    }

    fun leaveTogetherRoom() {
        parityClient.disconnectTogetherRoom()
        _state.update { it.copy(togetherRoomCode = "", togetherPeers = emptyList(), togetherStatus = "") }
    }

    /** Scans a local audio directory (mp3/flac/ogg/wav/m4a/opus) into Desktop Library. */
    fun scanLocalFolder(folderPath: Path): List<DesktopMiniBarTrack> {
        if (!Files.isDirectory(folderPath)) return emptyList()
        val exts = setOf("mp3", "flac", "ogg", "wav", "m4a", "opus")
        val found = runCatching {
            Files.walk(folderPath, 3).use { stream ->
                stream.filter { Files.isRegularFile(it) }
                    .filter { p -> p.fileName.toString().substringAfterLast('.', "").lowercase() in exts }
                    .limit(200)
                    .map { p ->
                        val baseName = p.fileName.toString().substringBeforeLast('.')
                        val parts = baseName.split(" - ", limit = 2)
                        val artist = if (parts.size == 2) parts[0].trim() else p.parent?.fileName?.toString().orEmpty().ifBlank { "Local" }
                        val title = if (parts.size == 2) parts[1].trim() else baseName
                        DesktopMiniBarTrack(
                            id = "local:${p.toAbsolutePath()}",
                            title = title,
                            artist = artist,
                            album = p.parent?.fileName?.toString().orEmpty(),
                            streamUrl = p.toUri().toString(),
                            provider = "local",
                        )
                    }.toList()
            }
        }.getOrDefault(emptyList())
        _state.update {
            it.copy(
                localFolders = (it.localFolders + folderPath.toAbsolutePath().toString()).distinct(),
                localTracks = (it.localTracks + found).distinctBy { t -> t.id },
            )
        }
        return found
    }

    /** Pushes queued likes/queue/history mutations to Media Hub `/api/v1/sync/outbox`. */
    suspend fun flushOutbox(baseUrl: String, token: String = ""): Int {
        val pending = _state.value.pendingOutbox
        if (pending.isEmpty() || baseUrl.isBlank()) return 0
        val arr = JSONArray().apply { pending.forEach { put(it.toJson()) } }
        val accepted = proApi.pushOutboxBatch(baseUrl, arr, token).toSet()
        if (accepted.isNotEmpty()) {
            _state.update { s -> s.copy(pendingOutbox = s.pendingOutbox.filterNot { it.id in accepted }) }
        }
        return accepted.size
    }

    suspend fun refreshStats(baseUrl: String, rangeKey: String = "30d", token: String = "") {
        if (baseUrl.isBlank()) return
        runCatching { proApi.fetchStats(baseUrl, rangeKey, token) }.onSuccess { j ->
            val topArtists = mutableListOf<Pair<String, Int>>()
            j.optJSONArray("top_artists")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    topArtists += o.optString("name", "Artist") to o.optInt("plays", 0)
                }
            }
            val topTracks = mutableListOf<Pair<String, Int>>()
            j.optJSONArray("top_tracks")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    topTracks += o.optString("title", "Track") to o.optInt("plays", 0)
                }
            }
            _state.update {
                it.copy(
                    statsSummary = DesktopMusicStatsSummary(
                        rangeKey = rangeKey,
                        totalMinutes = j.optInt("total_minutes", 0),
                        totalPlays = j.optInt("total_plays", 0),
                        topArtists = topArtists,
                        topTracks = topTracks,
                    ),
                )
            }
        }
    }

    private fun enqueueOutbox(opType: String, trackId: String, payload: JSONObject = JSONObject()) {
        _state.update { s ->
            s.copy(pendingOutbox = (s.pendingOutbox + DesktopMusicOutboxOp(opType = opType, trackId = trackId, payload = payload)).takeLast(200))
        }
    }

    fun setImmersiveOpen(open: Boolean) { _state.update { it.copy(immersiveOpen = open) } }
    fun setAudioLabOpen(open: Boolean) { _state.update { it.copy(audioLabOpen = open) } }
    fun setShortcutsOpen(open: Boolean) { _state.update { it.copy(shortcutsOpen = open) } }
    fun setStatsModalOpen(open: Boolean) { _state.update { it.copy(statsModalOpen = open) } }
}
