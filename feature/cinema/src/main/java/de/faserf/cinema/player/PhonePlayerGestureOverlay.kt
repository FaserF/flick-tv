package de.faserf.cinema.player

import de.faserf.cinema.R
import androidx.compose.ui.res.stringResource
import android.content.Context
import android.media.AudioManager
import android.view.Window
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

/**
 * Touch gesture overlay for Smartphone/Tablet builds (skipped on TV-only builds):
 * vertical brightness (left) & volume (right) swipes, horizontal Trickplay scrub,
 * double-tap ±10s seek, pinch-to-zoom (`50–200%`), aspect preset toggle, and PiP button.
 */
@Composable
fun PhonePlayerGestureOverlay(
    state: CinemaPlayerUiState,
    window: Window,
    onTogglePlayPause: () -> Unit,
    onSeekByMs: (Long) -> Unit,
    onSeekToMs: (Long) -> Unit,
    onScrubPreviewMs: (Long?) -> Unit,
    onZoomChange: (Int) -> Unit,
    onPresetChange: (CinemaZoomPreset) -> Unit,
    onEnterPip: () -> Unit,
    onDismissSkip: () -> Unit,
    onExecuteSkip: () -> Unit,
    onToggleOsd: () -> Unit,
    onCastCurrent: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    var gestureBanner by remember { mutableStateOf<String?>(null) }
    var brightness by remember { mutableFloatStateOf(window.attributes.screenBrightness.takeIf { it >= 0f } ?: 0.5f) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onToggleOsd() },
                    onDoubleTap = { offset ->
                        val forward = offset.x > size.width / 2f
                        onSeekByMs(if (forward) 10_000L else -10_000L)
                        gestureBanner = if (forward) "+10s" else "-10s"
                    },
                )
            }
            .pointerInput(state.zoomPercent) {
                detectTransformGestures { _, _, zoom, _ ->
                    if (zoom != 1f) {
                        val next = CinemaPlayerStateLogic.clampZoomPercent((state.zoomPercent * zoom).toInt())
                        onZoomChange(next)
                        gestureBanner = "Zoom $next%"
                    }
                }
            }
            .pointerInput(state.durationMs, state.positionMs) {
                var scrubMs = state.positionMs
                detectHorizontalDragGestures(
                    onDragStart = { scrubMs = state.positionMs },
                    onHorizontalDrag = { _, dragAmount ->
                        if (!state.isLive && state.durationMs > 0L) {
                            scrubMs = (scrubMs + (dragAmount * 120f).toLong()).coerceIn(0L, state.durationMs)
                            onScrubPreviewMs(scrubMs)
                            gestureBanner = CinemaPlayerStateLogic.formatTimeMs(scrubMs)
                        }
                    },
                    onDragEnd = {
                        onSeekToMs(scrubMs)
                        onScrubPreviewMs(null)
                        gestureBanner = null
                    },
                    onDragCancel = {
                        onScrubPreviewMs(null)
                        gestureBanner = null
                    },
                )
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onVerticalDrag = { change, dragAmount ->
                        val delta = -dragAmount / size.height.coerceAtLeast(1)
                        if (change.position.x < size.width / 2f) {
                            brightness = (brightness + delta).coerceIn(0.05f, 1.0f)
                            window.attributes = window.attributes.apply { screenBrightness = brightness }
                            gestureBanner = "Brightness ${(brightness * 100).toInt()}%"
                        } else {
                            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                            val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                            val target = (cur + (delta * maxVol * 1.5f)).toInt().coerceIn(0, maxVol)
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                            gestureBanner = "Volume ${(target * 100) / maxVol}%"
                        }
                    },
                    onDragEnd = { gestureBanner = null },
                )
            },
    ) {
        gestureBanner?.let { label ->
            Surface(
                modifier = Modifier.align(Alignment.Center),
                shape = RoundedCornerShape(14.dp),
                color = Color(0xBB000000),
            ) {
                Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    state.trickplayUrl?.let { url ->
                        AsyncImage(model = url, contentDescription = null, modifier = Modifier.size(144.dp, 81.dp))
                        Spacer(Modifier.height(6.dp))
                    }
                    Text(label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
        }

        state.activeSkip?.let { prompt ->
            Row(
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 96.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = onExecuteSkip) { Text(prompt.label) }
                Button(onClick = onDismissSkip) { Text(stringResource(R.string.cinema_dismiss)) }
            }
        }

        if (state.isOsdVisible && !state.isInPip) {
            Row(
                modifier = Modifier.fillMaxWidth().background(Color(0x88000000)).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Close", tint = Color.White) }
                Text(state.title, color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1)
                IconButton(onClick = onCastCurrent) { Icon(Icons.Rounded.Cast, "Cast", tint = Color.White) }
                IconButton(onClick = onEnterPip) { Icon(Icons.Rounded.PictureInPictureAlt, "PiP", tint = Color.White) }
            }

            Column(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x99000000)).padding(14.dp),
            ) {
                if (!state.isLive && state.durationMs > 0L) {
                    Slider(
                        value = state.progressFraction,
                        onValueChange = { onScrubPreviewMs((it * state.durationMs).toLong()) },
                        onValueChangeFinished = {
                            state.scrubPreviewMs?.let(onSeekToMs)
                            onScrubPreviewMs(null)
                        },
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(CinemaPlayerStateLogic.formatTimeMs(state.positionMs), color = Color.White, fontSize = 12.sp)
                    IconButton(onClick = onTogglePlayPause) {
                        Icon(if (state.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, "Play/Pause", tint = Color.White, modifier = Modifier.size(34.dp))
                    }
                    Text(
                        state.zoomPreset.label,
                        color = Color(0xFF90CAF9),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 8.dp).pointerInput(state.zoomPreset) {
                            detectTapGestures {
                                val nextIdx = (state.zoomPreset.ordinal + 1) % CinemaZoomPreset.entries.size
                                onPresetChange(CinemaZoomPreset.entries[nextIdx])
                            }
                        },
                    )
                }
            }
        }
    }
}
