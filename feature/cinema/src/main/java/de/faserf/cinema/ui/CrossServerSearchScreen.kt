package de.faserf.cinema.ui

import de.faserf.cinema.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinemaproto.api.CrossServerSearchResult
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.SearchApi
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Cross-server unified search spanning movies, series, episodes, music, and people (actors/directors).
 */
@Composable
fun CrossServerSearchScreen(
    coordinator: CinemaSessionCoordinator,
    onOpenItem: (MediaItem) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<CrossServerSearchResult?>(null) }
    var isSearching by remember { mutableStateOf(false) }

    LaunchedEffect(query) {
        val trimmed = query.trim()
        if (trimmed.length < 2) { result = null; return@LaunchedEffect }
        delay(280L)
        isSearching = true
        try {
            result = SearchApi.searchAcrossServers(
                clients = coordinator.vaultManager.allClients(),
                query = trimmed,
                preferredServerId = coordinator.vaultManager.activeServer?.id,
            )
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w("CrossServerSearch", "Cross-server search failed", ex)
        } finally {
            isSearching = false
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(stringResource(R.string.cinema_search_all_servers)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        if (isSearching) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = CinemaColors.Accent)
            }
            return@Column
        }

        val current = result
        if (current == null) {
            Text(stringResource(R.string.cinema_search_min_chars), color = CinemaColors.TextMuted, fontSize = 13.sp)
            return@Column
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (current.items.isNotEmpty()) {
                item {
                    Text("Titles (${current.items.size})", color = CinemaColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                        items(current.items, key = { "${it.primary.serverId}:${it.primary.id}" }) { dedup ->
                            val badge = if (dedup.hasMultipleCopies) "${dedup.allCopies.size} servers" else null
                            CinemaPosterCard(item = dedup.primary, badgeNote = badge, onClick = { onOpenItem(dedup.primary) })
                        }
                    }
                }
            }
            if (current.people.isNotEmpty()) {
                item {
                    Text("People (${current.people.size})", color = CinemaColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        items(current.people, key = { "${it.serverId}:${it.id}" }) { person ->
                            Surface(shape = RoundedCornerShape(10.dp), color = CinemaColors.SurfaceElevated) {
                                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                    Text(person.name, color = CinemaColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    person.type?.let { Text(it, color = CinemaColors.TextMuted, fontSize = 11.sp) }
                                }
                            }
                        }
                    }
                }
            }
            if (current.items.isEmpty() && current.people.isEmpty()) {
                item { Text("No results for \"${current.query}\".", color = CinemaColors.TextMuted) }
            }
        }
    }
}
