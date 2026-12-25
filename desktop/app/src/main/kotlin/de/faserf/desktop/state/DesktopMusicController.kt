// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.audio.DesktopAudioLabConfig
import de.faserf.desktop.audio.MpvAudioLabBuilder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

data class DesktopMiniBarTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val streamUrl: String = "",
    val artworkUrl: String = "",
    val durationSec: Double = 0.0,
    val provider: String = "media_hub",
    val videoId: String? = null,
)

data class DesktopMusicOutboxOp(
    val id: String = UUID.randomUUID().toString(),
    val opType: String,
    val trackId: String,
    val payload: JSONObject = JSONObject(),
    val createdAtMs: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("op_type", opType)
        .put("track_id", trackId)
        .put("payload", payload)
        .put("created_at_ms", createdAtMs)
}

data class DesktopMusicStatsSummary(
    val rangeKey: String = "30d",
    val totalMinutes: Int = 0,
    val totalPlays: Int = 0,
    val topArtists: List<Pair<String, Int>> = emptyList(),
    val topTracks: List<Pair<String, Int>> = emptyList(),
)

data class DesktopRadioStation(
    val id: String,
    val name: String,
    val genre: String,
    val streamUrl: String,
)

data class DesktopMusicUiState(
    val currentTrack: DesktopMiniBarTrack? = null,
    val queue: List<DesktopMiniBarTrack> = emptyList(),
    val queueIndex: Int = 0,
    val isPlaying: Boolean = false,
    val positionSec: Double = 0.0,
    val durationSec: Double = 0.0,
    val volume: Float = 0.85f,
    val shuffle: Boolean = false,
    val repeatMode: String = "off",
    val likedIds: Set<String> = emptySet(),
    val activeDeck: String = "A",
    val isCrossfading: Boolean = false,
    val transitionProgress: Float = 0f,
    val immersiveOpen: Boolean = false,
    val audioLabOpen: Boolean = false,
    val shortcutsOpen: Boolean = false,
    val statsModalOpen: Boolean = false,
    val audioLab: DesktopAudioLabConfig = DesktopAudioLabConfig(),
    val showRomanization: Boolean = false,
    val showTranslation: Boolean = false,
    val lyricsOffsetMs: Int = 0,
    val songMeaning: String = "",
    val selectedMood: String = "Focus",
    val localFolders: List<String> = emptyList(),
    val localTracks: List<DesktopMiniBarTrack> = emptyList(),
    val radioStations: List<DesktopRadioStation> = DEFAULT_RADIO_STATIONS,
    val togetherRoomCode: String = "",
    val togetherPeers: List<String> = emptyList(),
    val statsSummary: DesktopMusicStatsSummary = DesktopMusicStatsSummary(),
    val pendingOutbox: List<DesktopMusicOutboxOp> = emptyList(),
) {
    companion object {
        val AI_MOODS = listOf("Focus", "Chill", "Workout", "Late Night", "Party", "Acoustic")
        val DEFAULT_RADIO_STATIONS = listOf(
            DesktopRadioStation("lofi_beats", "Lo-Fi Study Beats", "Lo-Fi / Chill", "https://streams.ilovemusic.de/iloveradio17.mp3"),
            DesktopRadioStation("synthwave", "Nightdrive Synthwave", "Electronic", "https://streams.ilovemusic.de/iloveradio21.mp3"),
            DesktopRadioStation("deep_focus", "Ambient Deep Focus", "Ambient", "https://streams.ilovemusic.de/iloveradio10.mp3"),
            DesktopRadioStation("deutsch_pop", "Top Hits Radio", "Pop", "https://streams.ilovemusic.de/iloveradio1.mp3"),
        )
    }
}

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
) {
    private val _state = MutableStateFlow(DesktopMusicUiState())
    val state: StateFlow<DesktopMusicUiState> = _state.asStateFlow()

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
        onApplyMpvProps(MpvAudioLabBuilder.buildMpvProperties(_state.value.audioLab))
        enqueueOutbox("play_history", track.id, JSONObject().put("title", track.title).put("artist", track.artist))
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

    /** Dual-deck crossfade / AutoMix / A-B loop tick driven from the live libmpv playback loop. */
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
        val nextTrack = s.queue.getOrNull((s.queueIndex + 1) % s.queue.size.coerceAtLeast(1))
        val sameAlbum = nextTrack != null && s.currentTrack != null &&
            s.currentTrack.album.isNotBlank() && s.currentTrack.album == nextTrack.album
        val xfadeSec = if ((lab.gaplessEnabled && sameAlbum) || lab.crossfadeSeconds <= 0) 0 else lab.crossfadeSeconds
        val remaining = (effectiveDur - positionSec).coerceAtLeast(0.0)
        val crossfading = s.isPlaying && xfadeSec > 0 && effectiveDur > xfadeSec && remaining <= xfadeSec && s.queue.size > 1
        val progress = if (crossfading) (1.0 - remaining / xfadeSec.toDouble()).toFloat().coerceIn(0f, 1f) else 0f

        _state.update {
            it.copy(
                positionSec = positionSec,
                durationSec = effectiveDur,
                isCrossfading = crossfading,
                transitionProgress = progress,
            )
        }
        if (crossfading && progress >= 0.96f) {
            next()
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
    fun selectMood(mood: String) = _state.update { it.copy(selectedMood = mood) }

    fun joinOrCreateTogetherRoom(code: String, displayName: String = "Desktop") {
        val clean = code.trim().uppercase().ifBlank { "ROOM-${(1000..9999).random()}" }
        _state.update {
            val peers = (it.togetherPeers + displayName).distinct()
            it.copy(togetherRoomCode = clean, togetherPeers = peers)
        }
    }

    fun leaveTogetherRoom() = _state.update { it.copy(togetherRoomCode = "", togetherPeers = emptyList()) }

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
