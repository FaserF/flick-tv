package de.faserf.cinema.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cinema.R

/**
 * 10-ft D-Pad player OSD with focusable timeline & chapter tick markers, cropped Trickplay
 * preview, interactive Skip Intro/Credits, Next Episode countdown, and full quick settings drawer.
 */
@Composable
fun TvPlayerOsdOverlay(
    state: CinemaPlayerUiState,
    callbacks: CinemaPlayerCallbacks,
) {
    var showDrawer by remember { mutableStateOf(false) }
    val playFocusRequester = remember { FocusRequester() }

    LaunchedEffect(state.isOsdVisible, showDrawer) {
        if (state.isOsdVisible && !showDrawer && !state.isInPip) {
            runCatching { playFocusRequester.requestFocus() }
        }
    }

    Box(modifier = Modifier.fillMaxSize().clickable { callbacks.onToggleOsd() }) {
        if (state.isLoading || state.isBuffering || state.isDisplaySwitching) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center), color = Color.White)
        }

        state.error?.let { msg ->
            Surface(
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                shape = RoundedCornerShape(16.dp),
                color = Color(0xDD1A1111),
            ) {
                Text(msg, color = Color(0xFFFFB4AB), modifier = Modifier.padding(20.dp), fontSize = 16.sp)
            }
        }

        if (state.statsVisible && !state.isInPip) {
            CinemaStatsOverlay(
                stats = state.playbackStats,
                engineLabel = state.activeEngineLabel,
                modifier = Modifier.align(Alignment.TopStart).padding(start = 32.dp, top = 84.dp),
            )
        }

        state.activeSkip?.let { prompt ->
            Row(
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 36.dp, bottom = 152.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = callbacks.onExecuteSkip,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xEEFFFFFF), contentColor = Color.Black),
                ) {
                    val suffix = prompt.autoSkipRemainingSeconds?.let { " (${it}s)" }.orEmpty()
                    Text("${prompt.label}$suffix", fontWeight = FontWeight.SemiBold)
                }
                Button(onClick = callbacks.onDismissSkip, colors = ButtonDefaults.buttonColors(containerColor = Color(0xAA222222))) {
                    Text(stringResource(R.string.cinema_dismiss), color = Color.White)
                }
            }
        }

        state.nextEpisodePrompt?.takeIf { !state.isInPip }?.let { nextPrompt ->
            NextEpisodeBanner(
                prompt = nextPrompt,
                onPlayNow = callbacks.onPlayNextEpisodeNow,
                onCancel = callbacks.onCancelNextEpisode,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 36.dp, bottom = 152.dp),
            )
        }

        AnimatedVisibility(visible = state.isOsdVisible && !state.isInPip, enter = fadeIn(), exit = fadeOut()) {
            Box(
                modifier = Modifier.fillMaxSize().background(
                    Brush.verticalGradient(listOf(Color(0xBB000000), Color.Transparent, Color(0xDD000000))),
                ),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(state.title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (state.fileInfoSummary.isNotBlank()) {
                            Text(state.fileInfoSummary, color = Color(0xCCFFFFFF), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IconButton(onClick = callbacks.onStartTogether) { Icon(Icons.Rounded.Groups, "Together Mode", tint = Color(0xFF7DD3FC)) }
                    IconButton(onClick = callbacks.onCastCurrent) { Icon(Icons.Rounded.Cast, "Cast / Handoff", tint = Color.White) }
                    IconButton(onClick = { showDrawer = !showDrawer }) { Icon(Icons.Rounded.Tune, "Settings", tint = Color.White) }
                    IconButton(onClick = callbacks.onClose) { Icon(Icons.Rounded.Close, "Close", tint = Color.White) }
                }

                Column(
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 32.dp, vertical = 24.dp),
                ) {
                    state.scrubPreviewMs?.let { previewMs ->
                        TrickplayPreviewCard(
                            previewMs = previewMs,
                            state = state,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }

                    if (!state.isLive && state.durationMs > 0L) {
                        CinemaChapterSeekBar(
                            positionMs = state.positionMs,
                            durationMs = state.durationMs,
                            chapters = state.chapters,
                            onSeekByMs = callbacks.onSeekByMs,
                            onScrubPreviewMs = callbacks.onScrubPreviewMs,
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(CinemaPlayerStateLogic.formatTimeMs(state.positionMs), color = Color.White, fontSize = 13.sp)
                            val endsAt = CinemaTrackAndSyncHelper.formatEndsAtTime(System.currentTimeMillis(), state.positionMs, state.durationMs, state.speed)
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                endsAt?.let { Text("${stringResource(R.string.cinema_ends_at, it)}", color = Color(0xFFBFDBFE), fontSize = 13.sp) }
                                if (state.sleepAtEndOfMedia) Text(stringResource(R.string.cinema_sleep_end_of_media), color = Color(0xFF90CAF9), fontSize = 13.sp)
                                state.sleepTimerRemainingMin?.let { Text("Sleep in ${it}m", color = Color(0xFF90CAF9), fontSize = 13.sp) }
                            }
                            Text(CinemaPlayerStateLogic.formatTimeMs(state.durationMs), color = Color(0xCCFFFFFF), fontSize = 13.sp)
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { callbacks.onSeekByMs(-10_000L) }) {
                            Icon(Icons.Rounded.FastRewind, "Rewind 10s", tint = Color.White, modifier = Modifier.size(34.dp))
                        }
                        Spacer(Modifier.width(18.dp))
                        IconButton(
                            onClick = callbacks.onTogglePlayPause,
                            modifier = Modifier.focusRequester(playFocusRequester),
                        ) {
                            Icon(
                                if (state.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                "Play/Pause",
                                tint = Color.White,
                                modifier = Modifier.size(46.dp),
                            )
                        }
                        Spacer(Modifier.width(18.dp))
                        IconButton(onClick = { callbacks.onSeekByMs(30_000L) }) {
                            Icon(Icons.Rounded.FastForward, "Forward 30s", tint = Color.White, modifier = Modifier.size(34.dp))
                        }
                    }
                }
            }
        }

        if (showDrawer && !state.isInPip) {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                    CinemaPlayerSettingsDrawer(
                        state = state,
                        callbacks = callbacks,
                        onDismiss = { showDrawer = false },
                    )
                }
            }
        }
    }
}
