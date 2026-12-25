// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinema.state.JellyfinEnhancedClient
import de.faserf.cinemaproto.api.BrowseQueryOptions
import de.faserf.cinemaproto.api.LibraryFilters
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaSortBy
import de.faserf.cinemaproto.api.MediaSortOrder
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

enum class ModularLibraryMode(val title: String) {
    MOVIES("Movies"),
    SERIES("Series"),
    COLLECTIONS("Collections"),
}

private enum class CollectionsSubTab(val label: String) {
    BOXSETS("Collections"),
    PLAYLISTS("Playlists"),
    WATCHLIST("Watchlist"),
    UPCOMING("Upcoming"),
}

/**
 * Modular 10-ft D-Pad-native Jellyfin Enhanced view mounted directly on top tabs
 * (`Movies`, `Series`, `Collections`) with Random/Surprise-Me, Sort, Unplayed,
 * Watchlist, Upcoming Calendar, and fast grid navigation.
 */
@Composable
fun ModularLibraryView(
    mode: ModularLibraryMode,
    coordinator: CinemaSessionCoordinator,
    onOpenItem: (MediaItem) -> Unit,
    onPlayRandom: (MediaItem) -> Unit,
    topContentInset: Dp = 0.dp,
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val vault by coordinator.vaultManager.vault.collectAsState()
    val enhanced = remember(vault.activeServerId, vault.servers) {
        JellyfinEnhancedClient({ coordinator.vaultManager.activeServer })
    }
    val entryFocus = remember { FocusRequester() }

    var sortBy by remember { mutableStateOf(MediaSortBy.DATE_CREATED) }
    var unplayedOnly by remember { mutableStateOf(false) }
    var subTab by remember { mutableStateOf(CollectionsSubTab.BOXSETS) }
    var letterFilter by remember { mutableStateOf<String?>(null) }
    var availableFilters by remember { mutableStateOf(LibraryFilters()) }
    var facetState by remember { mutableStateOf(FacetFilterState()) }
    var items by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var statusText by remember { mutableStateOf("") }
    var contextItem by remember { mutableStateOf<MediaItem?>(null) }
    var infoItem by remember { mutableStateOf<MediaItem?>(null) }

    LaunchedEffect(onBindFocusAction) {
        onBindFocusAction?.invoke { runCatching { entryFocus.requestFocus() } }
    }

    LaunchedEffect(mode, vault.activeServerId, vault.servers.size) {
        if (mode == ModularLibraryMode.COLLECTIONS) {
            availableFilters = LibraryFilters()
            return@LaunchedEffect
        }
        val srv = coordinator.vaultManager.ensureUserIdResolved()
        val client = srv?.let(coordinator.vaultManager::clientFor) ?: return@LaunchedEffect
        val types = if (mode == ModularLibraryMode.SERIES) listOf("Series") else listOf("Movie")
        availableFilters = runCatching { client.personAndFilters.getFilters(includeItemTypes = types) }
            .getOrDefault(LibraryFilters())
    }

    LaunchedEffect(mode, subTab, sortBy, unplayedOnly, letterFilter, facetState, vault.activeServerId, vault.servers.size) {
        isLoading = true
        statusText = ""
        try {
            coordinator.vaultManager.syncFromEcosystemConfig()
            val srv = coordinator.vaultManager.ensureUserIdResolved()
            val client = srv?.let(coordinator.vaultManager::clientFor)
            if (client == null) {
                items = emptyList()
                statusText = "Connect Jellyfin in Settings or Server Vault to browse ${mode.title}."
                return@LaunchedEffect
            }
            val sortOrder = if (sortBy == MediaSortBy.SORT_NAME) MediaSortOrder.ASCENDING else MediaSortOrder.DESCENDING
            val opts = BrowseQueryOptions(
                limit = 80,
                sortBy = sortBy,
                sortOrder = sortOrder,
                filters = if (unplayedOnly) listOf("IsUnplayed") else emptyList(),
                nameStartsWith = letterFilter,
            )
            items = when (mode) {
                ModularLibraryMode.MOVIES -> if (facetState.hasActiveFacets) {
                    client.personAndFilters.queryItemsByFacets(
                        facetState.toQuery(includeItemTypes = listOf("Movie"), unplayedOnly = unplayedOnly, sortBy = sortBy, sortOrder = sortOrder),
                    ).items
                } else {
                    client.browse.getMovies(options = opts).items
                }
                ModularLibraryMode.SERIES -> if (facetState.hasActiveFacets) {
                    client.personAndFilters.queryItemsByFacets(
                        facetState.toQuery(includeItemTypes = listOf("Series"), unplayedOnly = unplayedOnly, sortBy = sortBy, sortOrder = sortOrder),
                    ).items
                } else {
                    client.browse.getSeries(options = opts).items
                }
                ModularLibraryMode.COLLECTIONS -> when (subTab) {
                    CollectionsSubTab.BOXSETS -> client.browse.getCollections()
                    CollectionsSubTab.PLAYLISTS -> client.browse.getPlaylists()
                    CollectionsSubTab.WATCHLIST -> enhanced.fetchWatchlist(40)
                    CollectionsSubTab.UPCOMING -> enhanced.fetchUpcomingEpisodes(30)
                }
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w("ModularLibraryView", "Failed loading ${mode.name}", ex)
            statusText = ex.message ?: "Failed loading ${mode.title}"
        } finally {
            isLoading = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = topContentInset + 10.dp, start = 44.dp, end = 44.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = mode.title,
                color = CinemaColors.TextPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(end = 10.dp),
            )
            if (mode == ModularLibraryMode.COLLECTIONS) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                    items(CollectionsSubTab.entries) { tab ->
                        CinemaTvActionChip(
                            label = tab.label,
                            selected = subTab == tab,
                            modifier = if (tab == CollectionsSubTab.BOXSETS) Modifier.focusRequester(entryFocus) else Modifier,
                            onClick = { subTab = tab },
                        )
                    }
                }
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                    item {
                        CinemaTvActionChip(
                            label = "Recent",
                            selected = sortBy == MediaSortBy.DATE_CREATED,
                            modifier = Modifier.focusRequester(entryFocus),
                            onClick = { sortBy = MediaSortBy.DATE_CREATED },
                        )
                    }
                    item {
                        CinemaTvActionChip(
                            label = "Rating",
                            selected = sortBy == MediaSortBy.COMMUNITY_RATING,
                            onClick = { sortBy = MediaSortBy.COMMUNITY_RATING },
                        )
                    }
                    item {
                        CinemaTvActionChip(
                            label = "A–Z",
                            selected = sortBy == MediaSortBy.SORT_NAME,
                            onClick = { sortBy = MediaSortBy.SORT_NAME },
                        )
                    }
                    item {
                        CinemaTvActionChip(
                            label = "Unplayed",
                            selected = unplayedOnly,
                            onClick = { unplayedOnly = !unplayedOnly },
                        )
                    }
                }
            }
            CinemaTvButton(
                label = "Surprise Me",
                primary = true,
                onClick = {
                    scope.launch {
                        val types = if (mode == ModularLibraryMode.SERIES) listOf("Series") else listOf("Movie")
                        val pick = enhanced.fetchRandomItem(includeTypes = types, unplayedOnly = unplayedOnly)
                        if (pick != null) onPlayRandom(pick)
                        else statusText = "No random item found."
                    }
                },
            )
        }

        if (mode != ModularLibraryMode.COLLECTIONS) {
            LibraryFacetFilterBar(
                available = availableFilters,
                state = facetState,
                onChange = { facetState = it },
            )
            val alpha = remember { listOf("All") + ('A'..'Z').map { it.toString() } }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                items(alpha) { letter ->
                    val target = if (letter == "All") null else letter
                    CinemaTvActionChip(
                        label = letter,
                        selected = letterFilter == target,
                        onClick = { letterFilter = target },
                    )
                }
            }
        }

        if (statusText.isNotBlank()) {
            Text(statusText, color = CinemaColors.TextMuted, fontSize = 13.sp)
        }

        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = CinemaColors.Accent)
            }
        } else if (items.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = statusText.ifBlank { "No items found in ${mode.title}." },
                    color = CinemaColors.TextMuted,
                    fontSize = 14.sp,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 152.dp),
                contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                itemsIndexed(items, key = { _, it -> "${it.serverId}:${it.id}" }) { _, item ->
                    CinemaTvPosterCard(
                        item = item,
                        onClick = { onOpenItem(item) },
                        onLongClick = { contextItem = item },
                    )
                }
            }
        }
    }

    contextItem?.let { target ->
        MediaCardContextMenu(
            item = target,
            actions = MediaContextActions(
                onToggleWatched = { mediaItem, watched ->
                    scope.launch {
                        val client = coordinator.vaultManager.activeClient() ?: return@launch
                        runCatching { client.browse.setPlayed(mediaItem.id, watched) }
                            .onSuccess {
                                items = items.map { cur -> if (cur.id == mediaItem.id) cur.copy(played = watched) else cur }
                            }
                            .onFailure { err -> statusText = err.message ?: "Failed" }
                    }
                },
                onPlayFromBeginning = { onPlayRandom(it.copy(playbackPositionMs = 0L)) },
                onToggleWatchlist = { mediaItem ->
                    scope.launch {
                        val client = coordinator.vaultManager.activeClient() ?: return@launch
                        runCatching { client.browse.setFavorite(mediaItem.id, !mediaItem.isFavorite) }
                            .onSuccess {
                                items = items.map { cur -> if (cur.id == mediaItem.id) cur.copy(isFavorite = !mediaItem.isFavorite) else cur }
                            }
                    }
                },
                onShowFileInfo = { infoItem = it },
                onShufflePlay = { onPlayRandom(it) },
                onReportIssue = { statusText = "Reported issue for ${it.name}" },
            ),
            onDismiss = { contextItem = null },
        )
    }

    infoItem?.let { target ->
        val src = target.mediaSources.firstOrNull()
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { infoItem = null },
            containerColor = CinemaColors.SurfaceElevated,
            title = { Text(target.name, color = CinemaColors.TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    src?.let { s ->
                        val vCodec = s.streams.firstOrNull { it.type.equals("Video", true) }?.codec ?: "-"
                        val aCodec = s.streams.firstOrNull { it.type.equals("Audio", true) }?.codec ?: "-"
                        Text("${s.container?.uppercase() ?: "-"} · $vCodec · $aCodec", color = CinemaColors.TextPrimary, fontSize = 12.sp)
                        s.sizeBytes?.let { bytes -> Text("${bytes / (1024 * 1024)} MB", color = CinemaColors.TextMuted, fontSize = 12.sp) }
                    }
                    Text(target.overview.orEmpty().take(240), color = CinemaColors.TextMuted, fontSize = 12.sp)
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { infoItem = null }) {
                    Text(androidx.compose.ui.res.stringResource(de.faserf.cinema.R.string.cinema_close), color = CinemaColors.Accent)
                }
            },
        )
    }
}
