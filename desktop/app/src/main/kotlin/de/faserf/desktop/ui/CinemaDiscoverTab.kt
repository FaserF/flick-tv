// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopUiState
import de.faserf.desktop.state.buildAuthenticatedStreamUrl

/** Discover / Libraries tab rendering authenticated Jellyfin & Emby items with Play, Cast, and Download actions. */
@Composable
fun CinemaDiscoverTab(state: DesktopUiState, controller: DesktopAppController) {
    if (state.cinemaItems.isEmpty()) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("desk_no_items"), color = DesktopColors.TextPrimary, fontWeight = FontWeight.Medium)
                Text(tr("desk_auth_continue"), color = DesktopColors.TextMuted)
                OutlinedButton(onClick = controller::refreshActiveServer) { Text(tr("desk_refresh")) }
            }
        }
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(state.cinemaItems, key = { "${it.serverId}:${it.id}" }) { item ->
            CinemaMediaItemCard(item = item, state = state, controller = controller)
        }
    }
}

@Composable
fun CinemaMediaItemCard(
    item: MediaItem,
    state: DesktopUiState,
    controller: DesktopAppController,
) {
    val server = state.vault.servers.firstOrNull { it.id == item.serverId } ?: state.vault.activeServer
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(item.name, color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                Text(
                    listOfNotNull(
                        item.serverKind.wireName.uppercase(),
                        item.type,
                        item.productionYear?.toString(),
                        item.overview?.take(80),
                    ).joinToString(" • "),
                    color = DesktopColors.TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (server != null) {
                    OutlinedButton(onClick = {
                        val url = buildAuthenticatedStreamUrl(server, item.id)
                        controller.downloadQueue.enqueue(item.id, item.name, url)
                        controller.navigate(de.faserf.desktop.state.DesktopRoute.CINEMA)
                    }) { Text(tr("desk_cinema_download")) }
                }
                OutlinedButton(onClick = { controller.castVideoItem(item.id) }) { Text(tr("desk_cast")) }
                Button(onClick = {
                    if (server != null) {
                        controller.playVideo(item.name, buildAuthenticatedStreamUrl(server, item.id), tokenHeader = server.token)
                    }
                }) { Text(tr("desk_play")) }
            }
        }
    }
}
