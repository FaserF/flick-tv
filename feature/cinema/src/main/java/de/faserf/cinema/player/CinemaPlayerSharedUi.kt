package de.faserf.cinema.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import de.faserf.cinemaproto.api.MediaChapter
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.designsystem.tv.rememberTvGraphicsCapabilityTier
import de.faserf.designsystem.tv.tvAdaptiveGlass

/**
 * D-Pad navigable timeline bar with chapter tick markers (replaces touch-only Material Slider on TV).
 */
@Composable
internal fun CinemaChapterSeekBar(
    positionMs: Long,
    durationMs: Long,
    chapters: List<MediaChapter>,
    onSeekByMs: (Long) -> Unit,
    onScrubPreviewMs: (Long?) -> Unit,
    onSeekToMs: ((Long) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    var pendingPreviewMs by remember { mutableStateOf<Long?>(null) }
    val displayPosMs = pendingPreviewMs ?: positionMs
    val progress = if (durationMs > 0L) (displayPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp)
            .focusable()
            .onFocusChanged {
                focused = it.isFocused
                if (!it.isFocused && pendingPreviewMs != null) {
                    pendingPreviewMs = null
                    onScrubPreviewMs(null)
                }
            }
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown || durationMs <= 0L) return@onPreviewKeyEvent false
                when (ev.key) {
                    Key.DirectionLeft -> {
                        val base = pendingPreviewMs ?: positionMs
                        val next = (base - 10_000L).coerceAtLeast(0L)
                        pendingPreviewMs = next
                        onScrubPreviewMs(next)
                        true
                    }
                    Key.DirectionRight -> {
                        val base = pendingPreviewMs ?: positionMs
                        val next = (base + 10_000L).coerceAtMost(durationMs)
                        pendingPreviewMs = next
                        onScrubPreviewMs(next)
                        true
                    }
                    Key.DirectionCenter, Key.Enter -> {
                        val commitMs = pendingPreviewMs ?: return@onPreviewKeyEvent false
                        pendingPreviewMs = null
                        onScrubPreviewMs(null)
                        if (onSeekToMs != null) onSeekToMs(commitMs) else onSeekByMs(commitMs - positionMs)
                        true
                    }
                    Key.Back -> {
                        if (pendingPreviewMs != null) {
                            pendingPreviewMs = null
                            onScrubPreviewMs(null)
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val trackBg = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.33f)
        val activeBar = if (focused) MaterialTheme.colorScheme.primary else Color.White
        val chapterMarker = MaterialTheme.colorScheme.tertiary
        val thumbColor = if (focused) MaterialTheme.colorScheme.primary else Color.White
        Canvas(modifier = Modifier.fillMaxWidth().height(if (focused) 10.dp else 6.dp)) {
            val w = size.width
            val h = size.height
            drawRoundRect(
                color = trackBg,
                size = Size(w, h),
                cornerRadius = CornerRadius(h / 2f, h / 2f),
            )
            drawRoundRect(
                color = activeBar,
                size = Size(w * progress, h),
                cornerRadius = CornerRadius(h / 2f, h / 2f),
            )
            if (durationMs > 0L) {
                for (ch in chapters) {
                    val frac = (ch.startPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    if (frac in 0.01f..0.99f) {
                        val x = w * frac
                        drawLine(
                            color = chapterMarker,
                            start = Offset(x, 0f),
                            end = Offset(x, h),
                            strokeWidth = 3f,
                        )
                    }
                }
            }
            val thumbX = w * progress
            drawCircle(
                color = thumbColor,
                radius = if (focused) 11f else 7f,
                center = Offset(thumbX, h / 2f),
            )
        }
    }
}

/**
 * Shared Trickplay preview bubble displaying cropped sprite sheet tile + timestamp.
 */
@Composable
internal fun TrickplayPreviewCard(
    previewMs: Long,
    state: CinemaPlayerUiState,
    modifier: Modifier = Modifier,
) {
    val tvTier = rememberTvGraphicsCapabilityTier()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .tvAdaptiveGlass(tier = tvTier, shape = RoundedCornerShape(12.dp), baseFill = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.80f))
            .padding(8.dp),
    ) {
        val crop = state.trickplayCrop
        val bifFrame = state.bifFrame
        if (crop != null) {
            TrickplayTilePreview(
                crop = crop,
                authHeaders = state.trickplayAuthHeaders,
                modifier = Modifier.size(width = 160.dp, height = 90.dp),
            )
            Spacer(Modifier.width(10.dp))
        } else if (bifFrame != null) {
            EmbyBifFramePreview(
                frame = bifFrame,
                modifier = Modifier.size(width = 160.dp, height = 90.dp),
            )
            Spacer(Modifier.width(10.dp))
        }
        Column {
            Text(
                CinemaPlayerStateLogic.formatTimeMs(previewMs),
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
            )
            val chapter = state.chapters.lastOrNull { it.startPositionMs <= previewMs }
            chapter?.name?.takeIf { it.isNotBlank() }?.let { chName ->
                Text(chName, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.80f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * Interactive Next-Episode countdown card shown during outro / on EOF,
 * including centralized season-finale / next-season / last-episode callouts.
 */
@Composable
internal fun NextEpisodeBanner(
    prompt: NextEpisodePrompt,
    onPlayNow: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tvTier = rememberTvGraphicsCapabilityTier()
    val episode = prompt.episode
    val continuity = prompt.continuity
    Surface(
        modifier = modifier.width(316.dp).tvAdaptiveGlass(tier = tvTier, shape = RoundedCornerShape(16.dp), baseFill = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.93f)),
        shape = RoundedCornerShape(16.dp),
        color = Color.Transparent,
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (continuity != null && continuity.badgeLabel.isNotBlank()) {
                de.faserf.designsystem.media.EpisodeContinuityCallout(
                    milestoneName = continuity.milestone.name,
                    hint = continuity.playerBannerHint.ifBlank { continuity.badgeLabel },
                )
            }
            if (episode != null) {
                val epLabel = if (episode.parentIndexNumber != null && episode.indexNumber != null) {
                    "S%02dE%02d".format(episode.parentIndexNumber, episode.indexNumber)
                } else {
                    "Next Episode"
                }
                val countdown = if (prompt.countdownSeconds > 0) " · ${prompt.countdownSeconds}s" else ""
                Text(
                    "Up Next ($epLabel)$countdown",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    episode.name,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onPlayNow,
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                    ) { Text(stringResource(R.string.cinema_play_now), fontWeight = FontWeight.SemiBold) }
                    OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.cinema_stay), color = Color.White) }
                }
            } else {
                Text(
                    continuity?.badgeLabel?.ifBlank { "End of Series" } ?: "End of Series",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.cinema_stay), color = Color.White) }
            }
        }
    }
}

/**
 * Full unified drawer/sheet shared across TV OSD and Phone player overlay:
 * Audio, Subtitles (+ online search), Chapters, Speed, Shaders, Ambient Glow,
 * Audio/Sub Delay, Zoom/Aspect, Sleep Timer, and External Player handoff.
 */
@Composable
internal fun CinemaPlayerSettingsDrawer(
    state: CinemaPlayerUiState,
    callbacks: CinemaPlayerCallbacks,
    onDismiss: () -> Unit,
) {
    var subLangQuery by remember { mutableStateOf("eng") }
    val tvTier = rememberTvGraphicsCapabilityTier()

    Box(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.53f)).clickable { onDismiss() }) {
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(16.dp)
                .tvAdaptiveGlass(tier = tvTier, shape = RoundedCornerShape(22.dp), baseFill = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.95f))
                .clickable(enabled = false) {},
            shape = RoundedCornerShape(22.dp),
            color = Color.Transparent,
        ) {
            Column(
                modifier = Modifier.padding(18.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${stringResource(R.string.cinema_audio_subtitles)} · ${state.activeEngineLabel}",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                    )
                    OutlinedButton(onClick = callbacks.onPlayExternally) {
                        Text(stringResource(R.string.cinema_open_externally), color = MaterialTheme.colorScheme.primary, fontSize = 11.sp)
                    }
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.audioTracks, key = { "a-${it.id}" }) { track ->
                        FilterChip(
                            selected = track.selected,
                            onClick = { callbacks.onSelectAudio(track.id) },
                            label = { Text(track.title ?: track.language ?: "Audio ${track.id}") },
                        )
                    }
                    item {
                        FilterChip(
                            selected = state.subtitleTracks.none { it.selected },
                            onClick = { callbacks.onSelectSubtitle(null) },
                            label = { Text(stringResource(R.string.cinema_sub_off)) },
                        )
                    }
                    items(state.subtitleTracks, key = { "s-${it.id}" }) { track ->
                        FilterChip(
                            selected = track.selected,
                            onClick = { callbacks.onSelectSubtitle(track.id) },
                            label = {
                                val extTag = if (track.isExternal) " (ext)" else ""
                                Text("${track.title ?: track.language ?: "Sub ${track.id}"}$extTag")
                            },
                        )
                    }
                }

                if (!state.isLive) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = subLangQuery,
                            onValueChange = { subLangQuery = it },
                            label = { Text(stringResource(R.string.cinema_sub_lang_hint)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = { callbacks.onSearchRemoteSubtitles(subLangQuery.trim()) },
                            enabled = !state.isSearchingSubtitles,
                        ) {
                            if (state.isSearchingSubtitles) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                            } else {
                                Text(stringResource(R.string.cinema_search_subs))
                            }
                        }
                    }
                    if (state.remoteSubtitles.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(state.remoteSubtitles, key = { it.id }) { sub ->
                                FilterChip(
                                    selected = false,
                                    onClick = { callbacks.onDownloadRemoteSubtitle(sub.id) },
                                    label = { Text("${sub.providerName ?: "Sub"}: ${sub.name.take(28)}") },
                                )
                            }
                        }
                    }
                }

                if (state.chapters.isNotEmpty()) {
                    Text(stringResource(R.string.cinema_chapters), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.chapters) { ch ->
                            FilterChip(
                                selected = state.positionMs >= ch.startPositionMs &&
                                    state.chapters.lastOrNull { it.startPositionMs <= state.positionMs } == ch,
                                onClick = { callbacks.onJumpToChapter(ch.startPositionMs) },
                                label = { Text("${ch.name} (${CinemaPlayerStateLogic.formatTimeMs(ch.startPositionMs)})") },
                            )
                        }
                    }
                }

                CinemaProControlsSection(
                    audioTracks = state.audioTracks,
                    subtitleTracks = state.subtitleTracks,
                    secondarySubtitleId = state.secondarySubtitleId,
                    audioOffsetMs = state.audioOffsetMs,
                    subtitleOffsetMs = state.subtitleOffsetMs,
                    deinterlaceEnabled = state.deinterlaceEnabled,
                    statsVisible = state.statsVisible,
                    activeQualityId = state.activeQualityId,
                    syncScope = state.syncScope,
                    onSelectAudio = callbacks.onSelectAudio,
                    onSelectSubtitle = callbacks.onSelectSubtitle,
                    onSelectSecondarySubtitle = callbacks.onSelectSecondarySubtitle,
                    onAudioOffsetChange = callbacks.onSetAudioOffsetMs,
                    onSubtitleOffsetChange = callbacks.onSetSubtitleOffsetMs,
                    onSyncScopeChange = callbacks.onSetSyncScope,
                    onToggleDeinterlace = callbacks.onToggleDeinterlace,
                    onToggleStats = callbacks.onToggleStats,
                    onSelectQuality = callbacks.onSelectQuality,
                    onSleepAtEndOfMedia = callbacks.onSleepAtEndOfMedia,
                )

                Text(
                    "Speed (${state.speed}x) · Audio Delay (${state.audioOffsetMs}ms) · Sub Delay (${state.subtitleOffsetMs}ms)",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(CinemaPlayerStateLogic.SPEED_PRESETS) { spd ->
                        FilterChip(selected = state.speed == spd, onClick = { callbacks.onSelectSpeed(spd) }, label = { Text("${spd}x") })
                    }
                    item { FilterChip(selected = false, onClick = { callbacks.onAdjustAudioOffset(-50) }, label = { Text(stringResource(R.string.cinema_offset_minus_50)) }) }
                    item { FilterChip(selected = false, onClick = { callbacks.onAdjustAudioOffset(50) }, label = { Text(stringResource(R.string.cinema_offset_plus_50)) }) }
                    item { FilterChip(selected = false, onClick = { callbacks.onAdjustSubtitleOffset(-100) }, label = { Text(stringResource(R.string.cinema_sub_minus_100)) }) }
                    item { FilterChip(selected = false, onClick = { callbacks.onAdjustSubtitleOffset(100) }, label = { Text(stringResource(R.string.cinema_sub_plus_100)) }) }
                }

                Text("Shaders, Zoom (${state.zoomPercent}%) & Sleep Timer", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                VideoZoomPresetRow(zoomPercent = state.zoomPercent) { pct -> callbacks.onSelectZoom(pct, state.zoomPreset) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = callbacks.onImportCustomShader) { Text("Import .glsl", fontSize = 11.sp) }
                    OutlinedButton(onClick = callbacks.onImportCustomFont) { Text("Import .ttf", fontSize = 11.sp) }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ShaderPreset.entries.filter { it != ShaderPreset.CUSTOM }) { preset ->
                        FilterChip(selected = state.activeShader == preset, onClick = { callbacks.onSelectShader(preset) }, label = { Text(preset.label) })
                    }
                    item { FilterChip(selected = state.ambientGlowEnabled, onClick = callbacks.onToggleAmbientGlow, label = { Text(stringResource(R.string.cinema_ambient_glow)) }) }
                    items(CinemaZoomPreset.entries) { zoom ->
                        FilterChip(selected = state.zoomPreset == zoom, onClick = { callbacks.onSelectZoom(state.zoomPercent, zoom) }, label = { Text(zoom.label) })
                    }
                    item { FilterChip(selected = state.sleepTimerRemainingMin == null, onClick = { callbacks.onSetSleepTimer(null) }, label = { Text(stringResource(R.string.cinema_timer_off)) }) }
                    items(CinemaPlayerStateLogic.SLEEP_TIMER_PRESETS_MIN) { min ->
                        FilterChip(selected = state.sleepTimerRemainingMin == min, onClick = { callbacks.onSetSleepTimer(min) }, label = { Text("${min}m") })
                    }
                }
            }
        }
    }
}
