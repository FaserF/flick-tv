// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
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
import de.faserf.cinemaproto.api.BrowseQueryOptions
import de.faserf.cinemaproto.api.EditableItemDto
import de.faserf.cinemaproto.api.LibraryView
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.api.MediaSortBy
import de.faserf.cinemaproto.api.MediaSortOrder
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopUiState
import de.faserf.desktop.state.buildAuthenticatedStreamUrl
import kotlinx.coroutines.launch

private enum class CinemaLibrarySection(val label: String) {
    MOVIES("Movies"),
    SERIES("Series"),
    COLLECTIONS("Collections"),
    PLAYLISTS("Playlists"),
    FOLDERS("Folders"),
}

/**
 * Full Cinema Library browser supporting Movies, Series, Collections, Playlists, Folders,
 * sorting, filtering, shuffle playback, and rich Item Detail with multi-version, ratings, cast,
 * trailers, Seerr shortcut, and live Metadata Editor.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CinemaLibraryTab(state: DesktopUiState, controller: DesktopAppController) {
    val server = state.vault.activeServer
    val scope = rememberCoroutineScope()
    var section by remember { mutableStateOf(CinemaLibrarySection.MOVIES) }
    var sortBy by remember { mutableStateOf(MediaSortBy.SORT_NAME) }
    var filterMode by remember { mutableStateOf("all") }
    var libraries by remember { mutableStateOf<List<LibraryView>>(emptyList()) }
    var selectedFolderId by remember { mutableStateOf<String?>(null) }
    var items by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var detailItem by remember { mutableStateOf<MediaItem?>(null) }

    suspend fun loadSection() {
        if (server == null || !server.isAuthenticated) {
            status = "Authenticate server to browse libraries"
            return
        }
        loading = true
        runCatching {
            val client = MediaServerApiClient(server, controller.okHttpClient)
            val filters = when (filterMode) {
                "unplayed" -> listOf("IsUnplayed")
                "favorites" -> listOf("IsFavorite")
                else -> emptyList()
            }
            val opts = BrowseQueryOptions(
                limit = 60,
                sortBy = sortBy,
                sortOrder = if (sortBy == MediaSortBy.SORT_NAME) MediaSortOrder.ASCENDING else MediaSortOrder.DESCENDING,
                filters = filters,
            )
            when (section) {
                CinemaLibrarySection.MOVIES -> client.browse.getMovies(options = opts).items
                CinemaLibrarySection.SERIES -> client.browse.getSeries(options = opts).items
                CinemaLibrarySection.COLLECTIONS -> client.browse.getCollections(limit = 60)
                CinemaLibrarySection.PLAYLISTS -> client.browse.getPlaylists(limit = 60)
                CinemaLibrarySection.FOLDERS -> {
                    val libs = client.browse.getLibraries()
                    libraries = libs
                    val folderId = selectedFolderId ?: libs.firstOrNull()?.id
                    selectedFolderId = folderId
                    if (folderId != null) client.browse.getFolderItems(folderId, limit = 60).items else emptyList()
                }
            }
        }.onSuccess { loaded ->
            items = loaded
            status = "${loaded.size} item(s) in ${section.label}"
        }.onFailure { err ->
            DesktopLog.w("CinemaLibraryTab", err) { "Library load failed" }
            status = err.message.orEmpty()
        }
        loading = false
    }

    LaunchedEffect(server?.id, section, sortBy, filterMode, selectedFolderId) { loadSection() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CinemaLibrarySection.entries.forEach { sec ->
                ProviderPill(sec.label, section == sec) { section = sec }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ProviderPill("Sort: Name", sortBy == MediaSortBy.SORT_NAME) { sortBy = MediaSortBy.SORT_NAME }
            ProviderPill("Newest", sortBy == MediaSortBy.DATE_CREATED) { sortBy = MediaSortBy.DATE_CREATED }
            ProviderPill("Rating", sortBy == MediaSortBy.COMMUNITY_RATING) { sortBy = MediaSortBy.COMMUNITY_RATING }
            ProviderPill("Year", sortBy == MediaSortBy.PREMIERE_DATE) { sortBy = MediaSortBy.PREMIERE_DATE }
            ProviderPill("All", filterMode == "all") { filterMode = "all" }
            ProviderPill("Unplayed", filterMode == "unplayed") { filterMode = "unplayed" }
            ProviderPill("Favorites", filterMode == "favorites") { filterMode = "favorites" }
            OutlinedButton(
                enabled = items.isNotEmpty() && server != null,
                onClick = {
                    val pick = items.randomOrNull() ?: return@OutlinedButton
                    controller.playVideo(pick.name, buildAuthenticatedStreamUrl(server!!, pick.id), tokenHeader = server.token, mediaItemId = pick.id)
                },
            ) { Text("Shuffle Play") }
        }

        if (section == CinemaLibrarySection.FOLDERS && libraries.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                libraries.forEach { lib ->
                    ProviderPill(lib.name, selectedFolderId == lib.id) { selectedFolderId = lib.id }
                }
            }
        }

        if (status.isNotBlank()) {
            Text(if (loading) "Loading..." else status, color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { "${it.serverId}:${it.id}" }) { item ->
                CinemaMediaItemCard(item = item, state = state, controller = controller, onInspect = { detailItem = item })
            }
        }
    }

    detailItem?.let { item ->
        CinemaItemDetailDialog(item = item, state = state, controller = controller, onDismiss = { detailItem = null })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CinemaItemDetailDialog(
    item: MediaItem,
    state: DesktopUiState,
    controller: DesktopAppController,
    onDismiss: () -> Unit,
) {
    val server = state.vault.servers.firstOrNull { it.id == item.serverId } ?: state.vault.activeServer
    val scope = rememberCoroutineScope()
    var fullItem by remember(item.id) { mutableStateOf(item) }
    var editingMeta by remember { mutableStateOf(false) }
    var editTitle by remember(item.id) { mutableStateOf(item.name) }
    var editOverview by remember(item.id) { mutableStateOf(item.overview.orEmpty()) }
    var metaStatus by remember { mutableStateOf("") }

    LaunchedEffect(item.id, server?.id) {
        if (server != null && server.isAuthenticated) {
            runCatching { MediaServerApiClient(server, controller.okHttpClient).browse.getItemDetails(item.id) }
                .onSuccess {
                    fullItem = it
                    editTitle = it.name
                    editOverview = it.overview.orEmpty()
                }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(fullItem.name, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val ratings = listOfNotNull(
                    fullItem.productionYear?.toString(),
                    fullItem.officialRating,
                    fullItem.communityRating?.let { "IMDb/TMDb ★ ${"%.1f".format(it)}" },
                    fullItem.criticRating?.let { "Critics ${it.toInt()}%" },
                ).joinToString(" · ")
                if (ratings.isNotBlank()) Text(ratings, color = DesktopColors.Accent, style = MaterialTheme.typography.labelMedium)
                fullItem.overview?.takeIf { it.isNotBlank() }?.let {
                    Text(it, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodySmall)
                }

                if (fullItem.mediaSources.size > 1) {
                    Text("Versions (${fullItem.mediaSources.size})", color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        fullItem.mediaSources.forEach { src ->
                            OutlinedButton(onClick = {
                                if (server != null) {
                                    controller.playVideo(
                                        title = "${fullItem.name} (${src.name ?: src.container.orEmpty()})",
                                        streamUrl = buildAuthenticatedStreamUrl(server, fullItem.id) + "&MediaSourceId=${src.id}",
                                        tokenHeader = server.token,
                                        mediaItemId = fullItem.id,
                                    )
                                    onDismiss()
                                }
                            }) { Text(src.name ?: src.container ?: src.id) }
                        }
                    }
                }

                if (fullItem.people.isNotEmpty()) {
                    Text("Cast & Crew", color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        fullItem.people.take(8).forEach { p ->
                            Text("${p.name}${p.role?.let { " ($it)" }.orEmpty()}", color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                if (fullItem.remoteTrailers.isNotEmpty()) {
                    OutlinedButton(onClick = {
                        controller.playVideo("${fullItem.name} — Trailer", fullItem.remoteTrailers.first())
                        onDismiss()
                    }) { Text("Play Trailer") }
                }

                HorizontalDivider(color = DesktopColors.Border)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { editingMeta = !editingMeta }) {
                        Text(if (editingMeta) "Hide Metadata Editor" else "Edit Metadata")
                    }
                }
                if (editingMeta) {
                    OutlinedTextField(value = editTitle, onValueChange = { editTitle = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = editOverview, onValueChange = { editOverview = it }, label = { Text("Overview") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                    Button(enabled = server != null, onClick = {
                        scope.launch {
                            runCatching {
                                val api = MediaServerApiClient(server!!, controller.okHttpClient).metadataEdit
                                val existing = runCatching { api.getEditableItem(fullItem.id) }.getOrElse { EditableItemDto(id = fullItem.id, name = editTitle) }
                                api.updateItemMetadata(existing.copy(name = editTitle.trim(), overview = editOverview.trim()))
                            }.onSuccess {
                                metaStatus = "Metadata saved to server"
                                fullItem = fullItem.copy(name = editTitle.trim(), overview = editOverview.trim())
                            }.onFailure { err ->
                                metaStatus = "Save failed: ${err.message}"
                            }
                        }
                    }) { Text("Save Metadata") }
                }
                if (metaStatus.isNotBlank()) Text(metaStatus, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.labelSmall)
            }
        },
        confirmButton = {
            Button(enabled = server != null, onClick = {
                controller.playVideo(fullItem.name, buildAuthenticatedStreamUrl(server!!, fullItem.id), tokenHeader = server.token, mediaItemId = fullItem.id)
                onDismiss()
            }) { Text(tr("desk_play")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("desk_close")) } },
    )
}
