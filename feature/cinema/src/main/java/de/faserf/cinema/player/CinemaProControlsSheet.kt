// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cinema.R
import de.faserf.cinema.engine.mpv.TrackInfo

/**
 * Reusable pro control section embedded inside the Cinema player drawer/sheet:
 * - Side-by-side rich 2-line Audio & Subtitle track lists
 * - Dual-Subtitle (`secondary-sid`) picker
 * - Precision `10 ms` Audio & `50 ms` Subtitle delay sliders + `±1 s` buttons + Reset + Scope
 * - Quality/Transcode preset switcher, Deinterlace, Stats-for-Nerds, Sleep at End of Video
 */
@Composable
fun CinemaProControlsSection(
    audioTracks: List<TrackInfo>,
    subtitleTracks: List<TrackInfo>,
    secondarySubtitleId: Long?,
    audioOffsetMs: Int,
    subtitleOffsetMs: Int,
    deinterlaceEnabled: Boolean,
    statsVisible: Boolean,
    activeQualityId: String,
    syncScope: SyncOffsetScope,
    onSelectAudio: (Long) -> Unit,
    onSelectSubtitle: (Long?) -> Unit,
    onSelectSecondarySubtitle: (Long?) -> Unit,
    onAudioOffsetChange: (Int) -> Unit,
    onSubtitleOffsetChange: (Int) -> Unit,
    onSyncScopeChange: (SyncOffsetScope) -> Unit,
    onToggleDeinterlace: (Boolean) -> Unit,
    onToggleStats: (Boolean) -> Unit,
    onSelectQuality: (String) -> Unit,
    onSleepAtEndOfMedia: () -> Unit,
) {
    var audioDraft by remember(audioOffsetMs) { mutableStateOf(audioOffsetMs.toFloat()) }
    var subDraft by remember(subtitleOffsetMs) { mutableStateOf(subtitleOffsetMs.toFloat()) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        // Sync Scope selector
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.cinema_sync_scope), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            SyncOffsetScope.entries.forEach { scope ->
                val labelRes = when (scope) {
                    SyncOffsetScope.ITEM -> R.string.cinema_scope_item
                    SyncOffsetScope.SERIES -> R.string.cinema_scope_series
                    SyncOffsetScope.GLOBAL -> R.string.cinema_scope_global
                }
                FilterChip(
                    selected = syncScope == scope,
                    onClick = { onSyncScopeChange(scope) },
                    label = { Text(stringResource(labelRes), fontSize = 11.sp) },
                )
            }
        }

        // Precision 10 ms Audio Delay
        SyncDelayRow(
            title = stringResource(R.string.cinema_audio_delay),
            valueMs = audioDraft.toInt(),
            stepMs = CinemaTrackAndSyncHelper.AUDIO_STEP_MS,
            onStep = { delta ->
                val next = CinemaTrackAndSyncHelper.clampOffsetMs(audioDraft.toInt() + delta)
                audioDraft = next.toFloat()
                onAudioOffsetChange(next)
            },
            onSlider = { v ->
                val snapped = (kotlin.math.round(v / 10f) * 10f).toInt()
                audioDraft = snapped.toFloat()
                onAudioOffsetChange(snapped)
            },
            onReset = {
                audioDraft = 0f
                onAudioOffsetChange(0)
            },
        )

        // Precision 50 ms Subtitle Delay
        SyncDelayRow(
            title = stringResource(R.string.cinema_sub_delay),
            valueMs = subDraft.toInt(),
            stepMs = CinemaTrackAndSyncHelper.SUBTITLE_STEP_MS,
            onStep = { delta ->
                val next = CinemaTrackAndSyncHelper.clampOffsetMs(subDraft.toInt() + delta)
                subDraft = next.toFloat()
                onSubtitleOffsetChange(next)
            },
            onSlider = { v ->
                val snapped = (kotlin.math.round(v / 50f) * 50f).toInt()
                subDraft = snapped.toFloat()
                onSubtitleOffsetChange(snapped)
            },
            onReset = {
                subDraft = 0f
                onSubtitleOffsetChange(0)
            },
        )

        // Side-by-side rich 2-line track columns
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.cinema_audio_subtitles), color = MaterialTheme.colorScheme.primary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                audioTracks.forEach { t ->
                    val label = CinemaTrackAndSyncHelper.formatTrackLabel(t)
                    FilterChip(
                        selected = t.selected,
                        onClick = { onSelectAudio(t.id) },
                        label = {
                            Column {
                                Text(label.primary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                                label.secondary?.let { Text(it, fontSize = 9.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        },
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(
                    selected = subtitleTracks.none { it.selected },
                    onClick = { onSelectSubtitle(null) },
                    label = { Text(stringResource(R.string.cinema_sub_off), fontSize = 11.5.sp) },
                )
                subtitleTracks.forEach { t ->
                    val label = CinemaTrackAndSyncHelper.formatTrackLabel(t)
                    FilterChip(
                        selected = t.selected,
                        onClick = { onSelectSubtitle(t.id) },
                        label = {
                            Column {
                                Text(label.primary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                                label.secondary?.let { Text(it, fontSize = 9.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        },
                    )
                }
            }
        }

        // Secondary / Dual Subtitles
        if (subtitleTracks.size >= 2) {
            Text(stringResource(R.string.cinema_secondary_sub), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    FilterChip(
                        selected = secondarySubtitleId == null,
                        onClick = { onSelectSecondarySubtitle(null) },
                        label = { Text(stringResource(R.string.cinema_sub_off), fontSize = 11.sp) },
                    )
                }
                items(subtitleTracks, key = { "sec_${it.id}" }) { t ->
                    val lbl = CinemaTrackAndSyncHelper.formatTrackLabel(t)
                    FilterChip(
                        selected = secondarySubtitleId == t.id,
                        onClick = { onSelectSecondarySubtitle(t.id) },
                        label = { Text(lbl.primary, fontSize = 11.sp) },
                    )
                }
            }
        }

        // Quality switcher
        Text(stringResource(R.string.cinema_quality_preset), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(CinemaTrackAndSyncHelper.QUALITY_OPTIONS, key = { it.id }) { q ->
                FilterChip(
                    selected = activeQualityId == q.id,
                    onClick = { onSelectQuality(q.id) },
                    label = { Text(q.label, fontSize = 11.sp) },
                )
            }
        }

        // Toggles: Deinterlace, Stats for Nerds, Sleep at End of Media
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.cinema_deinterlace), color = Color.White, fontSize = 12.sp)
            Switch(checked = deinterlaceEnabled, onCheckedChange = onToggleDeinterlace)
            Text(stringResource(R.string.cinema_stats_for_nerds), color = Color.White, fontSize = 12.sp)
            Switch(checked = statsVisible, onCheckedChange = onToggleStats)
            OutlinedButton(onClick = onSleepAtEndOfMedia) {
                Text(stringResource(R.string.cinema_sleep_end_of_media), fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun SyncDelayRow(
    title: String,
    valueMs: Int,
    stepMs: Int,
    onStep: (Int) -> Unit,
    onSlider: (Float) -> Unit,
    onReset: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("$title: ${CinemaTrackAndSyncHelper.formatOffsetMs(valueMs)}", color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { onStep(-CinemaTrackAndSyncHelper.LONG_STRIDE_MS) }) { Text("-1s", fontSize = 10.sp) } // i18n-ignore
            OutlinedButton(onClick = { onStep(-stepMs) }) { Text("-${stepMs}", fontSize = 10.sp) } // i18n-ignore
            OutlinedButton(onClick = { onStep(stepMs) }) { Text("+${stepMs}", fontSize = 10.sp) } // i18n-ignore
            OutlinedButton(onClick = { onStep(CinemaTrackAndSyncHelper.LONG_STRIDE_MS) }) { Text("+1s", fontSize = 10.sp) } // i18n-ignore
            OutlinedButton(onClick = onReset) { Text(stringResource(R.string.cinema_reset), fontSize = 10.sp) }
        }
        Slider(
            value = valueMs.toFloat(),
            onValueChange = onSlider,
            valueRange = CinemaTrackAndSyncHelper.MIN_OFFSET_MS.toFloat()..CinemaTrackAndSyncHelper.MAX_OFFSET_MS.toFloat(),
        )
    }
}
