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

/** 2D Live TV EPG grid loading channels & programs via `LiveTvApi` with instant MPV tuning. */
@Composable
fun CinemaLiveTvEpgTab(state: DesktopUiState, controller: DesktopAppController) {
    val server = state.vault.activeServer
    val i18nBundle = LocalDesktopI18n.current
    val scope = rememberCoroutineScope()
    var channels by remember { mutableStateOf<List<LiveTvChannel>>(emptyList()) }
    var epg by remember { mutableStateOf<EpgGridWindow?>(null) }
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
            status = "${chPage.items.size} ch"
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
            OutlinedButton(enabled = !loading, onClick = { scope.launch { loadEpg() } }) { Text(tr("desk_refresh")) }
        }

        if (channels.isEmpty()) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (loading) tr("desk_loading") else tr("desk_live_tv_hint"),
                    modifier = Modifier.padding(20.dp),
                    color = DesktopColors.TextMuted,
                )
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
                            Text(
                                text = listOfNotNull(ch.number, ch.name).joinToString(" "),
                                color = DesktopColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = ch.currentProgram?.name ?: ch.channelType.orEmpty(),
                                color = DesktopColors.TextMuted,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(
                            modifier = Modifier.weight(1f).horizontalScroll(hScroll),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (programs.isEmpty()) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = DesktopColors.SurfaceElevated,
                                    border = BorderStroke(1.dp, DesktopColors.Border),
                                ) {
                                    Text(
                                        text = ch.currentProgram?.name ?: tr("desk_live_now"),
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        color = DesktopColors.TextMuted,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            } else {
                                for (prog in programs.take(6)) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (prog.isLive) DesktopColors.Accent.copy(alpha = 0.2f) else DesktopColors.SurfaceElevated,
                                        border = BorderStroke(1.dp, if (prog.isLive) DesktopColors.Accent else DesktopColors.Border),
                                        modifier = Modifier.width(180.dp),
                                    ) {
                                        Column(modifier = Modifier.padding(8.dp)) {
                                            Text(
                                                text = prog.name,
                                                color = DesktopColors.TextPrimary,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = prog.startDateIso?.substringAfter("T")?.take(5).orEmpty(),
                                                color = DesktopColors.TextMuted,
                                                style = MaterialTheme.typography.labelSmall,
                                            )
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
