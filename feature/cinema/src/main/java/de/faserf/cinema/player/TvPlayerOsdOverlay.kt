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
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ViewCarousel
import de.faserf.designsystem.player.ProContentStripDrawer
import de.faserf.designsystem.player.ProContentStripItem
import de.faserf.designsystem.player.ProOsdTopHeader
import de.faserf.designsystem.player.ProSkipSegmentButton
import de.faserf.designsystem.player.ProSplitTrackSheet
import de.faserf.designsystem.player.ProTrackOption
import java.text.SimpleDateFormat
import java.util.Date
import androidx.compose.ui.platform.LocalConfiguration
import java.util.Locale
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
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
    var showSplitTracks by remember { mutableStateOf(false) }
    var showContentStrip by remember { mutableStateOf(false) }
    var showFileInfo by remember { mutableStateOf(false) }
    var showLinkQr by remember { mutableStateOf(false) }
    var boostActive by remember { mutableStateOf(false) }
    var savedSpeed by remember { mutableStateOf(state.speed) }
    val playFocusRequester = remember { FocusRequester() }

    LaunchedEffect(state.isOsdVisible, showDrawer, showSplitTracks) {
        if (state.isOsdVisible && !showDrawer && !showSplitTracks && !state.isInPip) {
            runCatching { playFocusRequester.requestFocus() }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { ev ->
                val isCenter = ev.key == Key.DirectionCenter || ev.key == Key.Enter
                if (isCenter && !state.isLive && !showDrawer && !showSplitTracks) {
                    if (ev.type == KeyEventType.KeyDown && ev.nativeKeyEvent.repeatCount >= 2 && !boostActive) {
                        savedSpeed = state.speed
                        boostActive = true
                        callbacks.onSelectSpeed(2.0)
                        return@onPreviewKeyEvent true
                    }
                    if (ev.type == KeyEventType.KeyUp && boostActive) {
                        boostActive = false
                        callbacks.onSelectSpeed(savedSpeed)
                        return@onPreviewKeyEvent true
                    }
                }
                false
            }
            .clickable { callbacks.onToggleOsd() },
    ) {
        if (state.isLoading || state.isBuffering || state.isDisplaySwitching) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center), color = Color.White)
        }

        state.error?.let { msg ->
            Surface(
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.87f),
            ) {
                Text(msg, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(20.dp), fontSize = 16.sp)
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
            ProSkipSegmentButton(
                label = prompt.label,
                autoSkipSeconds = prompt.autoSkipRemainingSeconds,
                onSkip = callbacks.onExecuteSkip,
                onDismiss = callbacks.onDismissSkip,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 36.dp, bottom = 152.dp),
            )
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
                    Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.73f), Color.Transparent, Color.Black.copy(alpha = 0.87f))),
                ),
            ) {
                val activeLocale = LocalConfiguration.current.locales.get(0) ?: Locale.US
                val liveClock = remember(state.positionMs / 30_000L, activeLocale) {
                    SimpleDateFormat("HH:mm", activeLocale).format(Date())
                }
                val liveEndsAt = CinemaTrackAndSyncHelper.formatEndsAtTime(
                    System.currentTimeMillis(),
                    state.positionMs,
                    state.durationMs,
                    state.speed,
                )
                val sleepBadge = when {
                    state.sleepAtEndOfMedia -> stringResource(R.string.cinema_sleep_end_of_media)
                    state.sleepTimerRemainingMin != null -> "Sleep ${state.sleepTimerRemainingMin}m"
                    else -> null
                }
                ProOsdTopHeader(
                    title = state.title,
                    subtitle = listOf(state.fileInfoSummary, state.episodeContinuity?.badgeLabel.orEmpty())
                        .filter { it.isNotBlank() }
                        .joinToString(" · "),
                    endsAtLabel = if (!state.isLive && state.durationMs > 0L) liveEndsAt else null,
                    clockLabel = liveClock,
                    sleepTimerLabel = sleepBadge,
                    speedBoostActive = state.speed >= 1.99,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 22.dp),
                    trailingActions = {
                        IconButton(onClick = { showSplitTracks = !showSplitTracks; showDrawer = false }) {
                            Icon(Icons.Rounded.Subtitles, "Audio & Subtitles", tint = if (showSplitTracks) MaterialTheme.colorScheme.primary else Color.White)
                        }
                        if (state.chapters.isNotEmpty()) {
                            IconButton(onClick = { showContentStrip = !showContentStrip }) {
                                Icon(Icons.Rounded.ViewCarousel, "Chapters", tint = if (showContentStrip) MaterialTheme.colorScheme.primary else Color.White)
                            }
                        }
                        IconButton(onClick = { showFileInfo = true }) { Icon(Icons.Rounded.Info, "File Info", tint = Color.White) }
                        if (!state.isLive && (!state.tmdbId.isNullOrBlank() || !state.itemId.isNullOrBlank())) {
                            IconButton(onClick = { showLinkQr = true }) { Icon(Icons.Rounded.QrCode2, "Show Link", tint = Color.White) }
                        }
                        IconButton(onClick = callbacks.onStartTogether) { Icon(Icons.Rounded.Groups, "Together Mode", tint = MaterialTheme.colorScheme.primary) }
                        IconButton(onClick = callbacks.onCastCurrent) { Icon(Icons.Rounded.Cast, "Cast / Handoff", tint = Color.White) }
                        IconButton(onClick = { showDrawer = !showDrawer; showSplitTracks = false }) { Icon(Icons.Rounded.Tune, "Settings", tint = Color.White) }
                        IconButton(onClick = callbacks.onClose) { Icon(Icons.Rounded.Close, "Close", tint = Color.White) }
                    },
                )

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
                            onSeekToMs = callbacks.onSeekToMs,
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(CinemaPlayerStateLogic.formatTimeMs(state.positionMs), color = Color.White, fontSize = 13.sp)
                            val endsAt = CinemaTrackAndSyncHelper.formatEndsAtTime(System.currentTimeMillis(), state.positionMs, state.durationMs, state.speed)
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                endsAt?.let { Text("${stringResource(R.string.cinema_ends_at, it)}", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp) }
                                if (state.sleepAtEndOfMedia) Text(stringResource(R.string.cinema_sleep_end_of_media), color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                                state.sleepTimerRemainingMin?.let { Text("Sleep in ${it}m", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp) }
                            }
                            Text(CinemaPlayerStateLogic.formatTimeMs(state.durationMs), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.80f), fontSize = 13.sp)
                        }
                    }

                    if (showContentStrip && state.chapters.isNotEmpty()) {
                        ProContentStripDrawer(
                            title = "Chapters",
                            items = state.chapters.mapIndexed { idx, ch ->
                                ProContentStripItem(
                                    id = "ch_${idx}_${ch.startPositionMs}",
                                    title = ch.name.ifBlank { "Chapter ${idx + 1}" },
                                    badge = CinemaPlayerStateLogic.formatTimeMs(ch.startPositionMs),
                                    active = state.positionMs >= ch.startPositionMs &&
                                        (idx == state.chapters.lastIndex || state.positionMs < state.chapters[idx + 1].startPositionMs),
                                )
                            },
                            onSelect = { item ->
                                val idx = item.id.substringAfter("ch_").substringBefore("_").toIntOrNull()
                                if (idx != null && idx in state.chapters.indices) {
                                    callbacks.onJumpToChapter(state.chapters[idx].startPositionMs)
                                }
                            },
                            modifier = Modifier.padding(bottom = 12.dp),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (state.isLive) {
                            IconButton(onClick = { callbacks.onChannelStep(-1) }) {
                                Icon(Icons.Rounded.KeyboardArrowDown, "Channel Down", tint = Color.White, modifier = Modifier.size(34.dp))
                            }
                            state.liveChannelLabel?.let { lbl ->
                                Text(lbl, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp))
                            }
                            IconButton(onClick = { callbacks.onChannelStep(1) }) {
                                Icon(Icons.Rounded.KeyboardArrowUp, "Channel Up", tint = Color.White, modifier = Modifier.size(34.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                        }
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

        if (showSplitTracks && !state.isInPip) {
            Box(
                modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.53f)).padding(24.dp),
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
        if (showFileInfo && !state.isInPip) {
            CinemaFileInfoDialog(state = state, onDismiss = { showFileInfo = false })
        }
        if (showLinkQr && !state.isInPip) {
            CinemaShowLinkQrModal(
                title = state.title,
                deepLinkUri = buildShowLinkDeepLink(state.mediaType, state.tmdbId, state.imdbId, state.itemId, state.serverId),
                onDismiss = { showLinkQr = false },
            )
        }
    }
}
