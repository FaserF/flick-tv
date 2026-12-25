// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import app.flick.tv.homeassistant.HaControl
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.hamqtt.PhoneNotificationBadge
import de.faserf.plugin.PluginSearchHit
import kotlin.math.abs

/** Returns true only for real user vertical drags exceeding [thresholdPx]. */
internal fun shouldHideKeyboardOnScroll(
    source: NestedScrollSource,
    deltaY: Float,
    thresholdPx: Float = 4f,
): Boolean = source == NestedScrollSource.UserInput && abs(deltaY) > thresholdPx

/** Creates a [NestedScrollConnection] that hides the IME only on genuine user scrolls. */
internal fun createHideKeyboardOnUserScroll(onHideKeyboard: () -> Unit): NestedScrollConnection =
    object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (shouldHideKeyboardOnScroll(source, available.y)) {
                onHideKeyboard()
            }
            return Offset.Zero
        }
    }

/** Guards programmatic search focus requests so closed or mostly-closed drawers never grab focus. */
internal fun shouldRequestSearchFocus(drawerFraction: Float): Boolean = drawerFraction > 0.5f

/** Returns true once the drawer sheet has settled fully closed and focus/IME should be cleared. */
internal fun shouldClearSearchFocusOnClose(drawerFraction: Float): Boolean = drawerFraction <= 0.002f

/** Returns true when no local, live, contact, shortcut, HA, math, plugin, or store results exist. */
internal fun isSearchResultEmpty(
    searchResults: PhoneSearchResults,
    contactMatches: List<PhoneContactMatch>,
    shortcutMatches: List<PhoneShortcutMatch>,
    pluginHits: List<PluginSearchHit>,
    liveBundle: LiveSearchBundle,
    showStoreChip: Boolean,
): Boolean = searchResults.apps.isEmpty() &&
    searchResults.mathResult == null &&
    searchResults.haControls.isEmpty() &&
    contactMatches.isEmpty() &&
    shortcutMatches.isEmpty() &&
    pluginHits.isEmpty() &&
    liveBundle.isEmpty &&
    !showStoreChip

/**
 * Non-consuming press-scale feedback modifier using [FaserfMotion.spatialSnappy] spring.
 * Safe to stack with `clickable` / `combinedClickable` without stealing pointer events.
 */
internal fun Modifier.pressScaleBounce(
    reducedMotion: Boolean = false,
    targetScale: Float = 0.96f,
): Modifier = if (reducedMotion) {
    this
} else {
    composed {
        var pressed by remember { mutableStateOf(false) }
        val scale by animateFloatAsState(
            targetValue = if (pressed) targetScale else 1f,
            animationSpec = FaserfMotion.spatialSnappy(),
            label = "press_scale_bounce",
        )
        this
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        pressed = event.changes.any { it.pressed }
                    }
                }
            }
    }
}

/**
 * Scrollable Universal Search feed keeping matching apps visible above the IME,
 * followed by inline math / HA controls, live suggestion/media/store cards,
 * contacts/shortcuts/plugins, and a clean empty state.
 */
@Composable
internal fun PhoneDrawerSearchContent(
    gridState: LazyGridState,
    searchQuery: String,
    searchResults: PhoneSearchResults,
    contactMatches: List<PhoneContactMatch>,
    shortcutMatches: List<PhoneShortcutMatch>,
    pluginHits: List<PluginSearchHit>,
    liveBundle: LiveSearchBundle,
    badges: Map<String, PhoneNotificationBadge>,
    config: PhoneLauncherConfig,
    reducedMotion: Boolean,
    onLaunchApp: (AppEntry, Rect?) -> Unit,
    onLongPressApp: (AppEntry, Rect?) -> Unit,
    onToggleHaControl: (HaControl) -> Unit,
    onOpenPluginHit: ((PluginSearchHit) -> Unit)?,
    onOpenCinemaItem: (String) -> Unit,
    onOpenMusicHub: () -> Unit,
    onHideKeyboard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cols = config.drawerColumns.coerceIn(3, 6)
    val trimmedQuery = searchQuery.trim()
    val showStoreChip = config.liveSearchStore && trimmedQuery.length >= 2
    val isEmpty = isSearchResultEmpty(
        searchResults = searchResults,
        contactMatches = contactMatches,
        shortcutMatches = shortcutMatches,
        pluginHits = pluginHits,
        liveBundle = liveBundle,
        showStoreChip = showStoreChip,
    )
    val hideKeyboardScroll = remember(onHideKeyboard) { createHideKeyboardOnUserScroll(onHideKeyboard) }
    val itemAnimModifier: Modifier = if (reducedMotion) Modifier else Modifier

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(cols),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(config.iconSpacing.drawerVerticalDp.dp),
        horizontalArrangement = Arrangement.spacedBy(config.iconSpacing.drawerHorizontalDp.dp),
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(hideKeyboardScroll)
            .testTag("drawer/search_results"),
    ) {
        if (searchResults.apps.isNotEmpty()) {
            items(searchResults.apps, key = { "sr_${it.userSerial}_${it.packageName}" }) { entry ->
                val animMod = if (reducedMotion) {
                    itemAnimModifier
                } else {
                    Modifier.animateItem(
                        fadeInSpec = FaserfMotion.fastTween(),
                        placementSpec = FaserfMotion.spatialSnappy(),
                        fadeOutSpec = FaserfMotion.fastTween(),
                    )
                }
                PhoneAdaptiveIconTile(
                    entry = entry,
                    config = config,
                    showLabel = config.showDrawerLabels,
                    badgeCount = badges[entry.packageName]?.count ?: 0,
                    fillCellWidth = true,
                    labelColor = MaterialTheme.colorScheme.onSurface,
                    onClick = { rect -> onHideKeyboard(); onLaunchApp(entry, rect) },
                    onLongClick = { rect -> onLongPressApp(entry, rect) },
                    modifier = animMod,
                )
            }
        }

        if (searchResults.mathResult != null || searchResults.haControls.isNotEmpty()) {
            item(key = "sr_math_ha", span = { GridItemSpan(cols) }) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PhoneDrawerSearchExtras(
                        searchResults = searchResults,
                        contactMatches = emptyList(),
                        shortcutMatches = emptyList(),
                        pluginHits = emptyList(),
                        onToggleHaControl = onToggleHaControl,
                        onHideKeyboard = onHideKeyboard,
                        onOpenPluginHit = onOpenPluginHit,
                        reducedMotion = reducedMotion,
                    )
                }
            }
        }

        if (!liveBundle.isEmpty || showStoreChip) {
            item(key = "sr_live_section", span = { GridItemSpan(cols) }) {
                PhoneLiveSearchResultsSection(
                    query = trimmedQuery,
                    bundle = liveBundle,
                    showStoreSearchChip = showStoreChip,
                    onOpenCinemaItem = onOpenCinemaItem,
                    onOpenMusicHub = onOpenMusicHub,
                    onHideKeyboard = onHideKeyboard,
                    reducedMotion = reducedMotion,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        if (contactMatches.isNotEmpty() || shortcutMatches.isNotEmpty() || pluginHits.isNotEmpty()) {
            item(key = "sr_secondary_extras", span = { GridItemSpan(cols) }) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PhoneDrawerSearchExtras(
                        searchResults = PhoneSearchResults(),
                        contactMatches = contactMatches,
                        shortcutMatches = shortcutMatches,
                        pluginHits = pluginHits,
                        onToggleHaControl = onToggleHaControl,
                        onHideKeyboard = onHideKeyboard,
                        onOpenPluginHit = onOpenPluginHit,
                        reducedMotion = reducedMotion,
                    )
                }
            }
        }

        if (isEmpty) {
            item(key = "sr_empty_state", span = { GridItemSpan(cols) }) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SearchOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.size(28.dp),
                        )
                        Text(
                            text = stringResource(R.string.phone_search_no_results),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

/** Animated quick-dispatch bar ("Ask AI" / "Web Search") anchored directly above the bottom search pill. */
@Composable
internal fun PhoneDrawerSearchDispatchBar(
    searchQuery: String,
    reducedMotion: Boolean,
    onAskAi: () -> Unit,
    onWebSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = searchQuery.isNotBlank(),
        enter = if (reducedMotion) {
            fadeIn(snap())
        } else {
            fadeIn(FaserfMotion.fastTween()) + slideInVertically(FaserfMotion.spatialSnappy()) { it / 2 }
        },
        exit = if (reducedMotion) {
            fadeOut(snap())
        } else {
            fadeOut(FaserfMotion.fastTween()) + slideOutVertically(FaserfMotion.fastTween()) { it / 2 }
        },
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SearchDispatchPill(
                icon = Icons.Rounded.AutoAwesome,
                label = stringResource(R.string.phone_search_ask_ai, searchQuery),
                modifier = Modifier.weight(1f),
                reducedMotion = reducedMotion,
                onClick = onAskAi,
            )
            SearchDispatchPill(
                icon = Icons.Rounded.Search,
                label = stringResource(R.string.phone_search_web),
                reducedMotion = reducedMotion,
                onClick = onWebSearch,
            )
        }
    }
}
