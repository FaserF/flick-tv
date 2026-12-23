package de.faserf.cinema.ui

import de.faserf.cinema.R
import androidx.compose.ui.res.stringResource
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.requests.SeerrAvailabilityMatch
import de.faserf.cinemaproto.requests.SeerrClient
import de.faserf.cinemaproto.requests.SeerrMediaType
import de.faserf.cinemaproto.requests.SeerrRequestPayload
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class ExploreFeed(val label: String) {
    TRENDING("Trending"),
    POPULAR_MOVIES("Movies"),
    POPULAR_TV("Series"),
}

/**
 * Explore & Requests tab powered by `SeerrClient`, matching trending/popular/search results
 * back to connected Jellyfin/Emby libraries via external IDs.
 */
@Composable
fun ExploreRequestsTab(
    coordinator: CinemaSessionCoordinator,
    onOpenLocalItem: (MediaItem) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val seerr = remember { coordinator.seerrClient() }
    var feed by remember { mutableStateOf(ExploreFeed.TRENDING) }
    var query by remember { mutableStateOf("") }
    var matches by remember { mutableStateOf<List<SeerrAvailabilityMatch>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(seerr, feed, query) {
        if (seerr == null) return@LaunchedEffect
        isLoading = true
        try {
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
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w("ExploreRequestsTab", "Failed loading Seerr catalog", ex)
        } finally {
            isLoading = false
        }
    }

    if (seerr == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.cinema_configure_seerr_browse), color = CinemaColors.TextMuted)
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text(stringResource(R.string.cinema_search_catalog)) }, singleLine = true, modifier = Modifier.weight(1f))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(ExploreFeed.entries) { item ->
                    FilterChip(selected = feed == item && query.isBlank(), onClick = { query = ""; feed = item }, label = { Text(item.label) })
                }
            }
        }
        statusMsg?.let { Text(it, color = CinemaColors.Accent, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp)) }

        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = CinemaColors.Accent) }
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
                            .clickable { match.matchedLibraryItems.firstOrNull()?.let(onOpenLocalItem) },
                    ) {
                        AsyncImage(
                            model = match.seerrItem.posterUrl,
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
                                Button(
                                    onClick = {
                                        scope.launch {
                                            runCatching {
                                                seerr.submitRequest(SeerrRequestPayload(match.seerrItem.mediaType, match.seerrItem.tmdbId ?: match.seerrItem.id))
                                            }.onSuccess { statusMsg = "Requested ${match.seerrItem.title} (${it.status.label})" }
                                                .onFailure { statusMsg = it.message ?: "Request failed" }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text(stringResource(R.string.cinema_request), fontSize = 11.sp) }
                            }
                        }
                    }
                }
            }
        }
    }
}
