package de.faserf.desktop.state

import de.faserf.desktop.audio.DesktopAudioLabConfig
import de.faserf.desktop.audio.MpvAudioLabBuilder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DesktopMiniBarTrack(
    val id: String,
    val title: String,
    val artist: String,
    val streamUrl: String = "",
    val artworkUrl: String = "",
    val durationSec: Double = 0.0,
    val provider: String = "media_hub",
)

data class DesktopMusicUiState(
    val currentTrack: DesktopMiniBarTrack? = null,
    val queue: List<DesktopMiniBarTrack> = emptyList(),
    val queueIndex: Int = 0,
    val isPlaying: Boolean = false,
    val positionSec: Double = 0.0,
    val volume: Float = 0.85f,
    val shuffle: Boolean = false,
    val repeatMode: String = "off",
    val likedIds: Set<String> = emptySet(),
    val immersiveOpen: Boolean = false,
    val audioLabOpen: Boolean = false,
    val shortcutsOpen: Boolean = false,
    val audioLab: DesktopAudioLabConfig = DesktopAudioLabConfig(),
    val songMeaning: String = "",
)

/**
 * Decoupled persistent Desktop music state allowing playback across all panels
 * via `DesktopMusicMiniBar` without hijacking into Cinema fullscreen video overlay.
 */
class DesktopMusicController {
    private val _state = MutableStateFlow(DesktopMusicUiState())
    val state: StateFlow<DesktopMusicUiState> = _state.asStateFlow()

    fun playTrack(track: DesktopMiniBarTrack, newQueue: List<DesktopMiniBarTrack>? = null) {
        val q = if (!newQueue.isNullOrEmpty()) newQueue else {
            val cur = _state.value.queue
            if (cur.any { it.id == track.id }) cur else cur + track
        }
        val idx = q.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        _state.value = _state.value.copy(currentTrack = track, queue = q, queueIndex = idx, isPlaying = true, positionSec = 0.0)
    }

    fun togglePlayPause() {
        if (_state.value.currentTrack == null) return
        _state.value = _state.value.copy(isPlaying = !_state.value.isPlaying)
    }

    fun next() {
        val s = _state.value
        if (s.queue.isEmpty()) return
        val nextIdx = (s.queueIndex + 1) % s.queue.size
        _state.value = s.copy(currentTrack = s.queue[nextIdx], queueIndex = nextIdx, isPlaying = true, positionSec = 0.0)
    }

    fun previous() {
        val s = _state.value
        if (s.queue.isEmpty()) return
        val prevIdx = (s.queueIndex - 1 + s.queue.size) % s.queue.size
        _state.value = s.copy(currentTrack = s.queue[prevIdx], queueIndex = prevIdx, isPlaying = true, positionSec = 0.0)
    }

    fun toggleLike(trackId: String = _state.value.currentTrack?.id.orEmpty()) {
        if (trackId.isBlank()) return
        val liked = _state.value.likedIds.toMutableSet()
        if (!liked.add(trackId)) liked.remove(trackId)
        _state.value = _state.value.copy(likedIds = liked)
    }

    fun reorderQueue(fromIdx: Int, toIdx: Int) {
        val q = _state.value.queue.toMutableList()
        if (fromIdx !in q.indices || toIdx !in q.indices) return
        val item = q.removeAt(fromIdx)
        q.add(toIdx, item)
        _state.value = _state.value.copy(queue = q)
    }

    fun clearQueue() {
        val cur = _state.value.currentTrack
        _state.value = _state.value.copy(queue = listOfNotNull(cur), queueIndex = 0)
    }

    fun updateAudioLab(transform: (DesktopAudioLabConfig) -> DesktopAudioLabConfig): Map<String, String> {
        val next = transform(_state.value.audioLab)
        _state.value = _state.value.copy(audioLab = next)
        return MpvAudioLabBuilder.buildMpvProperties(next)
    }

    fun setImmersiveOpen(open: Boolean) { _state.value = _state.value.copy(immersiveOpen = open) }
    fun setAudioLabOpen(open: Boolean) { _state.value = _state.value.copy(audioLabOpen = open) }
    fun setShortcutsOpen(open: Boolean) { _state.value = _state.value.copy(shortcutsOpen = open) }
}
