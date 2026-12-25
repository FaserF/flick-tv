// SPDX-License-Identifier: MIT
package app.flick.tv.phone.search

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import app.flick.tv.phone.PhoneAdaptiveIconTile
import app.flick.tv.phone.PhoneCompanionSearchPills
import app.flick.tv.phone.PhoneLauncherConfig
import app.flick.tv.phone.createHideKeyboardOnUserScroll
import coil.compose.AsyncImage
import de.faserf.hamqtt.PhoneNotificationBadge
import de.faserf.search.SearchCommandPaletteCard
import de.faserf.search.SearchInlineAiCard
import de.faserf.search.SearchRecentQueriesRow
import de.faserf.search.SearchResultKind
import de.faserf.search.SearchScope
import de.faserf.search.SearchScopeChipRail
import de.faserf.search.SubCommandParser
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchResultRow
import de.faserf.search.UniversalSearchState
import de.faserf.search.UniversalTopHitCard

/**
 * Intelligent Universal Search feed backed by `:universal-search-core`:
 * - Filter Scope Chip Rail & interactive `/` Command Palette
 * - Dynamic Top-Hit Hero Card (Enter / 1-tap execution)
 * - Explicit Inline AI Quick Answer card (`/ai` or `?`)
 * - Dynamically ranked sections (Apps grid, Smart Home interactive controls, Launcher Settings
 *   with inline toggles, Finance Hub, Paperless Docs, Music Hub, Media Hub, Play Store, System, People)
 * - Preserves `drawer/search_results` testTag and keyboard-dismiss-on-scroll behavior.
 */
@Composable
internal fun PhoneIntelligentSearchFeed(
    context: Context,
    gridState: LazyGridState,
    rawQuery: String,
    activeChipScope: SearchScope,
    searchState: UniversalSearchState,
    recentQueries: List<String>,
    badges: Map<String, PhoneNotificationBadge>,
    config: PhoneLauncherConfig,
    german: Boolean,
    reducedMotion: Boolean,
    onSelectScope: (SearchScope) -> Unit,
    onPickQuery: (String) -> Unit,
    onClearRecents: () -> Unit,
    onSelectItem: (UniversalSearchItem) -> Unit,
    onLaunchAppTile: (AppEntry, Rect?) -> Unit,
    onLongPressApp: (AppEntry, Rect?) -> Unit,
    onContinueGemini: (String) -> Unit,
    onContinueHermes: (() -> Unit)?,
    onHideKeyboard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cols = config.drawerColumns.coerceIn(3, 6)
    val hideKeyboardScroll = remember(onHideKeyboard) { createHideKeyboardOnUserScroll(onHideKeyboard) }
    val cleanQuery = searchState.parsed.cleanQuery
    val activeScopeDisplay = if (searchState.parsed.isExplicitCommand) searchState.parsed.scope else activeChipScope

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(cols),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalArrangement = Arrangement.spacedBy(config.iconSpacing.drawerHorizontalDp.dp),
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(hideKeyboardScroll)
            .testTag("drawer/search_results"),
    ) {
        item(key = "us_scope_rail", span = { GridItemSpan(cols) }) {
            SearchScopeChipRail(
                activeScope = activeScopeDisplay,
                german = german,
                onSelectScope = onSelectScope,
            )
        }

        if (searchState.parsed.showCommandPalette) {
            item(key = "us_cmd_palette", span = { GridItemSpan(cols) }) {
                SearchCommandPaletteCard(
                    hints = SubCommandParser.matchingHints(rawQuery),
                    german = german,
                    onPickCommand = onPickQuery,
                )
            }
            if (recentQueries.isNotEmpty()) {
                item(key = "us_recents", span = { GridItemSpan(cols) }) {
                    SearchRecentQueriesRow(
                        queries = recentQueries,
                        german = german,
                        onPickQuery = onPickQuery,
                        onClear = onClearRecents,
                    )
                }
            }
            return@LazyVerticalGrid
        }

        if (searchState.parsed.isAiQuestion && (searchState.isLoadingLive || !searchState.aiInlineAnswer.isNullOrBlank())) {
            item(key = "us_ai_answer", span = { GridItemSpan(cols) }) {
                SearchInlineAiCard(
                    answer = searchState.aiInlineAnswer,
                    isLoading = searchState.isLoadingLive && searchState.aiInlineAnswer.isNullOrBlank(),
                    german = german,
                    onContinueGemini = { onHideKeyboard(); onContinueGemini(cleanQuery.ifBlank { rawQuery }) },
                    onContinueHermes = onContinueHermes?.let { cb -> { onHideKeyboard(); cb() } },
                )
            }
        }

        searchState.topHit?.let { top ->
            item(key = "us_top_hit_${top.id}", span = { GridItemSpan(cols) }) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = if (german) "Top-Treffer · Enter ↵" else "Top Hit · Enter ↵",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    UniversalTopHitCard(
                        item = top,
                        onSelect = { it ->
                            if (it.kind != SearchResultKind.HA_DEVICE && it.kind != SearchResultKind.LAUNCHER_SETTING && it.kind != SearchResultKind.SYSTEM_ACTION) {
                                onHideKeyboard()
                            }
                            onSelectItem(it)
                        },
                        leadingArtwork = resolveArtwork(top, badges, config),
                        reducedMotion = reducedMotion,
                    )
                }
            }
        }

        searchState.sections.forEach { section ->
            item(key = "us_hdr_${section.scope.id}", span = { GridItemSpan(cols) }) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = section.title,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.3.sp,
                    )
                    if (section.items.size > 1) {
                        Text(
                            text = "${section.items.size}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                            fontSize = 11.sp,
                        )
                    }
                }
            }

            if (section.scope == SearchScope.APPS) {
                val appItems = section.items.mapNotNull { it.payload as? AppEntry }
                items(appItems, key = { "us_app_${it.userSerial}_${it.packageName}" }) { entry ->
                    PhoneAdaptiveIconTile(
                        entry = entry,
                        config = config,
                        showLabel = config.showDrawerLabels,
                        badgeCount = badges[entry.packageName]?.count ?: 0,
                        fillCellWidth = true,
                        labelColor = MaterialTheme.colorScheme.onSurface,
                        onClick = { rect -> onHideKeyboard(); onLaunchAppTile(entry, rect) },
                        onLongClick = { rect -> onLongPressApp(entry, rect) },
                    )
                }
            } else {
                items(
                    items = section.items,
                    key = { "us_row_${it.id}" },
                    span = { GridItemSpan(cols) },
                ) { item ->
                    UniversalSearchResultRow(
                        item = item,
                        onSelect = { selected ->
                            val isInline = selected.kind == SearchResultKind.HA_DEVICE ||
                                selected.kind == SearchResultKind.LAUNCHER_SETTING ||
                                selected.kind == SearchResultKind.SYSTEM_ACTION
                            if (!isInline) onHideKeyboard()
                            onSelectItem(selected)
                        },
                        leadingArtwork = resolveArtwork(item, badges, config),
                        reducedMotion = reducedMotion,
                    )
                }
            }
        }

        if (searchState.isLoadingLive) {
            item(key = "us_loading", span = { GridItemSpan(cols) }) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text(
                        text = if (german) "  Live-Ergebnisse werden geladen…" else "  Loading live results…",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.5.sp,
                    )
                }
            }
        }

        if (cleanQuery.length >= 2 && searchState.parsed.scope == SearchScope.ALL) {
            item(key = "us_companion_pills", span = { GridItemSpan(cols) }) {
                PhoneCompanionSearchPills(query = cleanQuery, onHideKeyboard = onHideKeyboard)
            }
        }

        if (searchState.isEmpty && !searchState.isLoadingLive && cleanQuery.isNotEmpty()) {
            item(key = "us_empty", span = { GridItemSpan(cols) }) {
                Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.SearchOff, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.size(28.dp))
                        Text(stringResource(R.string.phone_search_no_results), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

private fun resolveArtwork(
    item: UniversalSearchItem,
    badges: Map<String, PhoneNotificationBadge>,
    config: PhoneLauncherConfig,
): (@Composable () -> Unit)? {
    if (!item.imageUrl.isNullOrBlank()) {
        return {
            AsyncImage(
                model = item.imageUrl,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)),
            )
        }
    }
    val entry = item.payload as? AppEntry
    if (entry != null) {
        return {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.3f)), contentAlignment = Alignment.Center) {
                PhoneAdaptiveIconTile(
                    entry = entry,
                    config = config.copy(iconScale = 0.85f),
                    showLabel = false,
                    badgeCount = badges[entry.packageName]?.count ?: 0,
                    fillCellWidth = false,
                    labelColor = MaterialTheme.colorScheme.onSurface,
                    onClick = { _ -> item.onPrimaryAction() },
                    onLongClick = { _ -> },
                )
            }
        }
    }
    return null
}
