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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaPerson
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.api.SearchApi
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.i18n.LocalDesktopI18n
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopUiState
import kotlinx.coroutines.launch

/** Real cross-server Cinema search using `SearchApi.searchAcrossServers`. */
@Composable
fun CinemaSearchTab(
    state: DesktopUiState,
    controller: DesktopAppController,
    initialQuery: String = "",
) {
    val i18nBundle = LocalDesktopI18n.current
    val scope = rememberCoroutineScope()
    var searchText by remember(initialQuery) { mutableStateOf(initialQuery) }
    var results by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var people by remember { mutableStateOf<List<MediaPerson>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }

    fun executeSearch() {
        val term = searchText.trim()
        if (term.isEmpty()) return
        val servers = state.vault.servers.filter { it.isAuthenticated }
        if (servers.isEmpty()) {
            status = i18nBundle.get("desk_auth_continue")
            return
        }
        searching = true
        scope.launch {
            runCatching {
                val clients = servers.map { MediaServerApiClient(it, controller.okHttpClient) }
                SearchApi.searchAcrossServers(clients, term, preferredServerId = state.vault.activeServer?.id)
            }.onSuccess { res ->
                results = res.items.map { it.primary }
                people = res.people
                status = i18nBundle.get("desk_search_found", results.size, people.size)
            }.onFailure { err ->
                DesktopLog.w("CinemaSearchTab", err) { "Cross-server search failed" }
                status = err.message.orEmpty()
            }
            searching = false
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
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
                Button(enabled = !searching && searchText.isNotBlank(), onClick = ::executeSearch) {
                    Text(if (searching) tr("desk_loading") else tr("desk_search"))
                }
            }
        }

        if (status.isNotBlank()) {
            Text(status, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.labelSmall)
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(results, key = { "${it.serverId}:${it.id}" }) { item ->
                CinemaMediaItemCard(item = item, state = state, controller = controller)
            }
            if (people.isNotEmpty()) {
                item {
                    Text(tr("desk_people"), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                }
                items(people, key = { "${it.serverId}:${it.id}" }) { person ->
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(person.name, color = DesktopColors.TextPrimary, fontWeight = FontWeight.Medium)
                            person.type?.let { Text(it, color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                }
            }
        }
    }
}
