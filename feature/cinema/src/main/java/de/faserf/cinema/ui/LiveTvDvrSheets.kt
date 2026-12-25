// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cinemaproto.api.DvrKeepUntil
import de.faserf.cinemaproto.api.DvrScheduleResult
import de.faserf.cinemaproto.api.DvrSeriesTimer
import de.faserf.cinemaproto.api.DvrTimer
import de.faserf.cinemaproto.api.DvrTimerDefaults
import de.faserf.cinemaproto.api.LiveTvChannel
import de.faserf.cinemaproto.api.LiveTvDvrApi
import de.faserf.cinemaproto.api.LiveTvProgram
import de.faserf.common.FaserfLogger
import de.faserf.designsystem.tokens.FaserfDarkColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Pure helper building a one-off [DvrTimer] from a Live TV program + optional server defaults. */
object LiveTvDvrHelper {
    fun buildOneOffTimer(
        channel: LiveTvChannel,
        program: LiveTvProgram,
        defaults: DvrTimerDefaults? = null,
        prePaddingSec: Int = defaults?.prePaddingSeconds ?: 60,
        postPaddingSec: Int = defaults?.postPaddingSeconds ?: 180,
        keepUntil: DvrKeepUntil = defaults?.keepUntil ?: DvrKeepUntil.UNTIL_DELETED,
    ): DvrTimer = DvrTimer(
        name = program.name,
        channelId = channel.id,
        channelName = channel.name,
        programId = program.id,
        overview = program.overview,
        startDateIso = program.startDateIso ?: defaults?.startDateIso.orEmpty(),
        endDateIso = program.endDateIso ?: defaults?.endDateIso.orEmpty(),
        prePaddingSeconds = prePaddingSec.coerceAtLeast(0),
        postPaddingSeconds = postPaddingSec.coerceAtLeast(0),
        keepUntil = keepUntil,
    )

    fun buildSeriesRule(
        channel: LiveTvChannel,
        program: LiveTvProgram,
        recordNewOnly: Boolean = true,
        skipInLibrary: Boolean = true,
        recordAnyTime: Boolean = false,
        recordAnyChannel: Boolean = false,
        keepUntil: DvrKeepUntil = DvrKeepUntil.UNTIL_DELETED,
        prePaddingSec: Int = 60,
        postPaddingSec: Int = 180,
    ): DvrSeriesTimer = DvrSeriesTimer(
        name = program.name,
        channelId = channel.id,
        channelName = channel.name,
        programId = program.id,
        overview = program.overview,
        startDateIso = program.startDateIso,
        endDateIso = program.endDateIso,
        prePaddingSeconds = prePaddingSec.coerceAtLeast(0),
        postPaddingSeconds = postPaddingSec.coerceAtLeast(0),
        recordAnyTime = recordAnyTime,
        recordAnyChannel = recordAnyChannel,
        recordNewOnly = recordNewOnly,
        skipEpisodesInLibrary = skipInLibrary,
        keepUntil = keepUntil,
    )
}

/**
 * 1-tap DVR recording & Series Timer rule dialog opened when tapping an EPG program cell.
 */
@Composable
fun DvrProgramActionDialog(
    channel: LiveTvChannel,
    program: LiveTvProgram,
    dvrApi: LiveTvDvrApi?,
    onTuneChannel: () -> Unit,
    onResultMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var seriesMode by remember { mutableStateOf(false) }
    var recordNewOnly by remember { mutableStateOf(true) }
    var skipInLibrary by remember { mutableStateOf(true) }
    var recordAnyTime by remember { mutableStateOf(false) }
    var recordAnyChannel by remember { mutableStateOf(false) }
    var keepUntil by remember { mutableStateOf(DvrKeepUntil.UNTIL_DELETED) }
    var busy by remember { mutableStateOf(false) }
    var conflictNote by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.SurfaceElevated,
        title = {
            Column {
                Text(program.name, color = CinemaColors.TextPrimary, fontWeight = FontWeight.Bold)
                Text("${channel.number?.let { "$it · " }.orEmpty()}${channel.name}", color = CinemaColors.Accent, fontSize = 12.sp)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                program.overview?.takeIf { it.isNotBlank() }?.let {
                    Text(it, color = CinemaColors.TextMuted, fontSize = 12.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !seriesMode,
                        onClick = { seriesMode = false },
                        label = { Text("Record Once", fontSize = 11.sp) },
                    )
                    FilterChip(
                        selected = seriesMode,
                        onClick = { seriesMode = true },
                        label = { Text("Series Rule", fontSize = 11.sp) },
                    )
                }
                if (seriesMode) {
                    DvrToggleRow("New episodes only", recordNewOnly) { recordNewOnly = it }
                    DvrToggleRow("Skip episodes in library", skipInLibrary) { skipInLibrary = it }
                    DvrToggleRow("Record at any time", recordAnyTime) { recordAnyTime = it }
                    DvrToggleRow("Record on any channel", recordAnyChannel) { recordAnyChannel = it }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(DvrKeepUntil.entries) { policy ->
                        FilterChip(
                            selected = keepUntil == policy,
                            onClick = { keepUntil = policy },
                            label = { Text(policy.wireName, fontSize = 10.sp) },
                        )
                    }
                }
                conflictNote?.let { msg ->
                    Surface(shape = RoundedCornerShape(8.dp), color = FaserfDarkColors.ErrSoft, modifier = Modifier.fillMaxWidth()) {
                        Text(msg, color = FaserfDarkColors.Err, fontSize = 11.sp, modifier = Modifier.padding(8.dp))
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { onTuneChannel(); onDismiss() }) {
                    Icon(Icons.Rounded.PlayArrow, null)
                    Text("Tune")
                }
                Button(
                    enabled = dvrApi != null && !busy,
                    onClick = {
                        val api = dvrApi ?: return@Button
                        busy = true
                        conflictNote = null
                        scope.launch {
                            try {
                                if (seriesMode) {
                                    val rule = LiveTvDvrHelper.buildSeriesRule(
                                        channel = channel,
                                        program = program,
                                        recordNewOnly = recordNewOnly,
                                        skipInLibrary = skipInLibrary,
                                        recordAnyTime = recordAnyTime,
                                        recordAnyChannel = recordAnyChannel,
                                        keepUntil = keepUntil,
                                    )
                                    api.createSeriesTimer(rule)
                                    onResultMessage("Series rule saved for ${program.name}")
                                    onDismiss()
                                } else {
                                    val defaults = runCatching { api.getTimerDefaults(program.id) }.getOrNull()
                                    val timer = LiveTvDvrHelper.buildOneOffTimer(channel, program, defaults, keepUntil = keepUntil)
                                    when (val res = api.scheduleTimerChecked(timer, maxConcurrentTuners = 2)) {
                                        is DvrScheduleResult.Scheduled -> {
                                            onResultMessage("Recording scheduled: ${program.name}")
                                            onDismiss()
                                        }
                                        is DvrScheduleResult.Conflicted -> {
                                            conflictNote = res.conflict.reason
                                        }
                                    }
                                }
                            } catch (ex: CancellationException) {
                                throw ex
                            } catch (ex: Exception) {
                                FaserfLogger.w("LiveTvDvrSheets", "DVR schedule failed", ex)
                                conflictNote = ex.message ?: "Failed to schedule recording"
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) {
                    Icon(if (seriesMode) Icons.Rounded.Repeat else Icons.Rounded.FiberManualRecord, null)
                    Text(if (seriesMode) "Save Rule" else "Record")
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/**
 * "What's On Now & Show Schedule" sheet listing currently airing shows and upcoming channel schedules.
 */
@Composable
fun WhatsOnAndScheduleSheet(
    channels: List<LiveTvChannel>,
    programsByChannel: Map<String, List<LiveTvProgram>>,
    onTune: (LiveTvChannel) -> Unit,
    onSelectProgram: (LiveTvChannel, LiveTvProgram) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedChannel by remember { mutableStateOf<LiveTvChannel?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.SurfaceElevated,
        title = {
            Text(
                selectedChannel?.let { "Schedule · ${it.name}" } ?: "What's On Now",
                color = CinemaColors.TextPrimary,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (selectedChannel != null) {
                    val ch = selectedChannel!!
                    TextButton(onClick = { selectedChannel = null }) { Text("← All Channels", color = CinemaColors.Accent) }
                    val schedule = programsByChannel[ch.id].orEmpty()
                    if (schedule.isEmpty()) {
                        Text("No upcoming schedule entries.", color = CinemaColors.TextMuted, fontSize = 12.sp)
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(schedule, key = { it.id }) { prog ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = CinemaColors.SurfaceGlass,
                                    modifier = Modifier.fillMaxWidth().clickable { onSelectProgram(ch, prog) },
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Text(prog.name, color = CinemaColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "${prog.startDateIso?.take(16).orEmpty()} · Tap for DVR / Tune",
                                            color = CinemaColors.TextMuted,
                                            fontSize = 11.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(channels, key = { "now_${it.id}" }) { ch ->
                            val nowProg = ch.currentProgram ?: programsByChannel[ch.id]?.firstOrNull { it.isLive }
                                ?: programsByChannel[ch.id]?.firstOrNull()
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = CinemaColors.SurfaceGlass,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f).clickable { selectedChannel = ch }) {
                                        Text("${ch.number?.let { "$it · " }.orEmpty()}${ch.name}", color = CinemaColors.Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        Text(nowProg?.name ?: "Live Broadcast", color = CinemaColors.TextPrimary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (nowProg != null) {
                                        IconButton(onClick = { onSelectProgram(ch, nowProg) }) {
                                            Icon(Icons.Rounded.FiberManualRecord, "Record", tint = FaserfDarkColors.Err)
                                        }
                                    }
                                    IconButton(onClick = { onTune(ch); onDismiss() }) {
                                        Icon(Icons.Rounded.PlayArrow, "Tune", tint = CinemaColors.Accent)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** Active DVR timers & series rules manager list. */
@Composable
fun DvrTimersManagerList(
    timers: List<DvrTimer>,
    seriesTimers: List<DvrSeriesTimer>,
    onCancelTimer: (DvrTimer) -> Unit,
    onCancelSeries: (DvrSeriesTimer) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (timers.isEmpty() && seriesTimers.isEmpty()) {
            item { Text("No scheduled DVR recordings or series rules.", color = CinemaColors.TextMuted, modifier = Modifier.padding(12.dp)) }
        }
        items(timers, key = { "t_${it.id}" }) { timer ->
            Surface(shape = RoundedCornerShape(12.dp), color = CinemaColors.SurfaceGlass, modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.FiberManualRecord, null, tint = FaserfDarkColors.Err)
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(timer.name, color = CinemaColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("${timer.channelName ?: timer.channelId} · ${timer.status.wireName} · ${timer.keepUntil.wireName}", color = CinemaColors.TextMuted, fontSize = 11.sp)
                    }
                    IconButton(onClick = { onCancelTimer(timer) }) {
                        Icon(Icons.Rounded.Delete, "Cancel timer", tint = CinemaColors.TextMuted)
                    }
                }
            }
        }
        items(seriesTimers, key = { "s_${it.id}" }) { series ->
            Surface(shape = RoundedCornerShape(12.dp), color = CinemaColors.SurfaceElevated, modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Repeat, null, tint = CinemaColors.Accent)
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Series: ${series.name}", color = CinemaColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${if (series.recordNewOnly) "New only" else "All episodes"} · ${series.keepUntil.wireName}",
                            color = CinemaColors.TextMuted,
                            fontSize = 11.sp,
                        )
                    }
                    IconButton(onClick = { onCancelSeries(series) }) {
                        Icon(Icons.Rounded.Delete, "Delete series rule", tint = CinemaColors.TextMuted)
                    }
                }
            }
        }
    }
}

@Composable
private fun DvrToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = CinemaColors.TextPrimary, fontSize = 12.sp)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
