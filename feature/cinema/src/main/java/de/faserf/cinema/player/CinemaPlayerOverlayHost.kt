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
    val onAdjustSubtitleOffset: (Int) -> Unit,
    val onSetAudioOffsetMs: (Int) -> Unit = {},
    val onSetSubtitleOffsetMs: (Int) -> Unit = {},
    val onSelectSecondarySubtitle: (Long?) -> Unit = {},
    val onSetSyncScope: (SyncOffsetScope) -> Unit = {},
    val onToggleDeinterlace: (Boolean) -> Unit = {},
    val onToggleStats: (Boolean) -> Unit = {},
    val onSelectQuality: (String) -> Unit = {},
    val onSleepAtEndOfMedia: () -> Unit = {},
    val onToggleScreenLock: (Boolean) -> Unit = {},
    val onSelectZoom: (Int, CinemaZoomPreset) -> Unit,
    val onSetSleepTimer: (Int?) -> Unit,
    val onJumpToChapter: (Long) -> Unit,
    val onSearchRemoteSubtitles: (String) -> Unit,
    val onDownloadRemoteSubtitle: (String) -> Unit,
    val onPlayNextEpisodeNow: () -> Unit,
    val onCancelNextEpisode: () -> Unit,
    val onPlayExternally: () -> Unit,
    val onEnterPip: () -> Unit,
    val onToggleOsd: () -> Unit,
    val onCastCurrent: () -> Unit,
    val onStartTogether: () -> Unit = {},
    val onChannelStep: (Int) -> Unit = {},
    val onImportCustomShader: () -> Unit = {},
    val onImportCustomFont: () -> Unit = {},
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
            callbacks = callbacks,
        )
    } else {
        PhonePlayerGestureOverlay(
            state = state,
            window = window,
            callbacks = callbacks,
        )
    }
}
