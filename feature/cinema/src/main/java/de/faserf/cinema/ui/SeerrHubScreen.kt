// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import de.faserf.designsystem.components.FaserfGlassSearchBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import de.faserf.common.ui.TvTextFieldKeyPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import coil.compose.AsyncImage
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinema.state.JellyfinEnhancedClient
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.requests.SeerrAvailabilityMatch
import de.faserf.cinemaproto.requests.SeerrClient
import de.faserf.cinemaproto.requests.SeerrMediaType
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

enum class SeerrHubSection(val label: String) {
    TRENDING("Trending"),
    MOVIES("Movies"),
    SERIES("Series"),
    UPCOMING("Upcoming"),
    REQUESTS("Requests"),
    ISSUES("Issues"),
}

/**
 * First-class native Seerr Hub for Android TV (10-ft D-Pad) and Phone.
 * Reactively watches `CinemaVaultManager` + `EcosystemConfigStore` so credentials
 * hydrated via Media Hub SSO take effect immediately without restarting the screen.
 */
@Composable
fun SeerrHubScreen(
    coordinator: CinemaSessionCoordinator,
    onOpenLocalItem: (MediaItem) -> Unit,
    onPlayStreamHub: (title: String, streamUrl: String) -> Unit = { _, _ -> },
    topContentInset: Dp = 0.dp,
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vault by coordinator.vaultManager.vault.collectAsState()
    val ecoCfg by remember(context) { EcosystemConfigStore.get(context).state }.collectAsState()
    val seerr = remember(vault.activeServerId, vault.servers, ecoCfg.seerrUrl, ecoCfg.seerrApiKey) {
        coordinator.seerrClient()
    }
    val adminClient = remember(vault.activeServerId, vault.servers, ecoCfg.seerrUrl, ecoCfg.seerrApiKey) {
        coordinator.seerrAdminClient()
    }
    val enhanced = remember(vault.activeServerId, vault.servers) {
        JellyfinEnhancedClient({ coordinator.vaultManager.activeServer })
    }
    val entryFocus = remember { FocusRequester() }

    var section by remember { mutableStateOf(SeerrHubSection.TRENDING) }
    var query by remember { mutableStateOf("") }
    var matches by remember { mutableStateOf<List<SeerrAvailabilityMatch>>(emptyList()) }
    var requests by remember { mutableStateOf<List<SeerrPendingRequest>>(emptyList()) }
    var issues by remember { mutableStateOf<List<SeerrIssueSummary>>(emptyList()) }
    var selectedMatch by remember { mutableStateOf<SeerrAvailabilityMatch?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf("") }

    LaunchedEffect(onBindFocusAction, selectedMatch) {
        if (selectedMatch == null) {
            onBindFocusAction?.invoke { runCatching { entryFocus.requestFocus() } }
        }
    }

    LaunchedEffect(seerr, section, query, vault.activeServerId) {
        if (seerr == null) {
            matches = emptyList()
            requests = emptyList()
            issues = emptyList()
            return@LaunchedEffect
        }
        isLoading = true
        try {
            when {
                section == SeerrHubSection.REQUESTS && query.isBlank() -> {
                    requests = adminClient.fetchRequests("all", take = 40).getOrDefault(emptyList())
                }
                section == SeerrHubSection.ISSUES && query.isBlank() -> {
                    issues = adminClient.fetchIssues().getOrDefault(emptyList())
                }
                else -> {
                    val page = when {
                        query.isNotBlank() -> seerr.search(query)
                        section == SeerrHubSection.TRENDING -> seerr.getTrending()
                        section == SeerrHubSection.MOVIES -> seerr.getPopularMovies()
                        section == SeerrHubSection.SERIES -> seerr.getPopularTv()
                        else -> seerr.getPopularTv()
                    }
                    val localItems = coordinator.vaultManager.activeClient()?.let { client ->
                        runCatching { client.browse.getMovies().items + client.browse.getSeries().items }.getOrDefault(emptyList())
                    }.orEmpty()
                    matches = SeerrClient.matchLibraryAvailability(page.items, localItems)
                }
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w("SeerrHubScreen", "Failed loading Seerr feed", ex)
            statusMsg = ex.message ?: "Seerr request error"
        } finally {
            isLoading = false
        }
    }

    selectedMatch?.let { active ->
        SeerrDetailSheet(
            match = active,
            coordinator = coordinator,
            adminClient = adminClient,
            enhancedClient = enhanced,
            onPlayLocal = onOpenLocalItem,
            onPlayStreamHub = onPlayStreamHub,
            onStatus = { statusMsg = it },
            onDismiss = { selectedMatch = null },
        )
        return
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
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Seerr", color = CinemaColors.TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                items(SeerrHubSection.entries) { item ->
                    CinemaTvActionChip(
                        label = item.label,
                        selected = section == item && query.isBlank(),
                        modifier = if (item == SeerrHubSection.TRENDING) Modifier.focusRequester(entryFocus) else Modifier,
                        onClick = { query = ""; section = item },
                    )
                }
            }
            val keyboard = LocalSoftwareKeyboardController.current
            val focusManager = LocalFocusManager.current
            FaserfGlassSearchBar(
                query = query,
                onQueryChange = { query = it },
                onSubmit = { keyboard?.hide() },
                placeholder = androidx.compose.ui.res.stringResource(de.faserf.cinema.R.string.cinema_seerr_search_hint),
                accentColor = CinemaColors.Accent,
                modifier = Modifier
                    .width(260.dp)
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (TvTextFieldKeyPolicy.resolveKeyDown(true, ev.nativeKeyEvent.keyCode, singleLine = true)) {
                            TvTextFieldKeyPolicy.KeyAction.EXIT_EDIT,
                            TvTextFieldKeyPolicy.KeyAction.SUBMIT_AND_EXIT -> { keyboard?.hide(); true }
                            TvTextFieldKeyPolicy.KeyAction.EXIT_AND_MOVE_DOWN -> { keyboard?.hide(); focusManager.moveFocus(FocusDirection.Down); true }
                            TvTextFieldKeyPolicy.KeyAction.EXIT_AND_MOVE_UP -> { keyboard?.hide(); focusManager.moveFocus(FocusDirection.Up); true }
                            else -> false
                        }
                    },
            )
        }

        if (statusMsg.isNotBlank()) {
            Text(statusMsg, color = CinemaColors.Accent, fontSize = 12.sp)
        }

        if (seerr == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(androidx.compose.ui.res.stringResource(de.faserf.cinema.R.string.cinema_seerr_configure_hint), color = CinemaColors.TextMuted)
            }
            return@Column
        }

        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = CinemaColors.Accent)
            }
        } else if (section == SeerrHubSection.REQUESTS && query.isBlank()) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 300.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                items(requests, key = { "sr-${it.id}" }) { req ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        colors = androidx.tv.material3.SurfaceDefaults.colors(containerColor = CinemaColors.SurfaceGlass),
                        border = Border(BorderStroke(1.dp, CinemaColors.BorderGlass), shape = RoundedCornerShape(14.dp)),
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("${req.title}${if (req.is4k) " [4K]" else ""}", color = CinemaColors.TextPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${req.mediaType.uppercase()} · by ${req.requestedBy.ifBlank { "User" }}", color = CinemaColors.TextMuted, fontSize = 11.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CinemaTvButton(label = "Approve", primary = true) {
                                    scope.launch {
                                        adminClient.decideRequest(req.id, true)
                                            .onSuccess { statusMsg = "Approved ${req.title}"; requests = requests.filterNot { it.id == req.id } }
                                            .onFailure { statusMsg = it.message ?: "Approve failed" }
                                    }
                                }
                                CinemaTvButton(label = "Decline") {
                                    scope.launch {
                                        adminClient.decideRequest(req.id, false)
                                            .onSuccess { statusMsg = "Declined ${req.title}"; requests = requests.filterNot { it.id == req.id } }
                                            .onFailure { statusMsg = it.message ?: "Decline failed" }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else if (section == SeerrHubSection.ISSUES && query.isBlank()) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 300.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                items(issues, key = { "is-${it.id}" }) { issue ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        colors = androidx.tv.material3.SurfaceDefaults.colors(containerColor = CinemaColors.SurfaceGlass),
                        border = Border(BorderStroke(1.dp, CinemaColors.BorderGlass), shape = RoundedCornerShape(14.dp)),
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(issue.mediaTitle.ifBlank { "Issue #${issue.id}" }, color = CinemaColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text(issue.message.ifBlank { "Reported issue" }, color = CinemaColors.TextMuted, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            CinemaTvButton(label = "Resolve", primary = true) {
                                scope.launch {
                                    adminClient.resolveIssue(issue.id)
                                        .onSuccess { statusMsg = "Resolved issue #${issue.id}"; issues = issues.filterNot { it.id == issue.id } }
                                        .onFailure { statusMsg = it.message ?: "Resolve failed" }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 152.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 28.dp),
            ) {
                items(matches, key = { "${it.seerrItem.mediaType}-${it.seerrItem.id}" }) { match ->
                    SeerrTvCard(match = match, onClick = { selectedMatch = match })
                }
            }
        }
    }
}

@Composable
private fun SeerrTvCard(match: SeerrAvailabilityMatch, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val item = match.seerrItem
    val badge = when {
        match.isInLibrary -> "IN LIBRARY"
        item.mediaType == SeerrMediaType.TV -> "SERIES"
        else -> "REQUEST"
    }
    val badgeBg = if (match.isInLibrary) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary
    Surface(
        onClick = onClick,
        modifier = Modifier.width(152.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(containerColor = CinemaColors.SurfaceGlass, focusedContainerColor = CinemaColors.SurfaceElevated),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, CinemaColors.BorderGlass), shape = RoundedCornerShape(14.dp)),
            focusedBorder = Border(BorderStroke(2.5.dp, Color.White), shape = RoundedCornerShape(14.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
                AsyncImage(
                    model = remember(item.posterUrl, ctx) { CinemaImageSizing.imageRequest(ctx, item.posterUrl, 320, 480) },
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(0.dp)).background(Brush.verticalGradient(listOf(Color.Transparent, MaterialTheme.colorScheme.scrim.copy(alpha = 0.80f)))))
                Text(
                    text = badge,
                    color = MaterialTheme.colorScheme.onSecondary,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(badgeBg).padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            Column(modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp)) {
                Text(item.title, color = CinemaColors.TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val year = item.releaseDate?.take(4).orEmpty()
                if (year.isNotBlank()) Text(year, color = CinemaColors.TextMuted, fontSize = 10.sp)
            }
        }
    }
}

/**
 * Compatibility shim preserving `:app` call sites (`UnifiedMediaVirtualAppScreen`) after merging
 * ExploreRequestsTab into [SeerrHubScreen].
 */
@Deprecated("Merged into SeerrHubScreen", replaceWith = ReplaceWith("SeerrHubScreen(coordinator, onOpenLocalItem)"))
@Composable
fun ExploreRequestsTab(
    coordinator: CinemaSessionCoordinator,
    onOpenLocalItem: (MediaItem) -> Unit,
) {
    SeerrHubScreen(coordinator = coordinator, onOpenLocalItem = onOpenLocalItem)
}
