package de.faserf.cinema.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import de.faserf.cinema.R
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.requests.SeerrAvailabilityMatch
import de.faserf.cinemaproto.requests.SeerrClient
import de.faserf.cinemaproto.requests.SeerrMediaType
import de.faserf.common.FaserfLogger
import de.faserf.designsystem.components.FaserfEmptyStateCard
import de.faserf.designsystem.components.FaserfGlassChip
import de.faserf.designsystem.components.FaserfGlassSearchBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class ExploreFeed(val label: String) {
    TRENDING("Trending"),
    POPULAR_MOVIES("Movies"),
    POPULAR_TV("Series"),
    ADMIN("Requests & Issues"),
}

/**
 * Explore & Requests tab powered by `SeerrClient` + [SeerrAdminAndIssuesClient]:
 * Trending/Movies/Series catalog with rich detail/request modal (4K + per-season checkboxes)
 * and Admin tab for pending requests (approve/decline) & open issues (resolve).
 */
@Composable
fun ExploreRequestsTab(
    coordinator: CinemaSessionCoordinator,
    onOpenLocalItem: (MediaItem) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val seerr = remember { coordinator.seerrClient() }
    val adminClient = remember { coordinator.seerrAdminClient() }
    var feed by remember { mutableStateOf(ExploreFeed.TRENDING) }
    var query by remember { mutableStateOf("") }
    var matches by remember { mutableStateOf<List<SeerrAvailabilityMatch>>(emptyList()) }
    var pendingRequests by remember { mutableStateOf<List<SeerrPendingRequest>>(emptyList()) }
    var openIssues by remember { mutableStateOf<List<SeerrIssueSummary>>(emptyList()) }
    var modalMatch by remember { mutableStateOf<SeerrAvailabilityMatch?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(seerr, feed, query) {
        if (seerr == null) return@LaunchedEffect
        isLoading = true
        try {
            if (feed == ExploreFeed.ADMIN && query.isBlank()) {
                pendingRequests = adminClient.fetchRequests("pending").getOrDefault(emptyList())
                openIssues = adminClient.fetchIssues().getOrDefault(emptyList())
            } else {
                val seerrPage = when {
                    query.isNotBlank() -> seerr.search(query)
                    feed == ExploreFeed.TRENDING -> seerr.getTrending()
                    feed == ExploreFeed.POPULAR_MOVIES -> seerr.getPopularMovies()
                    else -> seerr.getPopularTv()
                }
                val localItems = coordinator.vaultManager.activeClient()?.let { client ->
                    runCatching { client.browse.getMovies().items + client.browse.getSeries().items }.getOrDefault(emptyList())
                }.orEmpty()
                matches = SeerrClient.matchLibraryAvailability(seerrPage.items, localItems)
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w("ExploreRequestsTab", "Failed loading Seerr catalog", ex)
        } finally {
            isLoading = false
        }
    }

    if (seerr == null) {
        Box(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            FaserfEmptyStateCard(
                title = stringResource(R.string.cinema_configure_seerr_browse),
                icon = Icons.Rounded.Explore,
                accentColor = CinemaColors.Accent,
                compact = true,
            )
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FaserfGlassSearchBar(
                query = query,
                onQueryChange = { query = it },
                onSubmit = {},
                placeholder = stringResource(R.string.cinema_search_catalog),
                isLoading = isLoading,
                accentColor = CinemaColors.Accent,
                modifier = Modifier.weight(1f),
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(ExploreFeed.entries) { item ->
                    FaserfGlassChip(
                        label = item.label,
                        selected = feed == item && query.isBlank(),
                        onClick = { query = ""; feed = item },
                        accentColor = CinemaColors.Accent,
                    )
                }
            }
        }
        statusMsg?.let { Text(it, color = CinemaColors.Accent, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp)) }

        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = CinemaColors.Accent) }
        } else if (feed == ExploreFeed.ADMIN && query.isBlank()) {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { Text("Pending Requests (${pendingRequests.size})", color = CinemaColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                items(pendingRequests, key = { "req-${it.id}" }) { req ->
                    Surface(shape = RoundedCornerShape(12.dp), color = CinemaColors.SurfaceGlass, modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${req.title}${if (req.is4k) " [4K]" else ""}", color = CinemaColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text("${req.mediaType.uppercase()} · by ${req.requestedBy.ifBlank { "User" }}", color = CinemaColors.TextMuted, fontSize = 11.sp)
                            }
                            Button(onClick = {
                                scope.launch {
                                    adminClient.decideRequest(req.id, approve = true)
                                        .onSuccess {
                                            pendingRequests = pendingRequests.filterNot { it.id == req.id }
                                            statusMsg = "Approved ${req.title}"
                                        }
                                        .onFailure { statusMsg = it.message ?: "Approve failed" }
                                }
                            }) { Text(stringResource(R.string.cinema_approve), fontSize = 11.sp) }
                            OutlinedButton(onClick = {
                                scope.launch {
                                    adminClient.decideRequest(req.id, approve = false)
                                        .onSuccess {
                                            pendingRequests = pendingRequests.filterNot { it.id == req.id }
                                            statusMsg = "Declined ${req.title}"
                                        }
                                        .onFailure { statusMsg = it.message ?: "Decline failed" }
                                }
                            }) { Text(stringResource(R.string.cinema_decline), fontSize = 11.sp) }
                        }
                    }
                }
                item { Text("Open Issues (${openIssues.size})", color = CinemaColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(top = 8.dp)) }
                items(openIssues, key = { "iss-${it.id}" }) { issue ->
                    Surface(shape = RoundedCornerShape(12.dp), color = CinemaColors.SurfaceGlass, modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(issue.mediaTitle.ifBlank { "Issue #${issue.id}" }, color = CinemaColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text(issue.message.ifBlank { "Reported issue" }, color = CinemaColors.TextMuted, fontSize = 11.sp, maxLines = 2)
                            }
                            Button(onClick = {
                                scope.launch {
                                    adminClient.resolveIssue(issue.id)
                                        .onSuccess {
                                            openIssues = openIssues.filterNot { it.id == issue.id }
                                            statusMsg = "Resolved issue #${issue.id}"
                                        }
                                        .onFailure { statusMsg = it.message ?: "Resolve failed" }
                                }
                            }) { Text(stringResource(R.string.cinema_resolve), fontSize = 11.sp) }
                        }
                    }
                }
            }
        } else if (matches.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                FaserfEmptyStateCard(
                    title = if (query.isNotBlank()) "No results for \"$query\"" else "Nothing to explore yet",
                    icon = Icons.Rounded.SearchOff,
                    actionLabel = if (query.isNotBlank()) stringResource(R.string.cinema_cancel) else null,
                    onAction = if (query.isNotBlank()) ({ query = "" }) else null,
                    accentColor = CinemaColors.Accent,
                    compact = true,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 160.dp),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(matches, key = { "${it.seerrItem.mediaType}:${it.seerrItem.id}" }) { match ->
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(CinemaColors.SurfaceGlass)
                            .clickable {
                                val local = match.matchedLibraryItems.firstOrNull()
                                if (local != null) onOpenLocalItem(local) else modalMatch = match
                            },
                    ) {
                        val ctx = LocalContext.current
                        AsyncImage(
                            model = CinemaImageSizing.imageRequest(
                                context = ctx,
                                url = match.seerrItem.posterUrl,
                                widthPx = 320,
                                heightPx = 480,
                            ),
                            contentDescription = match.seerrItem.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
                        )
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(match.seerrItem.title, color = CinemaColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Surface(shape = RoundedCornerShape(6.dp), color = if (match.isInLibrary) CinemaColors.AccentSoft else CinemaColors.SurfaceElevated) {
                                Text(match.inlineStatusLabel, color = CinemaColors.TextPrimary, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                            }
                            if (!match.isInLibrary && match.seerrItem.mediaType != SeerrMediaType.PERSON) {
                                Button(onClick = { modalMatch = match }, modifier = Modifier.fillMaxWidth()) {
                                    Text(stringResource(R.string.cinema_request), fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    modalMatch?.let { selected ->
        var is4k by remember(selected) { mutableStateOf(false) }
        val isTv = selected.seerrItem.mediaType == SeerrMediaType.TV
        val seasonChoices = remember(selected) { (1..6).toList() }
        var selectedSeasons by remember(selected) { mutableStateOf(setOf(1)) }
        AlertDialog(
            onDismissRequest = { modalMatch = null },
            containerColor = CinemaColors.SurfaceElevated,
            title = { Text(selected.seerrItem.title, color = CinemaColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    selected.seerrItem.overview?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = CinemaColors.TextMuted, fontSize = 12.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.cinema_request_4k), color = CinemaColors.TextPrimary)
                        Switch(checked = is4k, onCheckedChange = { is4k = it })
                    }
                    if (isTv) {
                        Text(stringResource(R.string.cinema_seasons), color = CinemaColors.TextMuted, fontSize = 12.sp)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(seasonChoices) { sNum ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = sNum in selectedSeasons,
                                        onCheckedChange = { on -> selectedSeasons = if (on) selectedSeasons + sNum else selectedSeasons - sNum },
                                    )
                                    Text("S$sNum", color = CinemaColors.TextPrimary, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val tmdbId = selected.seerrItem.tmdbId ?: selected.seerrItem.id
                    scope.launch {
                        adminClient.submitGranularRequest(
                            mediaType = if (isTv) "tv" else "movie",
                            tmdbId = tmdbId,
                            is4k = is4k,
                            seasons = if (isTv) selectedSeasons.sorted() else emptyList(),
                        ).onSuccess {
                            statusMsg = "Requested ${selected.seerrItem.title}"
                            modalMatch = null
                        }.onFailure {
                            statusMsg = it.message ?: "Request failed"
                        }
                    }
                }) { Text(stringResource(R.string.cinema_request)) }
            },
            dismissButton = { TextButton(onClick = { modalMatch = null }) { Text(stringResource(R.string.cinema_cancel)) } },
        )
    }
}
