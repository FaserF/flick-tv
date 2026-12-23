package de.faserf.common

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lightweight process-wide snapshot bus connecting the Media Hub playback controller
 * in `:app` with the TV DreamService screensaver in `:feature:hermes-jarvis`.
 */
data class DreamNowPlayingSnapshot(
    val title: String,
    val artist: String,
    val artworkUrl: String = "",
    val lyricLine: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isPlaying: Boolean = false,
)

object NowPlayingDreamBus {
    private val _state = MutableStateFlow<DreamNowPlayingSnapshot?>(null)
    val state: StateFlow<DreamNowPlayingSnapshot?> = _state.asStateFlow()

    fun update(snapshot: DreamNowPlayingSnapshot) {
        _state.value = snapshot
    }

    fun clear() {
        _state.value = null
    }
}
