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
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import de.faserf.cinemaproto.api.BrowseQueryOptions
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.api.SearchApi
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopUiState
import de.faserf.desktop.state.buildAuthenticatedStreamUrl
import kotlinx.coroutines.launch

/**
 * Super-Media-Hub `For You` tab featuring Continue Watching, Next Up, personalized For You picks,
 * and inline AI / Cross-Server Search across all configured Jellyfin & Emby servers.
 */
@Composable
fun CinemaDiscoverTab(state: DesktopUiState, controller: DesktopAppController) {
    val scope = rememberCoroutineScope()
    var aiQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var nextUp by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var forYouPicks by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var selectedDetail by remember { mutableStateOf<MediaItem?>(null) }
    var searchStatus by remember { mutableStateOf("") }

    val server = state.vault.activeServer
    LaunchedEffect(server?.id, server?.token) {
        if (server != null && server.isAuthenticated) {
            runCatching {
                val client = MediaServerApiClient(server, controller.okHttpClient)
                nextUp = client.browse.getNextUp(limit = 12)
                forYouPicks = client.browse.getMovies(options = BrowseQueryOptions(limit = 12)).items
            }.onFailure { err ->
                DesktopLog.d("CinemaDiscoverTab") { "NextUp/ForYou load skipped: ${err.message}" }
            }
        }
    }

    fun runAiCrossSearch() {
        val q = aiQuery.trim()
        if (q.isEmpty()) {
            searchResults = emptyList()
            searchStatus = ""
            return
        }
        val servers = state.vault.servers.filter { it.isAuthenticated }
        if (servers.isEmpty()) return
        scope.launch {
            searchStatus = "Searching across ${servers.size} server(s)..."
            runCatching {
                val clients = servers.map { MediaServerApiClient(it, controller.okHttpClient) }
                SearchApi.searchAcrossServers(clients, q, preferredServerId = state.vault.activeServer?.id)
            }.onSuccess { res ->
                searchResults = res.items.map { it.primary }
                searchStatus = "Found ${searchResults.size} matches for \"$q\""
            }.onFailure { err ->
                searchStatus = "Search failed: ${err.message}"
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = aiQuery,
                    onValueChange = { aiQuery = it },
                    placeholder = { Text("AI & Cross-Server Search (movies, shows, actors, moods)...") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = ::runAiCrossSearch) { Text(tr("desk_search")) }
                if (searchResults.isNotEmpty()) {
                    OutlinedButton(onClick = { aiQuery = ""; searchResults = emptyList(); searchStatus = "" }) { Text(tr("desk_clear")) }
                }
            }
        }

        if (searchStatus.isNotBlank()) {
            Text(searchStatus, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.labelSmall)
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (searchResults.isNotEmpty()) {
                item {
                    Text("AI / Cross-Server Results (${searchResults.size})", color = DesktopColors.Accent, fontWeight = FontWeight.SemiBold)
                }
                items(searchResults, key = { "sr:${it.serverId}:${it.id}" }) { item ->
                    CinemaMediaItemCard(item = item, state = state, controller = controller, onInspect = { selectedDetail = item })
                }
            }

            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Continue Watching (${state.cinemaItems.size})", color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                    OutlinedButton(onClick = controller::refreshActiveServer) { Text(tr("desk_refresh")) }
                }
            }
            if (state.cinemaItems.isEmpty()) {
                item {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(tr("desk_no_items"), color = DesktopColors.TextPrimary, fontWeight = FontWeight.Medium)
                            Text(tr("desk_auth_continue"), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            } else {
                items(state.cinemaItems, key = { "cw:${it.serverId}:${it.id}" }) { item ->
                    CinemaMediaItemCard(item = item, state = state, controller = controller, onInspect = { selectedDetail = item })
                }
            }

            if (nextUp.isNotEmpty()) {
                item {
                    Text("Next Up (${nextUp.size})", color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                }
                items(nextUp, key = { "nu:${it.serverId}:${it.id}" }) { item ->
                    CinemaMediaItemCard(item = item, state = state, controller = controller, onInspect = { selectedDetail = item })
                }
            }

            if (forYouPicks.isNotEmpty()) {
                item {
                    Text("For You Recommendations (${forYouPicks.size})", color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                }
                items(forYouPicks.take(8), key = { "fy:${it.serverId}:${it.id}" }) { item ->
                    CinemaMediaItemCard(item = item, state = state, controller = controller, onInspect = { selectedDetail = item })
                }
            }
        }
    }

    selectedDetail?.let { item ->
        CinemaItemDetailDialog(item = item, state = state, controller = controller, onDismiss = { selectedDetail = null })
    }
}

@Composable
fun CinemaMediaItemCard(
    item: MediaItem,
    state: DesktopUiState,
    controller: DesktopAppController,
    onInspect: (() -> Unit)? = null,
) {
    val server = state.vault.servers.firstOrNull { it.id == item.serverId } ?: state.vault.activeServer
    GlassCard(modifier = Modifier.fillMaxWidth(), onClick = onInspect) {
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
                        item.communityRating?.let { "★ ${"%.1f".format(it)}" },
                        item.overview?.take(80),
                    ).joinToString(" • "),
                    color = DesktopColors.TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (onInspect != null) {
                    OutlinedButton(onClick = onInspect) { Text("Details") }
                }
                if (server != null) {
                    OutlinedButton(onClick = {
                        val url = buildAuthenticatedStreamUrl(server, item.id)
                        controller.downloadQueue.enqueue(item.id, item.name, url)
                    }) { Text(tr("desk_cinema_download")) }
                }
                OutlinedButton(onClick = { controller.castVideoItem(item.id) }) { Text(tr("desk_cast")) }
                Button(onClick = {
                    if (server != null) {
                        controller.playVideo(
                            title = item.name,
                            streamUrl = buildAuthenticatedStreamUrl(server, item.id),
                            startSeconds = item.playbackPositionMs / 1000.0,
                            tokenHeader = server.token,
                            mediaItemId = item.id,
                        )
                    }
                }) { Text(tr("desk_play")) }
            }
        }
    }
}
