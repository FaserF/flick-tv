package de.faserf.desktop.ui

import de.faserf.desktop.i18n.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopUiState
import java.util.UUID

private enum class CinemaTab(val label: String) {
    DISCOVER("Discover"),
    LIBRARIES("Libraries"),
    LIVE_TV("Live TV EPG"),
    REQUESTS("Requests"),
    DOWNLOADS("Downloads"),
    SEARCH("Search"),
}

/** Cinema Super-App view: Discover, Libraries, Live TV EPG, Seerr Requests, Downloads, Search, and Cast. */
@Composable
fun CinemaView(state: DesktopUiState, controller: DesktopAppController) {
    var tab by remember { mutableStateOf(CinemaTab.DISCOVER) }
    var serverUrl by remember { mutableStateOf("") }
    var serverName by remember { mutableStateOf("Jellyfin") }
    var searchText by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SectionHeader(
            title = "Cinema",
            subtitle = state.vault.activeServer?.let { "${it.name} (${it.kind.wireName.uppercase()})" }
                ?: "Add a Jellyfin or Emby server to browse libraries, Live TV, and Seerr requests",
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (t in CinemaTab.entries) {
                ProviderPill(label = t.label, selected = tab == t, onClick = { tab = t })
            }
        }

        if (state.vault.servers.isEmpty()) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tr("desk_connect_server"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = serverName,
                            onValueChange = { serverName = it },
                            label = { Text(tr("desk_name")) },
                            singleLine = true,
                            modifier = Modifier.weight(0.3f),
                        )
                        OutlinedTextField(
                            value = serverUrl,
                            onValueChange = { serverUrl = it },
                            label = { Text(tr("desk_server_url")) },
                            singleLine = true,
                            modifier = Modifier.weight(0.7f),
                        )
                        Button(onClick = {
                            if (serverUrl.isNotBlank()) {
                                controller.addOrUpdateServer(
                                    MediaServerConfig(
                                        id = UUID.randomUUID().toString(),
                                        name = serverName.trim().ifBlank { "Media Server" },
                                        kind = MediaServerKind.JELLYFIN,
                                        baseUrls = listOf(serverUrl.trim()),
                                    ),
                                )
                                serverUrl = ""
                            }
                        }) { Text(tr("desk_add")) }
                    }
                }
            }
        }

        when (tab) {
            CinemaTab.DISCOVER, CinemaTab.LIBRARIES -> {
                if (state.cinemaItems.isEmpty()) {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(tr("desk_no_items"), color = DesktopColors.TextPrimary, fontWeight = FontWeight.Medium)
                            Text(tr("desk_auth_continue"), color = DesktopColors.TextMuted)
                            OutlinedButton(onClick = controller::refreshActiveServer) { Text(tr("desk_refresh")) }
                        }
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(state.cinemaItems, key = { "${it.serverId}:${it.id}" }) { item ->
                            GlassCard(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.name, color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            listOfNotNull(item.type, item.productionYear?.toString(), item.overview?.take(80)).joinToString(" • "),
                                            color = DesktopColors.TextMuted,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(onClick = { controller.castVideoItem(item.id) }) { Text("Cast") }
                                        Button(onClick = {
                                            val base = state.vault.activeServer?.primaryBaseUrl.orEmpty()
                                            controller.playVideo(item.name, "$base/Videos/${item.id}/stream")
                                        }) { Text(tr("desk_play")) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            CinemaTab.LIVE_TV -> GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr("desk_live_tv_epg"), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                    Text(tr("desk_live_tv_hint"), color = DesktopColors.TextMuted)
                }
            }
            CinemaTab.REQUESTS -> GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr("desk_seerr_requests"), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                    Text(tr("desk_seerr_hint"), color = DesktopColors.TextMuted)
                }
            }
            CinemaTab.DOWNLOADS -> GlassCard(modifier = Modifier.fillMaxWidth()) {
                val cap = controller.downloads.capacity(controller.downloads.tempDirectory)
                Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr("desk_offline_downloads"), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                    Text("Directory: ${controller.downloads.tempDirectory}", color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                    if (cap != null) {
                        Text("Free space: ${cap.available / (1024 * 1024 * 1024)} GB / ${cap.total / (1024 * 1024 * 1024)} GB", color = DesktopColors.AccentSecondary)
                    }
                }
            }
            CinemaTab.SEARCH -> GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = searchText,
                        onValueChange = { searchText = it },
                        label = { Text(tr("desk_cross_search_hint")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = controller::refreshActiveServer) { Text(tr("desk_search")) }
                }
            }
        }
    }
}
