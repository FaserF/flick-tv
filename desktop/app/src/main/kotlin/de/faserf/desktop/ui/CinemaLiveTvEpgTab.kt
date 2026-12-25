// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import de.faserf.cinemaproto.api.DvrTimer
import de.faserf.cinemaproto.api.EpgGridWindow
import de.faserf.cinemaproto.api.LiveTvChannel
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.i18n.LocalDesktopI18n
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopUiState
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.temporal.ChronoUnit

/** 2D Live TV EPG grid + DVR Timers panel loading channels, programs & recordings via `LiveTvApi` / `LiveTvDvrApi`. */
@Composable
fun CinemaLiveTvEpgTab(state: DesktopUiState, controller: DesktopAppController) {
    val server = state.vault.activeServer
    val i18nBundle = LocalDesktopI18n.current
    val scope = rememberCoroutineScope()
    var channels by remember { mutableStateOf<List<LiveTvChannel>>(emptyList()) }
    var epg by remember { mutableStateOf<EpgGridWindow?>(null) }
    var timers by remember { mutableStateOf<List<DvrTimer>>(emptyList()) }
    var showDvrTimers by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    suspend fun loadEpg() {
        if (server == null || !server.isAuthenticated) {
            status = i18nBundle.get("desk_auth_continue")
            return
        }
        loading = true
        runCatching {
            val client = MediaServerApiClient(server, controller.okHttpClient)
            val chPage = client.liveTv.getChannels(limit = 40)
            channels = chPage.items
            if (chPage.items.isNotEmpty()) {
                val now = Instant.now().truncatedTo(ChronoUnit.MINUTES)
                val end = now.plus(4, ChronoUnit.HOURS)
                epg = client.liveTv.getEpgGridWindow(now.toString(), end.toString(), chPage.items)
            }
            timers = runCatching { client.liveTvDvr.getTimers(isScheduled = true) }.getOrDefault(emptyList())
            status = "${chPage.items.size} ch · ${timers.size} DVR timer(s)"
        }.onFailure { err ->
            DesktopLog.w("CinemaLiveTvEpgTab", err) { "Failed to load Live TV EPG" }
            status = err.message ?: i18nBundle.get("desk_epg_error")
        }
        loading = false
    }

    LaunchedEffect(server?.id, server?.token) {
        if (server?.isAuthenticated == true) loadEpg()
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(tr("desk_live_tv_epg"), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                Text(status.ifBlank { tr("desk_live_tv_hint") }, color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProviderPill("2D Guide", !showDvrTimers) { showDvrTimers = false }
                ProviderPill("DVR Timers (${timers.size})", showDvrTimers) { showDvrTimers = true }
                OutlinedButton(enabled = !loading, onClick = { scope.launch { loadEpg() } }) { Text(tr("desk_refresh")) }
            }
        }

        if (showDvrTimers) {
            if (timers.isEmpty()) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text("No scheduled DVR timers. Click Record on any EPG program to schedule one.", modifier = Modifier.padding(20.dp), color = DesktopColors.TextMuted)
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(timers, key = { it.id.ifBlank { "${it.channelId}:${it.startDateIso}" } }) { timer ->
                        GlassCard(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(timer.name, color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                    Text("${timer.channelName ?: timer.channelId} · ${timer.status.wireName} · ${timer.startDateIso.take(16)}", color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                                }
                                OutlinedButton(enabled = server != null && timer.id.isNotBlank(), onClick = {
                                    scope.launch {
                                        runCatching { MediaServerApiClient(server!!, controller.okHttpClient).liveTvDvr.cancelTimer(timer.id) }
                                            .onSuccess { loadEpg() }
                                            .onFailure { status = "Cancel failed: ${it.message}" }
                                    }
                                }) { Text(tr("desk_cancel")) }
                            }
                        }
                    }
                }
            }
            return@Column
        }

        if (channels.isEmpty()) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(if (loading) tr("desk_loading") else tr("desk_live_tv_hint"), modifier = Modifier.padding(20.dp), color = DesktopColors.TextMuted)
            }
            return@Column
        }

        val hScroll = rememberScrollState()
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(channels, key = { it.id }) { ch ->
                val programs = epg?.programsByChannel?.get(ch.id).orEmpty()
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(modifier = Modifier.width(170.dp)) {
                            Text(listOfNotNull(ch.number, ch.name).joinToString(" "), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(ch.currentProgram?.name ?: ch.channelType.orEmpty(), color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Row(modifier = Modifier.weight(1f).horizontalScroll(hScroll), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (programs.isEmpty()) {
                                Surface(shape = RoundedCornerShape(8.dp), color = DesktopColors.SurfaceElevated, border = BorderStroke(1.dp, DesktopColors.Border)) {
                                    Text(ch.currentProgram?.name ?: tr("desk_live_now"), modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                                }
                            } else {
                                for (prog in programs.take(6)) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (prog.isLive) DesktopColors.Accent.copy(alpha = 0.2f) else DesktopColors.SurfaceElevated,
                                        border = BorderStroke(1.dp, if (prog.isLive) DesktopColors.Accent else DesktopColors.Border),
                                        modifier = Modifier.width(190.dp),
                                    ) {
                                        Row(modifier = Modifier.padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(prog.name, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(prog.startDateIso?.substringAfter("T")?.take(5).orEmpty(), color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                                            }
                                            if (server != null && prog.startDateIso != null && prog.endDateIso != null) {
                                                TextButton(onClick = {
                                                    scope.launch {
                                                        runCatching {
                                                            val client = MediaServerApiClient(server, controller.okHttpClient)
                                                            client.liveTvDvr.createTimer(
                                                                DvrTimer(
                                                                    name = prog.name,
                                                                    channelId = ch.id,
                                                                    channelName = ch.name,
                                                                    programId = prog.id,
                                                                    startDateIso = prog.startDateIso!!,
                                                                    endDateIso = prog.endDateIso!!,
                                                                ),
                                                            )
                                                        }.onSuccess {
                                                            status = "Scheduled DVR: ${prog.name}"
                                                            loadEpg()
                                                        }.onFailure { err -> status = "DVR failed: ${err.message}" }
                                                    }
                                                }) { Text("Rec") }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Button(onClick = {
                            if (server != null) {
                                val tuneUrl = MediaServerApiClient(server, controller.okHttpClient).liveTv.buildTuneUrl(ch.id)
                                controller.playVideo(ch.name, tuneUrl, tokenHeader = server.token)
                            }
                        }) { Text(tr("desk_watch")) }
                    }
                }
            }
        }
    }
}
