// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Mic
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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

/** Returns true when auto-opening the keyboard is allowed for the current settled drawer state. */
internal fun shouldAutoOpenDrawerKeyboard(
    autoKeyboardEnabled: Boolean,
    isSettledOpen: Boolean,
    isDragging: Boolean,
): Boolean = autoKeyboardEnabled && isSettledOpen && !isDragging

/** Returns true strictly on the false -> true open transition when auto-keyboard is enabled. */
internal fun shouldStartAutoKeyboardOnDrawerTransition(
    wasOpen: Boolean,
    isNowOpen: Boolean,
    autoKeyboardEnabled: Boolean,
): Boolean = autoKeyboardEnabled && !wasOpen && isNowOpen

/** Returns true once the drawer sheet has settled fully closed and focus/IME should be cleared. */
internal fun shouldClearSearchFocusOnClose(drawerFraction: Float): Boolean = drawerFraction <= 0.002f

/** Returns true when no local, live, contact, shortcut, HA, math, plugin, or store results exist. */
internal fun isSearchResultEmpty(
    searchResults: PhoneSearchResults,
    contactCount: Int,
    shortcutMatches: List<PhoneShortcutMatch>,
    pluginHits: List<PluginSearchHit>,
    liveBundle: LiveSearchBundle,
    showStoreChip: Boolean,
): Boolean = searchResults.apps.isEmpty() &&
    searchResults.mathResult == null &&
    searchResults.haControls.isEmpty() &&
    contactCount == 0 &&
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
    onAskGoogleAi: ((String) -> Unit)? = null,
    onWebSearch: ((String) -> Unit)? = null,
) {
    val cols = config.drawerColumns.coerceIn(3, 6)
    val trimmedQuery = searchQuery.trim()
    val showStoreChip = config.liveSearchStore && trimmedQuery.length >= 2
    val isEmpty = isSearchResultEmpty(
        searchResults = searchResults,
        contactCount = contactMatches.size,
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
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(config.iconSpacing.drawerVerticalDp.dp),
        horizontalArrangement = Arrangement.spacedBy(config.iconSpacing.drawerHorizontalDp.dp),
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(hideKeyboardScroll)
            .testTag("drawer/search_results"),
    ) {
        if (searchResults.apps.isNotEmpty()) {
            item(key = "sr_apps_header", span = { GridItemSpan(cols) }) {
                SearchSectionHeader("Apps", if (searchResults.apps.size > cols) "${searchResults.apps.size}" else null)
            }
            items(searchResults.apps, key = { "sr_${it.userSerial}_${it.packageName}" }) { entry ->
                val animMod = if (reducedMotion) itemAnimModifier else Modifier.animateItem(
                    fadeInSpec = FaserfMotion.fastTween(),
                    placementSpec = FaserfMotion.spatialSnappy(),
                    fadeOutSpec = FaserfMotion.fastTween(),
                )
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
        if (searchResults.mathResult != null) {
            item(key = "sr_math_answer", span = { GridItemSpan(cols) }) {
                SearchCardGroup("Quick Answer", 0.0f) {
                    PhoneDrawerSearchExtras(
                        searchResults = searchResults.copy(haControls = emptyList()),
                        contactMatches = emptyList(), shortcutMatches = emptyList(), pluginHits = emptyList(),
                        onToggleHaControl = onToggleHaControl, onHideKeyboard = onHideKeyboard,
                        onOpenPluginHit = onOpenPluginHit, reducedMotion = reducedMotion,
                    )
                }
            }
        }
        if (searchResults.haControls.isNotEmpty()) {
            item(key = "sr_ha_controls", span = { GridItemSpan(cols) }) {
                SearchCardGroup("Smart Home", 0.56f) {
                    PhoneDrawerSearchExtras(
                        searchResults = PhoneSearchResults(haControls = searchResults.haControls),
                        contactMatches = emptyList(), shortcutMatches = emptyList(), pluginHits = emptyList(),
                        onToggleHaControl = onToggleHaControl, onHideKeyboard = onHideKeyboard,
                        onOpenPluginHit = onOpenPluginHit, reducedMotion = reducedMotion,
                    )
                }
            }
        }
        if (contactMatches.isNotEmpty() || shortcutMatches.isNotEmpty() || pluginHits.isNotEmpty()) {
            item(key = "sr_secondary_extras", span = { GridItemSpan(cols) }) {
                SearchCardGroup("People & Shortcuts", 0.44f) {
                    PhoneDrawerSearchExtras(
                        searchResults = PhoneSearchResults(),
                        contactMatches = contactMatches, shortcutMatches = shortcutMatches, pluginHits = pluginHits,
                        onToggleHaControl = onToggleHaControl, onHideKeyboard = onHideKeyboard,
                        onOpenPluginHit = onOpenPluginHit, reducedMotion = reducedMotion,
                    )
                }
            }
        }
        if (!liveBundle.isEmpty || showStoreChip) {
            item(key = "sr_live_section", span = { GridItemSpan(cols) }) {
                SearchCardGroup("Media & Store", 0.0f) {
                    PhoneLiveSearchResultsSection(
                        query = trimmedQuery, bundle = liveBundle, showStoreSearchChip = showStoreChip,
                        onOpenCinemaItem = onOpenCinemaItem, onOpenMusicHub = onOpenMusicHub,
                        onHideKeyboard = onHideKeyboard, reducedMotion = reducedMotion,
                    )
                }
            }
        }
        if (trimmedQuery.isNotEmpty()) {
            item(key = "sr_companion_pills", span = { GridItemSpan(cols) }) {
                PhoneCompanionSearchPills(query = trimmedQuery, onHideKeyboard = onHideKeyboard)
            }
        }
        if (isEmpty) {
            item(key = "sr_empty_state", span = { GridItemSpan(cols) }) {
                Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.SearchOff, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.size(28.dp))
                        Text(stringResource(R.string.phone_search_no_results), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
        if (trimmedQuery.isNotEmpty() && (onAskGoogleAi != null || onWebSearch != null)) {
            item(key = "sr_inline_ai_actions", span = { GridItemSpan(cols) }) {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onAskGoogleAi != null) {
                        SearchDispatchPill(Icons.Rounded.AutoAwesome, stringResource(R.string.search_ask_google_ai), Modifier.weight(1f), reducedMotion) { onHideKeyboard(); onAskGoogleAi(trimmedQuery) }
                    }
                    if (onWebSearch != null) {
                        SearchDispatchPill(Icons.Rounded.Search, stringResource(R.string.phone_search_web), reducedMotion = reducedMotion) { onHideKeyboard(); onWebSearch(trimmedQuery) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchCardGroup(title: String, alpha: Float, content: @Composable () -> Unit) {
    val mod = if (alpha > 0f) {
        Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = alpha)).padding(10.dp)
    } else {
        Modifier.fillMaxWidth().padding(top = 4.dp)
    }
    Column(modifier = mod, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SearchSectionHeader(title)
        content()
    }
}

@Composable
private fun SearchSectionHeader(title: String, trailing: String? = null, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.3.sp)
        if (!trailing.isNullOrBlank()) {
            Text(trailing, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f), fontSize = 11.sp, fontWeight = FontWeight.Medium)
        }
    }
}

/** Animated quick-dispatch bar ("Ask Google AI" `udm=50` / "Web") above the bottom search bar. */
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
        enter = if (reducedMotion) fadeIn(snap()) else fadeIn(FaserfMotion.fastTween()) + slideInVertically(FaserfMotion.spatialSnappy()) { it / 2 },
        exit = if (reducedMotion) fadeOut(snap()) else fadeOut(FaserfMotion.fastTween()) + slideOutVertically(FaserfMotion.fastTween()) { it / 2 },
        modifier = modifier,
    ) {
        val view = LocalView.current
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f).pressScaleBounce(reducedMotion = reducedMotion)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f))
                    .clickable { PhoneHaptics.tick(view); onAskAi() }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.search_ask_google_ai), color = MaterialTheme.colorScheme.onPrimaryContainer, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            SearchDispatchPill(Icons.Rounded.Search, stringResource(R.string.phone_search_web), reducedMotion = reducedMotion, onClick = onWebSearch)
        }
    }
}

/** Drawer search bar pairing [PhoneDrawerSearchPill] with a crisp 48dp Voice Search button. */
@Composable
internal fun PhoneDrawerUniversalSearchBar(
    query: String,
    focusRequester: FocusRequester,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onVoiceClick: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    isLiveSearching: Boolean = false,
    reducedMotion: Boolean = false,
) {
    val view = LocalView.current
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        PhoneDrawerSearchPill(
            query = query, focusRequester = focusRequester, onQueryChange = onQueryChange,
            onSubmit = onSubmit, onClose = onClose, isLiveSearching = isLiveSearching,
            reducedMotion = reducedMotion, modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier.size(48.dp).pressScaleBounce(reducedMotion, 0.90f)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.90f))
                .clickable { PhoneHaptics.tick(view); onVoiceClick() }
                .testTag("drawer/search_voice"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Mic, stringResource(R.string.phone_google_voice_search), tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(22.dp))
        }
    }
}
