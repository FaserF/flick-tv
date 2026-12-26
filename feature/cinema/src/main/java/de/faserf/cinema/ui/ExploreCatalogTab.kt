// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.trackers.ExploreCatalogAggregator
import de.faserf.cinemaproto.trackers.ExploreCatalogConfig
import de.faserf.cinemaproto.trackers.ExploreCatalogItem
import de.faserf.cinemaproto.trackers.ExploreShelf
import de.faserf.cinemaproto.trackers.ExploreSource

/**
 * Unified multi-source Explore tab combining Seerr, Trakt, AniList, MyAnimeList, Simkl, and MDBList
 * shelves with instant local Jellyfin/Emby copy matching.
 */
@Composable
fun ExploreCatalogTab(
    config: ExploreCatalogConfig,
    localLibrary: List<MediaItem> = emptyList(),
    onOpenLocalItem: (serverId: String, itemId: String) -> Unit,
    onRequestExternal: (ExploreCatalogItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    var shelves by remember { mutableStateOf<List<ExploreShelf>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var selectedSource by remember { mutableStateOf<ExploreSource?>(null) }

    LaunchedEffect(config, localLibrary.size) {
        loading = true
        val aggregator = ExploreCatalogAggregator(config)
        shelves = runCatching { aggregator.loadShelves(localLibrary) }.getOrDefault(emptyList())
        loading = false
    }

    val visibleShelves = shelves.filter { selectedSource == null || it.source == selectedSource }

    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilterChip(selected = selectedSource == null, onClick = { selectedSource = null }, label = { Text("All Sources") })
            }
            items(ExploreSource.entries) { src ->
                FilterChip(selected = selectedSource == src, onClick = { selectedSource = src }, label = { Text(src.label) })
            }
        }
        when {
            loading -> CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.CenterHorizontally))
            visibleShelves.isEmpty() -> Text(
                "No Explore shelves available. Configure Seerr, Trakt, AniList, MAL, Simkl, or MDBList in Tracker Vault.",
                color = CinemaColors.TextMuted,
                fontSize = 13.sp,
            )
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                items(visibleShelves, key = { it.id }) { shelf ->
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(shelf.title, color = CinemaColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(shelf.items, key = { it.id }) { item ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = CinemaColors.SurfaceElevated,
                                    modifier = Modifier
                                        .width(148.dp)
                                        .clickable {
                                            if (item.isAvailableLocally && item.matchedServerId != null && item.matchedLocalItemId != null) {
                                                onOpenLocalItem(item.matchedServerId!!, item.matchedLocalItemId!!)
                                            } else {
                                                onRequestExternal(item)
                                            }
                                        },
                                ) {
                                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(item.title, color = CinemaColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            item.year?.let { Text(it.toString(), color = CinemaColors.TextMuted, fontSize = 11.sp) }
                                            item.rating?.let { Text("★ ${"%.1f".format(it)}", color = CinemaColors.Accent, fontSize = 11.sp) }
                                        }
                                        Text(
                                            if (item.isAvailableLocally) "Available Locally" else item.source.label,
                                            color = if (item.isAvailableLocally) Color(0xFF34D399) else CinemaColors.TextMuted,
                                            fontSize = 10.sp,
                                            modifier = Modifier
                                                .background(if (item.isAvailableLocally) Color(0x2234D399) else Color(0x22FFFFFF), RoundedCornerShape(6.dp))
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
