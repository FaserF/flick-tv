// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cast.model.CastItem
import de.faserf.cinema.R
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinemaproto.api.DvrSeriesTimer
import de.faserf.cinemaproto.api.DvrTimer
import de.faserf.cinemaproto.api.EpgGridWindow
import de.faserf.cinemaproto.api.LiveTvChannel
import de.faserf.cinemaproto.api.LiveTvProgram
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private const val EPG_WINDOW_HOURS = 6L
private const val EPG_SLOT_MINUTES = 30L
private val EPG_DP_PER_MINUTE: Dp = 4.dp
private val EPG_CHANNEL_COL_WIDTH: Dp = 180.dp
private val EPG_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())

/**
 * Live TV tab with proportional time-aligned 2D EPG grid, synchronized time ruler,
 * Favorite filter, What's On & Show Schedule sheet, and 1-tap DVR / Series Timer management.
 */
@Composable
fun LiveTvEpgTab(
    coordinator: CinemaSessionCoordinator,
    onTuneChannel: (serverId: String, channelId: String, title: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val vault by coordinator.vaultManager.vault.collectAsState()
    var favoritesOnly by remember { mutableStateOf(false) }
    var showDvrTimers by remember { mutableStateOf(false) }
    var showWhatsOnSheet by remember { mutableStateOf(false) }
    var selectedProgram by remember { mutableStateOf<Pair<LiveTvChannel, LiveTvProgram>?>(null) }
    var channels by remember { mutableStateOf<List<LiveTvChannel>>(emptyList()) }
    var epg by remember { mutableStateOf<EpgGridWindow?>(null) }
    var dvrTimers by remember { mutableStateOf<List<DvrTimer>>(emptyList()) }
    var dvrSeriesTimers by remember { mutableStateOf<List<DvrSeriesTimer>>(emptyList()) }
    var dvrNotice by remember { mutableStateOf<String?>(null) }
    var windowStart by remember { mutableStateOf(Instant.now().truncatedTo(ChronoUnit.HOURS)) }
    var isLoading by remember { mutableStateOf(true) }

    LaunchedEffect(vault.activeServerId, vault.servers.size, favoritesOnly, showDvrTimers) {
        val srv = coordinator.vaultManager.ensureUserIdResolved()
        val client = srv?.let(coordinator.vaultManager::clientFor) ?: run { isLoading = false; return@LaunchedEffect }
        isLoading = true
        try {
            if (showDvrTimers) {
                dvrTimers = runCatching { client.liveTvDvr.getTimers() }.getOrDefault(emptyList())
                dvrSeriesTimers = runCatching { client.liveTvDvr.getSeriesTimers() }.getOrDefault(emptyList())
            } else {
                val chPage = client.liveTv.getChannels(limit = 120, isFavorite = if (favoritesOnly) true else null)
                channels = chPage.items
                if (channels.isNotEmpty()) {
                    val start = Instant.now().truncatedTo(ChronoUnit.HOURS)
                    windowStart = start
                    epg = client.liveTv.getEpgGridWindow(
                        minStartDateIso = start.toString(),
                        maxEndDateIso = start.plus(EPG_WINDOW_HOURS, ChronoUnit.HOURS).toString(),
                        channels = channels,
                        limit = 1200,
                    )
                } else {
                    epg = null
                }
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w("LiveTvEpgTab", "Failed loading Live TV EPG/DVR", ex)
        } finally {
            isLoading = false
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(selected = !showDvrTimers && !favoritesOnly, onClick = { showDvrTimers = false; favoritesOnly = false }, label = { Text(stringResource(R.string.cinema_all_channels)) })
            FilterChip(selected = !showDvrTimers && favoritesOnly, onClick = { showDvrTimers = false; favoritesOnly = true }, label = { Text(stringResource(R.string.cinema_favorites)) })
            FilterChip(selected = showWhatsOnSheet, onClick = { showWhatsOnSheet = true }, label = { Text("What's On") })
            FilterChip(selected = showDvrTimers, onClick = { showDvrTimers = true }, label = { Text("DVR (${dvrTimers.size + dvrSeriesTimers.size})") })
            dvrNotice?.let { Text(it, color = CinemaColors.Accent, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }

        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = CinemaColors.Accent)
            }
            return@Column
        }

        if (showDvrTimers) {
            DvrTimersManagerList(
                timers = dvrTimers,
                seriesTimers = dvrSeriesTimers,
                onCancelTimer = { timer ->
                    val client = coordinator.vaultManager.clientForServerId(vault.activeServerId) ?: return@DvrTimersManagerList
                    scope.launch {
                        runCatching { client.liveTvDvr.cancelTimer(timer.id) }
                            .onSuccess { dvrTimers = dvrTimers.filterNot { it.id == timer.id }; dvrNotice = "Cancelled ${timer.name}" }
                            .onFailure { dvrNotice = "Cancel failed: ${it.message}" }
                    }
                },
                onCancelSeries = { series ->
                    val client = coordinator.vaultManager.clientForServerId(vault.activeServerId) ?: return@DvrTimersManagerList
                    scope.launch {
                        runCatching { client.liveTvDvr.cancelSeriesTimer(series.id) }
                            .onSuccess { dvrSeriesTimers = dvrSeriesTimers.filterNot { it.id == series.id }; dvrNotice = "Removed rule ${series.name}" }
                    }
                },
            )
            return@Column
        }

        if (channels.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.cinema_no_live_tv), color = CinemaColors.TextMuted)
            }
            return@Column
        }

        val hScroll = rememberScrollState()
        val windowEnd = windowStart.plus(EPG_WINDOW_HOURS, ChronoUnit.HOURS)
        val slotCount = (EPG_WINDOW_HOURS * 60L / EPG_SLOT_MINUTES).toInt()
        val totalTimelineWidth = EPG_DP_PER_MINUTE * (EPG_WINDOW_HOURS * 60L).toFloat()

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Channel",
                color = CinemaColors.TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.width(EPG_CHANNEL_COL_WIDTH + 10.dp),
            )
            Row(modifier = Modifier.weight(1f).horizontalScroll(hScroll)) {
                for (slot in 0 until slotCount) {
                    val slotTime = windowStart.plus(slot * EPG_SLOT_MINUTES, ChronoUnit.MINUTES)
                    Box(modifier = Modifier.width(EPG_DP_PER_MINUTE * EPG_SLOT_MINUTES.toFloat())) {
                        Text(EPG_TIME_FMT.format(slotTime), color = CinemaColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(channels, key = { it.id }) { ch ->
                val programs = epg?.programsByChannel?.get(ch.id).orEmpty()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CinemaColors.SurfaceGlass, RoundedCornerShape(12.dp))
                        .padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .width(EPG_CHANNEL_COL_WIDTH)
                            .clickable { onTuneChannel(ch.serverId, ch.id, ch.name) }
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${ch.number?.let { "$it · " }.orEmpty()}${ch.name}", color = CinemaColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(ch.currentProgram?.name ?: "Live", color = CinemaColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = {
                            val srv = coordinator.vaultManager.clientForServerId(ch.serverId)?.config
                            coordinator.handoffItem(srv, CastItem.LiveTv(ch.id, ch.number), ch.name, ch.logoUrl.orEmpty())
                        }) { Icon(Icons.Rounded.Cast, "Cast channel", tint = CinemaColors.Accent) }
                        IconButton(onClick = {
                            val client = coordinator.vaultManager.clientForServerId(ch.serverId) ?: return@IconButton
                            scope.launch {
                                runCatching { client.liveTv.setChannelFavorite(ch.id, !ch.isFavorite) }
                                    .onSuccess { fav -> channels = channels.map { if (it.id == ch.id) it.copy(isFavorite = fav) else it } }
                            }
                        }) { Icon(if (ch.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Favorite", tint = CinemaColors.BadgeHdr) }
                    }

                    Row(modifier = Modifier.weight(1f).horizontalScroll(hScroll)) {
                        if (programs.isEmpty()) {
                            Surface(
                                modifier = Modifier.width(totalTimelineWidth.coerceAtMost(240.dp)).clickable { onTuneChannel(ch.serverId, ch.id, ch.name) },
                                shape = RoundedCornerShape(8.dp),
                                color = CinemaColors.SurfaceElevated,
                            ) {
                                Text(stringResource(R.string.cinema_tap_to_tune), color = CinemaColors.TextMuted, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
                            }
                        } else {
                            var cursor = windowStart
                            programs.forEach { prog ->
                                val (pStart, pEnd) = clampProgramRange(prog, windowStart, windowEnd)
                                val gapMin = Duration.between(cursor, pStart).toMinutes().coerceAtLeast(0L)
                                if (gapMin > 0L) Spacer(Modifier.width(EPG_DP_PER_MINUTE * gapMin.toFloat()))
                                val durMin = Duration.between(pStart, pEnd).toMinutes().coerceAtLeast(15L)
                                cursor = if (pEnd.isAfter(cursor)) pEnd else cursor
                                Surface(
                                    modifier = Modifier
                                        .width((EPG_DP_PER_MINUTE * durMin.toFloat()) - 2.dp)
                                        .padding(end = 2.dp)
                                        .clickable { selectedProgram = ch to prog },
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (prog.isLive) CinemaColors.AccentSoft else CinemaColors.SurfaceElevated,
                                ) {
                                    Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                                        Text(prog.name, color = CinemaColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${EPG_TIME_FMT.format(pStart)}–${EPG_TIME_FMT.format(pEnd)}", color = CinemaColors.TextMuted, fontSize = 10.sp, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showWhatsOnSheet) {
        WhatsOnAndScheduleSheet(
            channels = channels,
            programsByChannel = epg?.programsByChannel.orEmpty(),
            onTune = { ch -> onTuneChannel(ch.serverId, ch.id, ch.name) },
            onSelectProgram = { ch, prog -> showWhatsOnSheet = false; selectedProgram = ch to prog },
            onDismiss = { showWhatsOnSheet = false },
        )
    }

    selectedProgram?.let { (ch, prog) ->
        DvrProgramActionDialog(
            channel = ch,
            program = prog,
            dvrApi = coordinator.vaultManager.clientForServerId(ch.serverId)?.liveTvDvr,
            onTuneChannel = { onTuneChannel(ch.serverId, ch.id, ch.name) },
            onResultMessage = { dvrNotice = it },
            onDismiss = { selectedProgram = null },
        )
    }
}

private fun clampProgramRange(prog: LiveTvProgram, windowStart: Instant, windowEnd: Instant): Pair<Instant, Instant> {
    val start = prog.startDateIso?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: windowStart
    val end = prog.endDateIso?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: start.plus(60, ChronoUnit.MINUTES)
    val clampedStart = if (start.isBefore(windowStart)) windowStart else start
    val clampedEnd = if (end.isAfter(windowEnd)) windowEnd else end
    return clampedStart to if (clampedEnd.isAfter(clampedStart)) clampedEnd else clampedStart.plus(30, ChronoUnit.MINUTES)
}
