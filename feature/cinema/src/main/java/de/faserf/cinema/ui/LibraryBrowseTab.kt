// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import de.faserf.cinema.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinemaproto.api.AlphaIndexCount
import de.faserf.cinemaproto.api.BrowseQueryOptions
import de.faserf.cinemaproto.api.LibraryFilters
import de.faserf.cinemaproto.api.LibraryView
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaSortBy
import de.faserf.cinemaproto.api.MediaSortOrder
import de.faserf.common.FaserfLogger
import de.faserf.designsystem.components.FaserfEmptyStateCard
import de.faserf.designsystem.components.FaserfGlassChip
import de.faserf.designsystem.components.FaserfGlassChipRow
import de.faserf.designsystem.components.LocalBottomBarInsetDp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class LibraryMode(val label: String) {
    LIBRARY("Library"),
    COLLECTIONS("Collections"),
    PLAYLISTS("Playlists"),
    FOLDERS("Folders"),
}

/**
 * Library browser supporting Movies, Series, Collections, Playlists, Folder view,
 * Shuffle library, Filter/Sort bar, HDR/DV/Codec badges, and alphabetical jump sidebar.
 */
@Composable
fun LibraryBrowseTab(
    coordinator: CinemaSessionCoordinator,
    onOpenItem: (MediaItem) -> Unit,
    onShufflePlay: (MediaItem) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val vault by coordinator.vaultManager.vault.collectAsState()
    var libraries by remember { mutableStateOf<List<LibraryView>>(emptyList()) }
    var selectedLibrary by remember { mutableStateOf<LibraryView?>(null) }
    var mode by remember { mutableStateOf(LibraryMode.LIBRARY) }
    var sortBy by remember { mutableStateOf(MediaSortBy.SORT_NAME) }
    var sortOrder by remember { mutableStateOf(MediaSortOrder.ASCENDING) }
    var unplayedOnly by remember { mutableStateOf(false) }
    var letterFilter by remember { mutableStateOf<String?>(null) }
    var availableFilters by remember { mutableStateOf(LibraryFilters()) }
    var facetState by remember { mutableStateOf(FacetFilterState()) }
    var alphaIndex by remember { mutableStateOf<List<AlphaIndexCount>>(emptyList()) }
    var items by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var contextItem by remember { mutableStateOf<MediaItem?>(null) }

    LaunchedEffect(vault.activeServerId, vault.servers.size) {
        val srv = coordinator.vaultManager.ensureUserIdResolved()
        val client = srv?.let(coordinator.vaultManager::clientFor) ?: run { isLoading = false; return@LaunchedEffect }
        try {
            libraries = client.browse.getLibraries()
            selectedLibrary = libraries.firstOrNull()
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w("LibraryBrowseTab", "Failed loading libraries", ex)
            isLoading = false
        }
    }

    LaunchedEffect(vault.activeServerId, selectedLibrary, mode) {
        val client = coordinator.vaultManager.activeClient() ?: return@LaunchedEffect
        val lib = selectedLibrary
        availableFilters = if (mode == LibraryMode.LIBRARY && lib != null) {
            runCatching { client.personAndFilters.getFilters(parentId = lib.id) }.getOrDefault(LibraryFilters())
        } else {
            LibraryFilters()
        }
    }

    LaunchedEffect(vault.activeServerId, vault.servers.size, selectedLibrary, mode, sortBy, sortOrder, unplayedOnly, letterFilter, facetState) {
        val client = coordinator.vaultManager.activeClient() ?: return@LaunchedEffect
        isLoading = true
        try {
            items = when (mode) {
                LibraryMode.COLLECTIONS -> client.browse.getCollections()
                LibraryMode.PLAYLISTS -> client.browse.getPlaylists()
                LibraryMode.FOLDERS -> selectedLibrary?.let { client.browse.getFolderItems(it.id).items }.orEmpty()
                LibraryMode.LIBRARY -> selectedLibrary?.let { lib ->
                    alphaIndex = runCatching { client.browse.getAlphabeticalIndexCounts(lib.id) }.getOrDefault(emptyList())
                    if (facetState.hasActiveFacets) {
                        client.personAndFilters.queryItemsByFacets(
                            facetState.toQuery(parentId = lib.id, unplayedOnly = unplayedOnly, sortBy = sortBy, sortOrder = sortOrder),
                        ).items
                    } else {
                        client.browse.getLibraryItems(
                            parentId = lib.id,
                            options = BrowseQueryOptions(
                                limit = 80,
                                sortBy = sortBy,
                                sortOrder = sortOrder,
                                filters = if (unplayedOnly) listOf("IsUnplayed") else emptyList(),
                                nameStartsWith = letterFilter,
                            ),
                        ).items
                    }
                }.orEmpty()
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w("LibraryBrowseTab", "Failed loading library items", ex)
        } finally {
            isLoading = false
        }
    }

    var showLibraryMenu by remember { mutableStateOf(false) }
    val activeSourceLabel = if (mode == LibraryMode.LIBRARY) {
        selectedLibrary?.name ?: "Library"
    } else {
        mode.label
    }
    val bottomInset = LocalBottomBarInsetDp.current

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = CinemaColors.SurfaceElevated,
                    modifier = Modifier.clickable { showLibraryMenu = true },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(activeSourceLabel, color = CinemaColors.TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Icon(Icons.Rounded.ArrowDropDown, contentDescription = "Select library", tint = CinemaColors.Accent)
                    }
                }
                DropdownMenu(
                    expanded = showLibraryMenu,
                    onDismissRequest = { showLibraryMenu = false },
                ) {
                    libraries.forEach { lib ->
                        DropdownMenuItem(
                            text = { Text(lib.name) },
                            onClick = {
                                mode = LibraryMode.LIBRARY
                                selectedLibrary = lib
                                letterFilter = null
                                showLibraryMenu = false
                            },
                        )
                    }
                    LibraryMode.entries.filter { it != LibraryMode.LIBRARY }.forEach { m ->
                        DropdownMenuItem(
                            text = { Text(m.label) },
                            onClick = {
                                mode = m
                                showLibraryMenu = false
                            },
                        )
                    }
                }
            }
            FaserfGlassChipRow(modifier = Modifier.weight(1f)) {
                FaserfGlassChip(
                    label = "A–Z",
                    selected = sortBy == MediaSortBy.SORT_NAME,
                    onClick = { sortBy = MediaSortBy.SORT_NAME },
                    accentColor = CinemaColors.Accent,
                )
                FaserfGlassChip(
                    label = stringResource(R.string.cinema_recent),
                    selected = sortBy == MediaSortBy.DATE_CREATED,
                    onClick = { sortBy = MediaSortBy.DATE_CREATED; sortOrder = MediaSortOrder.DESCENDING },
                    accentColor = CinemaColors.Accent,
                )
                FaserfGlassChip(
                    label = stringResource(R.string.cinema_rating),
                    selected = sortBy == MediaSortBy.COMMUNITY_RATING,
                    onClick = { sortBy = MediaSortBy.COMMUNITY_RATING; sortOrder = MediaSortOrder.DESCENDING },
                    accentColor = CinemaColors.Accent,
                )
                FaserfGlassChip(
                    label = stringResource(R.string.cinema_unplayed),
                    selected = unplayedOnly,
                    onClick = { unplayedOnly = !unplayedOnly },
                    accentColor = CinemaColors.Accent,
                )
            }
            IconButton(
                onClick = {
                    val lib = selectedLibrary ?: return@IconButton
                    val client = coordinator.vaultManager.activeClient() ?: return@IconButton
                    scope.launch {
                        runCatching { client.browse.shuffleLibrary(lib.id, limit = 1).firstOrNull() }
                            .getOrNull()?.let(onShufflePlay)
                    }
                },
            ) { Icon(Icons.Rounded.Shuffle, "Shuffle Library", tint = CinemaColors.Accent) }
        }

        if (mode == LibraryMode.LIBRARY) {
            LibraryFacetFilterBar(
                available = availableFilters,
                state = facetState,
                onChange = { facetState = it },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = CinemaColors.Accent)
            }
        } else if (items.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                val hasFilter = letterFilter != null || unplayedOnly
                FaserfEmptyStateCard(
                    title = if (hasFilter) "No matching titles" else "No library items found",
                    icon = Icons.Rounded.VideoLibrary,
                    actionLabel = if (hasFilter) "Clear filters" else null,
                    onAction = if (hasFilter) ({ letterFilter = null; unplayedOnly = false }) else null,
                    accentColor = CinemaColors.Accent,
                    compact = true,
                )
            }
        } else {
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 148.dp),
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = bottomInset + 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(items, key = { "${it.serverId}:${it.id}" }) { item ->
                        CinemaPosterCard(
                            item = item,
                            onClick = { onOpenItem(item) },
                            modifier = Modifier.dpadSelectHoldAndMenu(
                                onShortPress = { onOpenItem(item) },
                                onHoldMenu = { contextItem = item },
                            ),
                        )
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
                                        .onSuccess { items = items.map { cur -> if (cur.id == mediaItem.id) cur.copy(played = watched) else cur } }
                                }
                            },
                            onPlayFromBeginning = { onShufflePlay(it.copy(playbackPositionMs = 0L)) },
                            onToggleWatchlist = { mediaItem ->
                                scope.launch {
                                    val client = coordinator.vaultManager.activeClient() ?: return@launch
                                    runCatching { client.browse.setFavorite(mediaItem.id, !mediaItem.isFavorite) }
                                        .onSuccess { items = items.map { cur -> if (cur.id == mediaItem.id) cur.copy(isFavorite = !mediaItem.isFavorite) else cur } }
                                }
                            },
                        ),
                        onDismiss = { contextItem = null },
                    )
                }
                if (mode == LibraryMode.LIBRARY && alphaIndex.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier.width(28.dp).fillMaxHeight().padding(top = 8.dp, bottom = bottomInset + 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        item {
                            Text(
                                "*",
                                color = if (letterFilter == null) CinemaColors.Accent else CinemaColors.TextMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { letterFilter = null }.padding(vertical = 3.dp),
                            )
                        }
                        items(alphaIndex, key = { it.letter }) { entry ->
                            Text(
                                entry.letter,
                                color = if (letterFilter == entry.letter) CinemaColors.Accent else CinemaColors.TextMuted,
                                fontSize = 11.sp,
                                fontWeight = if (letterFilter == entry.letter) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.clickable { letterFilter = entry.letter }.padding(vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
