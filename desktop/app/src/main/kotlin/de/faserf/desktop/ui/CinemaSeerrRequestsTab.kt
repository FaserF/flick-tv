// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import de.faserf.cinemaproto.requests.SeerrClient
import de.faserf.cinemaproto.requests.SeerrItem
import de.faserf.cinemaproto.requests.SeerrMediaDetails
import de.faserf.cinemaproto.requests.SeerrMediaType
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.i18n.LocalDesktopI18n
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopUiState
import kotlinx.coroutines.launch

/** Seerr catalog & request tab supporting 1080p, 4K, and per-season TV requests. */
@Composable
fun CinemaSeerrRequestsTab(state: DesktopUiState, controller: DesktopAppController) {
    val i18nBundle = LocalDesktopI18n.current
    val scope = rememberCoroutineScope()
    val seerrUrl = remember(state.preferences.seerrBaseUrl) {
        state.preferences.seerrBaseUrl.ifBlank {
            controller.pluginHost.state.value.configs["seerr"]?.options?.get("server_url")?.toString().orEmpty()
        }
    }
    val seerrKey = remember {
        controller.pluginHost.getPluginSecret("seerr", "api_key")
            .ifBlank { controller.getSecret("seerr_api_key") }
    }
    val client = remember(seerrUrl, seerrKey) {
        if (seerrUrl.isNotBlank()) SeerrClient(seerrUrl, apiKey = seerrKey.ifBlank { null }, httpClient = controller.okHttpClient) else null
    }

    var query by remember { mutableStateOf("") }
    var items by remember { mutableStateOf<List<SeerrItem>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var selectedTvDetails by remember { mutableStateOf<SeerrMediaDetails?>(null) }

    suspend fun loadTrending() {
        val c = client ?: return
        runCatching { c.getTrending().items }
            .onSuccess { items = it; status = "${it.size} items" }
            .onFailure { err ->
                DesktopLog.w("CinemaSeerrTab", err) { "Seerr trending failed" }
                status = err.message.orEmpty()
            }
    }

    LaunchedEffect(client) { if (client != null) loadTrending() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(tr("desk_seerr_requests"), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
        if (client == null) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(tr("desk_seerr_hint"), modifier = Modifier.padding(20.dp), color = DesktopColors.TextMuted)
            }
            return@Column
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(tr("desk_seerr_search_hint")) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = {
                scope.launch {
                    if (query.isBlank()) loadTrending()
                    else runCatching { client.search(query.trim()).items }
                        .onSuccess { items = it; status = "${it.size} results" }
                        .onFailure { status = it.message.orEmpty() }
                }
            }) { Text(tr("desk_search")) }
        }
        if (status.isNotBlank()) Text(status, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.labelSmall)

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { "${it.mediaType.wireName}:${it.id}" }) { item ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(item.title, color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text(
                                listOfNotNull(item.mediaType.wireName.uppercase(), item.year?.toString(), item.status.label).joinToString(" • "),
                                color = DesktopColors.TextMuted,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (item.mediaType == SeerrMediaType.MOVIE) {
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        runCatching { client.requestMovieOneClick(item.tmdbId ?: item.id, is4k = false) }
                                            .onSuccess { status = i18nBundle.get("desk_seerr_requested", item.title, "1080p") }
                                            .onFailure { status = it.message.orEmpty() }
                                    }
                                }) { Text("1080p") }
                                Button(onClick = {
                                    scope.launch {
                                        runCatching { client.requestMovieOneClick(item.tmdbId ?: item.id, is4k = true) }
                                            .onSuccess { status = i18nBundle.get("desk_seerr_requested", item.title, "4K") }
                                            .onFailure { status = it.message.orEmpty() }
                                    }
                                }) { Text("4K") }
                            } else if (item.mediaType == SeerrMediaType.TV) {
                                Button(onClick = {
                                    scope.launch {
                                        runCatching { client.getTvDetails(item.tmdbId ?: item.id) }
                                            .onSuccess { selectedTvDetails = it }
                                            .onFailure { status = it.message.orEmpty() }
                                    }
                                }) { Text(tr("desk_seerr_seasons")) }
                            }
                        }
                    }
                }
            }
        }
    }

    selectedTvDetails?.let { details ->
        var chosen by remember(details) { mutableStateOf(details.seasons.filter { it.seasonNumber > 0 }.map { it.seasonNumber }.toSet()) }
        var is4k by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { selectedTvDetails = null },
            title = { Text(details.item.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (season in details.seasons.filter { it.seasonNumber > 0 }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = season.seasonNumber in chosen,
                                onCheckedChange = { checked ->
                                    chosen = if (checked) chosen + season.seasonNumber else chosen - season.seasonNumber
                                },
                            )
                            Text("${season.name} (${season.episodeCount} ep) • ${season.status.label}")
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = is4k, onCheckedChange = { is4k = it })
                        Text("4K")
                    }
                }
            },
            confirmButton = {
                Button(enabled = chosen.isNotEmpty() && client != null, onClick = {
                    val tmdb = details.item.tmdbId ?: details.item.id
                    val selected = chosen.sorted()
                    selectedTvDetails = null
                    scope.launch {
                        runCatching { client!!.requestTvSeasons(tmdb, selected, is4k = is4k) }
                            .onSuccess { status = i18nBundle.get("desk_seerr_requested", details.item.title, if (is4k) "4K" else "1080p") }
                            .onFailure { status = it.message.orEmpty() }
                    }
                }) { Text(tr("desk_seerr_submit")) }
            },
            dismissButton = { TextButton(onClick = { selectedTvDetails = null }) { Text(tr("desk_close")) } },
        )
    }
}
