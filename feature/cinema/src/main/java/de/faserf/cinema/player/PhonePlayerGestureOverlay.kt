package de.faserf.cinema.player

import android.content.Context
import android.media.AudioManager
import android.view.Window
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Tune
import de.faserf.designsystem.player.ProSkipSegmentButton
import de.faserf.designsystem.player.ProSplitTrackSheet
import de.faserf.designsystem.player.ProTrackOption
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cinema.R

/**
 * Touch gesture overlay for Smartphone/Tablet builds:
 * vertical brightness (left) & volume (right) swipes (gated by [CinemaPlayerUiState.touchGesturesEnabled]),
 * horizontal Trickplay sprite-cropped scrub, double-tap ±10s seek (gated by [CinemaPlayerUiState.doubleTapSeekEnabled]),
 * pinch-to-zoom (`50–200%`), chapter markers, Next Episode countdown, and full bottom sheet.
 */
@Composable
fun PhonePlayerGestureOverlay(
    state: CinemaPlayerUiState,
    window: Window,
    callbacks: CinemaPlayerCallbacks,
) {
    val context = LocalContext.current
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    var gestureBanner by remember { mutableStateOf<String?>(null) }
    var showSheet by remember { mutableStateOf(false) }
    var showSplitTracks by remember { mutableStateOf(false) }
    var speedBoostActive by remember { mutableStateOf(false) }
    var priorSpeed by remember { mutableStateOf(state.speed) }
    var brightness by remember { mutableFloatStateOf(window.attributes.screenBrightness.takeIf { it >= 0f } ?: 0.5f) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(state.doubleTapSeekEnabled, state.screenLocked) {
                detectTapGestures(
                    onTap = { if (!state.screenLocked) callbacks.onToggleOsd() },
                    onDoubleTap = { offset ->
                        if (state.screenLocked || !state.doubleTapSeekEnabled) return@detectTapGestures
                        val forward = offset.x > size.width / 2f
                        callbacks.onSeekByMs(if (forward) 10_000L else -10_000L)
                        gestureBanner = if (forward) "+10s" else "-10s"
                    },
                    onLongPress = {
                        if (state.screenLocked || state.isLive) return@detectTapGestures
                        priorSpeed = state.speed
                        speedBoostActive = true
                        callbacks.onSelectSpeed(2.0)
                        gestureBanner = "2.0x Speed"
                    },
                    onPress = {
                        tryAwaitRelease()
                        if (speedBoostActive) {
                            speedBoostActive = false
                            callbacks.onSelectSpeed(priorSpeed)
                            gestureBanner = null
                        }
                    },
                )
            }
            .pointerInput(state.screenLocked) {
                if (state.screenLocked) return@pointerInput
                awaitPointerEventScope {
                    var twoFingerActive = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed == 2) {
                            twoFingerActive = true
                        } else if (pressed == 0 && twoFingerActive) {
                            twoFingerActive = false
                            callbacks.onTogglePlayPause()
                        }
                    }
                }
            }
            .pointerInput(state.zoomPercent, state.touchGesturesEnabled, state.screenLocked) {
                if (state.screenLocked || !state.touchGesturesEnabled) return@pointerInput
                detectTransformGestures { _, _, zoom, _ ->
                    if (zoom != 1f) {
                        val next = CinemaPlayerStateLogic.clampZoomPercent((state.zoomPercent * zoom).toInt())
                        callbacks.onSelectZoom(next, state.zoomPreset)
                        gestureBanner = "Zoom $next%"
                    }
                }
            }
            .pointerInput(state.durationMs, state.positionMs, state.touchGesturesEnabled, state.screenLocked) {
                if (state.screenLocked || !state.touchGesturesEnabled) return@pointerInput
                var scrubMs = state.positionMs
                detectHorizontalDragGestures(
                    onDragStart = { scrubMs = state.positionMs },
                    onHorizontalDrag = { _, dragAmount ->
                        if (!state.isLive && state.durationMs > 0L) {
                            scrubMs = (scrubMs + (dragAmount * 120f).toLong()).coerceIn(0L, state.durationMs)
                            callbacks.onScrubPreviewMs(scrubMs)
                            gestureBanner = CinemaPlayerStateLogic.formatTimeMs(scrubMs)
                        }
                    },
                    onDragEnd = {
                        callbacks.onSeekToMs(scrubMs)
                        callbacks.onScrubPreviewMs(null)
                        gestureBanner = null
                    },
                    onDragCancel = {
                        callbacks.onScrubPreviewMs(null)
                        gestureBanner = null
                    },
                )
            }
            .pointerInput(state.touchGesturesEnabled, state.screenLocked) {
                if (state.screenLocked || !state.touchGesturesEnabled) return@pointerInput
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
                color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.80f),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val crop = state.trickplayCrop
                    val bifFrame = state.bifFrame
                    if (crop != null) {
                        TrickplayTilePreview(
                            crop = crop,
                            authHeaders = state.trickplayAuthHeaders,
                            modifier = Modifier.size(144.dp, 81.dp),
                        )
                        Spacer(Modifier.height(6.dp))
                    } else if (bifFrame != null) {
                        EmbyBifFramePreview(
                            frame = bifFrame,
                            modifier = Modifier.size(144.dp, 81.dp),
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    Text(label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
        }

        state.activeSkip?.let { prompt ->
            ProSkipSegmentButton(
                label = prompt.label,
                autoSkipSeconds = prompt.autoSkipRemainingSeconds,
                onSkip = callbacks.onExecuteSkip,
                onDismiss = callbacks.onDismissSkip,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 104.dp),
            )
        }

        state.nextEpisodePrompt?.takeIf { !state.isInPip }?.let { nextPrompt ->
            NextEpisodeBanner(
                prompt = nextPrompt,
                onPlayNow = callbacks.onPlayNextEpisodeNow,
                onCancel = callbacks.onCancelNextEpisode,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 104.dp),
            )
        }

        if (state.screenLocked && !state.isInPip) {
            Surface(
                onClick = { callbacks.onToggleScreenLock(false) },
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp),
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.80f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.LockOpen, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.cinema_screen_locked), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        if (state.statsVisible && !state.isInPip) {
            CinemaStatsOverlay(
                stats = state.playbackStats,
                engineLabel = state.activeEngineLabel,
                modifier = Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 64.dp),
            )
        }

        if (state.isOsdVisible && !state.isInPip) {
            Row(
                modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.53f)).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = callbacks.onClose) { Icon(Icons.Rounded.Close, "Close", tint = Color.White) }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(state.title, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    state.episodeContinuity?.takeIf { it.badgeLabel.isNotBlank() }?.let { c ->
                        de.faserf.designsystem.media.EpisodeContinuityBadge(
                            milestoneName = c.milestone.name,
                            label = c.badgeLabel,
                        )
                    }
                }
                IconButton(onClick = { callbacks.onToggleScreenLock(true) }) { Icon(Icons.Rounded.Lock, stringResource(R.string.cinema_lock_screen), tint = Color.White) }
                IconButton(onClick = callbacks.onStartTogether) { Icon(Icons.Rounded.Groups, "Together Mode", tint = MaterialTheme.colorScheme.primary) }
                IconButton(onClick = callbacks.onCastCurrent) { Icon(Icons.Rounded.Cast, "Cast / Handoff", tint = Color.White) }
                IconButton(onClick = { showSplitTracks = !showSplitTracks }) {
                    Icon(Icons.Rounded.Subtitles, "Audio & Subtitles", tint = if (showSplitTracks) MaterialTheme.colorScheme.primary else Color.White)
                }
                IconButton(onClick = { showSheet = true }) { Icon(Icons.Rounded.Tune, "Controls", tint = Color.White) }
                IconButton(onClick = callbacks.onEnterPip) { Icon(Icons.Rounded.PictureInPictureAlt, "PiP", tint = Color.White) }
            }

            Column(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.60f)).padding(14.dp),
            ) {
                if (!state.isLive && state.durationMs > 0L) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Slider(
                            value = state.progressFraction,
                            onValueChange = { callbacks.onScrubPreviewMs((it * state.durationMs).toLong()) },
                            onValueChangeFinished = {
                                state.scrubPreviewMs?.let(callbacks.onSeekToMs)
                                callbacks.onScrubPreviewMs(null)
                            },
                        )
                        if (state.chapters.isNotEmpty()) {
                            val chapterMarkerColor = MaterialTheme.colorScheme.tertiary
                            Canvas(modifier = Modifier.fillMaxWidth().height(4.dp).align(Alignment.Center).padding(horizontal = 10.dp)) {
                                for (ch in state.chapters) {
                                    val frac = (ch.startPositionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f)
                                    if (frac in 0.01f..0.99f) {
                                        val x = size.width * frac
                                        drawLine(chapterMarkerColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 3f)
                                    }
                                }
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(CinemaPlayerStateLogic.formatTimeMs(state.positionMs), color = Color.White, fontSize = 12.sp)
                    IconButton(onClick = callbacks.onTogglePlayPause) {
                        Icon(
                            if (state.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                            "Play/Pause",
                            tint = Color.White,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        CinemaTrackAndSyncHelper.formatEndsAtTime(System.currentTimeMillis(), state.positionMs, state.durationMs, state.speed)?.let { endsAt ->
                            Text(stringResource(R.string.cinema_ends_at, endsAt), color = MaterialTheme.colorScheme.primary, fontSize = 11.sp)
                        }
                        state.sleepTimerRemainingMin?.let { Text("${it}m", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp) }
                        Text(
                            state.zoomPreset.label,
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 6.dp).pointerInput(state.zoomPreset) {
                                detectTapGestures {
                                    val nextIdx = (state.zoomPreset.ordinal + 1) % CinemaZoomPreset.entries.size
                                    callbacks.onSelectZoom(state.zoomPercent, CinemaZoomPreset.entries[nextIdx])
                                }
                            },
                        )
                    }
                }
            }
        }

        if (showSplitTracks && !state.isInPip) {
            Box(
                modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.60f)).padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                ProSplitTrackSheet(
                    audioTracks = state.audioTracks.map { tr ->
                        ProTrackOption(
                            id = tr.id.toString(),
                            label = tr.title.orEmpty().ifBlank { tr.language.orEmpty().ifBlank { "Track ${tr.id}" } },
                            detail = listOfNotNull(tr.language?.takeIf { it.isNotBlank() }, tr.codec?.takeIf { it.isNotBlank() }).joinToString(" · "),
                            selected = tr.selected,
                        )
                    },
                    subtitleTracks = buildList {
                        add(ProTrackOption("off", "Off", selected = state.subtitleTracks.none { it.selected }))
                        state.subtitleTracks.forEach { tr ->
                            add(
                                ProTrackOption(
                                    id = tr.id.toString(),
                                    label = tr.title.orEmpty().ifBlank { tr.language.orEmpty().ifBlank { "Sub ${tr.id}" } },
                                    detail = listOfNotNull(tr.language?.takeIf { it.isNotBlank() }, tr.codec?.takeIf { it.isNotBlank() }).joinToString(" · "),
                                    selected = tr.selected,
                                ),
                            )
                        }
                    },
                    audioOffsetMs = state.audioOffsetMs,
                    subtitleOffsetMs = state.subtitleOffsetMs,
                    onSelectAudio = { id -> id.toLongOrNull()?.let(callbacks.onSelectAudio) },
                    onSelectSubtitle = { id -> callbacks.onSelectSubtitle(if (id == "off") null else id.toLongOrNull()) },
                    onAudioOffsetChange = callbacks.onSetAudioOffsetMs,
                    onSubtitleOffsetChange = callbacks.onSetSubtitleOffsetMs,
                    onDismiss = { showSplitTracks = false },
                )
            }
        }

        if (showSheet && !state.isInPip) {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                    CinemaPlayerSettingsDrawer(
                        state = state,
                        callbacks = callbacks,
                        onDismiss = { showSheet = false },
                    )
                }
            }
        }
    }
}
