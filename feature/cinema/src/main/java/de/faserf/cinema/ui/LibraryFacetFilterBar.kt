// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cinemaproto.api.LibraryFilters
import de.faserf.cinemaproto.api.MediaSortBy
import de.faserf.cinemaproto.api.MediaSortOrder
import de.faserf.cinemaproto.api.MultiFacetFilterQuery

/** Multi-facet library filter selection backing [de.faserf.cinemaproto.api.PersonAndFiltersApi]. */
data class FacetFilterState(
    val selectedGenres: Set<String> = emptySet(),
    val selectedYears: Set<Int> = emptySet(),
    val selectedStudios: Set<String> = emptySet(),
    val only4k: Boolean = false,
) {
    val hasActiveFacets: Boolean
        get() = selectedGenres.isNotEmpty() || selectedYears.isNotEmpty() || selectedStudios.isNotEmpty() || only4k

    val activeCount: Int
        get() = selectedGenres.size + selectedYears.size + selectedStudios.size + if (only4k) 1 else 0

    fun toQuery(
        parentId: String? = null,
        includeItemTypes: List<String> = emptyList(),
        unplayedOnly: Boolean = false,
        sortBy: MediaSortBy = MediaSortBy.SORT_NAME,
        sortOrder: MediaSortOrder = MediaSortOrder.ASCENDING,
        limit: Int = 80,
    ): MultiFacetFilterQuery = MultiFacetFilterQuery(
        parentId = parentId,
        includeItemTypes = includeItemTypes,
        genres = selectedGenres.toList(),
        years = selectedYears.toList(),
        studios = selectedStudios.toList(),
        filters = if (unplayedOnly) listOf("IsUnplayed") else emptyList(),
        is4k = if (only4k) true else null,
        sortBy = sortBy,
        sortOrder = sortOrder,
        limit = limit,
    )
}

private enum class FacetCategory(val label: String) {
    GENRES("Genres"),
    YEARS("Years"),
    STUDIOS("Studios"),
}

/**
 * Collapsible multi-facet filter bar (Genres, Years, Studios, 4K) backed by `PersonAndFiltersApi.getFilters()`.
 */
@Composable
fun LibraryFacetFilterBar(
    available: LibraryFilters,
    state: FacetFilterState,
    onChange: (FacetFilterState) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasAnyOptions = available.genres.isNotEmpty() || available.years.isNotEmpty() || available.studios.isNotEmpty()
    if (!hasAnyOptions && !state.hasActiveFacets) return

    var expandedCategory by remember { mutableStateOf<FacetCategory?>(null) }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (available.genres.isNotEmpty()) {
                val gLabel = if (state.selectedGenres.isEmpty()) "Genre" else "Genre (${state.selectedGenres.size})"
                FilterChip(
                    selected = expandedCategory == FacetCategory.GENRES || state.selectedGenres.isNotEmpty(),
                    onClick = {
                        expandedCategory = if (expandedCategory == FacetCategory.GENRES) null else FacetCategory.GENRES
                    },
                    label = { Text(gLabel, fontSize = 11.sp) },
                )
            }
            if (available.years.isNotEmpty()) {
                val yLabel = if (state.selectedYears.isEmpty()) "Year" else "Year (${state.selectedYears.size})"
                FilterChip(
                    selected = expandedCategory == FacetCategory.YEARS || state.selectedYears.isNotEmpty(),
                    onClick = {
                        expandedCategory = if (expandedCategory == FacetCategory.YEARS) null else FacetCategory.YEARS
                    },
                    label = { Text(yLabel, fontSize = 11.sp) },
                )
            }
            if (available.studios.isNotEmpty()) {
                val sLabel = if (state.selectedStudios.isEmpty()) "Studio" else "Studio (${state.selectedStudios.size})"
                FilterChip(
                    selected = expandedCategory == FacetCategory.STUDIOS || state.selectedStudios.isNotEmpty(),
                    onClick = {
                        expandedCategory = if (expandedCategory == FacetCategory.STUDIOS) null else FacetCategory.STUDIOS
                    },
                    label = { Text(sLabel, fontSize = 11.sp) },
                )
            }
            FilterChip(
                selected = state.only4k,
                onClick = { onChange(state.copy(only4k = !state.only4k)) },
                label = { Text("4K", fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
            )
            if (state.hasActiveFacets) {
                TextButton(onClick = { expandedCategory = null; onChange(FacetFilterState()) }) {
                    Text("Clear (${state.activeCount})", color = CinemaColors.Accent, fontSize = 11.sp)
                }
            }
        }

        when (expandedCategory) {
            FacetCategory.GENRES -> LazyRow(
                contentPadding = PaddingValues(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(available.genres.take(30), key = { "g_$it" }) { genre ->
                    val selected = genre in state.selectedGenres
                    FilterChip(
                        selected = selected,
                        onClick = {
                            val next = if (selected) state.selectedGenres - genre else state.selectedGenres + genre
                            onChange(state.copy(selectedGenres = next))
                        },
                        label = { Text(genre, fontSize = 11.sp) },
                    )
                }
            }
            FacetCategory.YEARS -> LazyRow(
                contentPadding = PaddingValues(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(available.years.sortedDescending().take(35), key = { "y_$it" }) { year ->
                    val selected = year in state.selectedYears
                    FilterChip(
                        selected = selected,
                        onClick = {
                            val next = if (selected) state.selectedYears - year else state.selectedYears + year
                            onChange(state.copy(selectedYears = next))
                        },
                        label = { Text(year.toString(), fontSize = 11.sp) },
                    )
                }
            }
            FacetCategory.STUDIOS -> LazyRow(
                contentPadding = PaddingValues(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(available.studios.take(30), key = { "s_$it" }) { studio ->
                    val selected = studio in state.selectedStudios
                    FilterChip(
                        selected = selected,
                        onClick = {
                            val next = if (selected) state.selectedStudios - studio else state.selectedStudios + studio
                            onChange(state.copy(selectedStudios = next))
                        },
                        label = { Text(studio, fontSize = 11.sp) },
                    )
                }
            }
            null -> Unit
        }
    }
}
