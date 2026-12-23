package de.faserf.cinema.player

import android.view.Window
import androidx.compose.runtime.Composable
import de.faserf.cinemaproto.settings.ShaderPreset

/** Action callbacks bridging [CinemaPlayerActivity] and its TV/Phone overlay composables. */
data class CinemaPlayerCallbacks(
    val onTogglePlayPause: () -> Unit,
    val onSeekByMs: (Long) -> Unit,
    val onSeekToMs: (Long) -> Unit,
    val onScrubPreviewMs: (Long?) -> Unit,
    val onDismissSkip: () -> Unit,
    val onExecuteSkip: () -> Unit,
    val onSelectAudio: (Long) -> Unit,
    val onSelectSubtitle: (Long?) -> Unit,
    val onSelectSpeed: (Double) -> Unit,
    val onSelectShader: (ShaderPreset) -> Unit,
    val onToggleAmbientGlow: () -> Unit,
    val onAdjustAudioOffset: (Int) -> Unit,
    val onSelectZoom: (Int, CinemaZoomPreset) -> Unit,
    val onSetSleepTimer: (Int?) -> Unit,
    val onEnterPip: () -> Unit,
    val onToggleOsd: () -> Unit,
    val onCastCurrent: () -> Unit,
    val onClose: () -> Unit,
)

@Composable
internal fun CinemaPlayerOverlayHost(
    isTvMode: Boolean,
    state: CinemaPlayerUiState,
    window: Window,
    callbacks: CinemaPlayerCallbacks,
) {
    if (isTvMode) {
        TvPlayerOsdOverlay(
            state = state,
            onTogglePlayPause = callbacks.onTogglePlayPause,
            onSeekByMs = callbacks.onSeekByMs,
            onSeekToMs = callbacks.onSeekToMs,
            onScrubPreviewMs = callbacks.onScrubPreviewMs,
            onDismissSkip = callbacks.onDismissSkip,
            onExecuteSkip = callbacks.onExecuteSkip,
            onSelectAudio = callbacks.onSelectAudio,
            onSelectSubtitle = callbacks.onSelectSubtitle,
            onSelectSpeed = callbacks.onSelectSpeed,
            onSelectShader = callbacks.onSelectShader,
            onToggleAmbientGlow = callbacks.onToggleAmbientGlow,
            onAdjustAudioOffset = callbacks.onAdjustAudioOffset,
            onSelectZoom = callbacks.onSelectZoom,
            onSetSleepTimer = callbacks.onSetSleepTimer,
            onToggleOsd = callbacks.onToggleOsd,
            onCastCurrent = callbacks.onCastCurrent,
            onClose = callbacks.onClose,
        )
    } else {
        PhonePlayerGestureOverlay(
            state = state,
            window = window,
            onTogglePlayPause = callbacks.onTogglePlayPause,
            onSeekByMs = callbacks.onSeekByMs,
            onSeekToMs = callbacks.onSeekToMs,
            onScrubPreviewMs = callbacks.onScrubPreviewMs,
            onZoomChange = { pct -> callbacks.onSelectZoom(pct, state.zoomPreset) },
            onPresetChange = { preset -> callbacks.onSelectZoom(state.zoomPercent, preset) },
            onEnterPip = callbacks.onEnterPip,
            onDismissSkip = callbacks.onDismissSkip,
            onExecuteSkip = callbacks.onExecuteSkip,
            onToggleOsd = callbacks.onToggleOsd,
            onCastCurrent = callbacks.onCastCurrent,
            onClose = callbacks.onClose,
        )
    }
}
