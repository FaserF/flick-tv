// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import app.flick.tv.ui.components.FeatureUnavailableBadge
import app.flick.tv.ui.components.featureAvailabilityVisual
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.feature.pixelai.PixelAppSuggestionsRow
import de.faserf.hamqtt.PhoneNotificationBadge
import kotlin.math.abs
import kotlinx.coroutines.launch

private const val DRAG_TO_HOME_UP_PX = 72f
private const val DRAG_TO_HOME_HORIZONTAL_PX = 85f

private class DrawerDragToHomeTracker(
    private val onTriggered: () -> Unit,
) {
    private var accumX = 0f
    private var accumY = 0f
    private var triggered = false

    fun start() {
        accumX = 0f
        accumY = 0f
        triggered = false
    }

    fun move(delta: Offset) {
        if (triggered) return
        accumX += delta.x
        accumY += delta.y
        if (accumY < -DRAG_TO_HOME_UP_PX || abs(accumX) > DRAG_TO_HOME_HORIZONTAL_PX) {
            triggered = true
            onTriggered()
        }
    }

    fun end() {
        accumX = 0f
        accumY = 0f
        triggered = false
    }
}

internal data class DrawerLetterSection(
    val letter: Char,
    val apps: List<AppEntry>,
)

internal fun drawerLetterFor(name: String): Char {
    val first = name.trim().firstOrNull()?.uppercaseChar() ?: return '#'
    return if (first in 'A'..'Z') first else '#'
}

internal fun groupAppsByLetter(apps: List<AppEntry>): List<DrawerLetterSection> =
    apps.groupBy { drawerLetterFor(it.name) }
        .entries
        .sortedWith(compareBy<Map.Entry<Char, List<AppEntry>>> { it.key == '#' }.thenBy { it.key })
        .map { (ch, list) -> DrawerLetterSection(letter = ch, apps = list) }

internal fun buildDrawerAlphabetIndex(
    apps: List<AppEntry>,
    sections: List<DrawerLetterSection>,
    showSuggestions: Boolean,
    showCategoryChips: Boolean,
    showAlphabetHeaders: Boolean,
): Map<Char, Int> {
    var cursor = 0
    if (showSuggestions) cursor++
    if (showCategoryChips) cursor++
    val indexMap = LinkedHashMap<Char, Int>()
    if (showAlphabetHeaders) {
        for (sec in sections) {
            indexMap[sec.letter] = cursor
            cursor += 1 + sec.apps.size
        }
    } else {
        for (i in apps.indices) {
            indexMap.putIfAbsent(drawerLetterFor(apps[i].name), cursor + i)
        }
    }
    return indexMap
}

/**
 * Single profile page (Personal or Work) inside the App Drawer `HorizontalPager`:
 * - Scrolling Suggested Apps row at top
 * - Ultra-compact Category Micro-Chips right below suggestions
 * - Optional grouped A–Z headers when browsing ALL with > 20 apps
 * - Auto-hides software keyboard on scroll
 * - Private Space vault footer (Personal) or Work quiet-mode banner (Work)
 */
@Composable
internal fun PhoneDrawerGridPage(
    gridState: LazyGridState,
    apps: List<AppEntry>,
    allProfileApps: List<AppEntry>,
    suggestedApps: List<AppEntry>,
    availableCategories: List<PhoneAppCategory>,
    selectedCategory: PhoneAppCategory,
    badges: Map<String, PhoneNotificationBadge>,
    config: PhoneLauncherConfig,
    isWorkPage: Boolean,
    isSearchMode: Boolean,
    hasPrivateVault: Boolean,
    privateApps: List<AppEntry>,
    privateUnlocked: Boolean,
    workProfile: AndroidUserProfileInfo?,
    onSelectCategory: (PhoneAppCategory) -> Unit,
    onLaunchApp: (AppEntry, Rect?) -> Unit,
    onLongPressApp: (AppEntry, Rect?) -> Unit,
    onTogglePrivateVault: () -> Unit,
    onToggleWorkPause: (() -> Unit)?,
    onHideKeyboard: () -> Unit,
    modifier: Modifier = Modifier,
    reducedMotion: Boolean = false,
    onDragAppToHome: ((AppEntry) -> Unit)? = null,
    hiddenCount: Int = 0,
    lockedCount: Int = 0,
    onOpenHiddenVault: (() -> Unit)? = null,
    onOpenLockedVault: (() -> Unit)? = null,
    ecoCfg: de.faserf.common.FaserfRuntimeConfig? = null,
    onUnavailableAppClick: ((de.faserf.common.FeatureAvailability) -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val cols = config.drawerColumns.coerceIn(3, 6)
    val showSuggestions = !isSearchMode && !isWorkPage
    val showCategoryChips = !isSearchMode && config.drawerCategoryChips && availableCategories.size > 1
    val showAlphabetHeaders = config.drawerAlphabetHeaders &&
        !isSearchMode &&
        selectedCategory == PhoneAppCategory.ALL &&
        apps.isNotEmpty()

    val sections = remember(apps, showAlphabetHeaders) {
        if (showAlphabetHeaders) groupAppsByLetter(apps) else emptyList()
    }
    val letterIndex = remember(apps, sections, showSuggestions, showCategoryChips, showAlphabetHeaders) {
        buildDrawerAlphabetIndex(apps, sections, showSuggestions, showCategoryChips, showAlphabetHeaders)
    }
    val letters = remember(letterIndex) { letterIndex.keys.toList() }

    // Hide software keyboard only on genuine user drags (never on layout shifts while typing).
    val hideKeyboardScroll = remember(onHideKeyboard) { createHideKeyboardOnUserScroll(onHideKeyboard) }

    // Reset scroll position to top when the active category changes (skip initial render).
    var lastCategory by remember { mutableStateOf(selectedCategory) }
    LaunchedEffect(selectedCategory) {
        if (lastCategory != selectedCategory) {
            lastCategory = selectedCategory
            gridState.scrollToItem(0)
        }
    }

    val itemAnimMod: Modifier = if (reducedMotion) Modifier else Modifier

    Box(modifier = modifier.fillMaxSize()) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(cols),
            contentPadding = PaddingValues(start = 12.dp, end = if (letters.size > 3 && !isSearchMode) 24.dp else 12.dp, top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(config.iconSpacing.drawerVerticalDp.dp),
            horizontalArrangement = Arrangement.spacedBy(config.iconSpacing.drawerHorizontalDp.dp),
            modifier = Modifier.fillMaxSize().nestedScroll(hideKeyboardScroll),
        ) {
            if (showSuggestions) {
                item(key = "dr_suggestions", span = { GridItemSpan(cols) }) {
                    DrawerSuggestedSection(
                        suggestedApps = suggestedApps,
                        allProfileApps = allProfileApps,
                        badges = badges,
                        config = config,
                        reducedMotion = reducedMotion,
                        onLaunchApp = { entry, rect -> onHideKeyboard(); onLaunchApp(entry, rect) },
                        onLongPressApp = onLongPressApp,
                        onDragAppToHome = onDragAppToHome,
                    )
                }
            }

            if (showCategoryChips) {
                item(key = "dr_category_chips", span = { GridItemSpan(cols) }) {
                    PhoneDrawerCategoryStrip(
                        categories = availableCategories,
                        selectedCategory = selectedCategory,
                        onSelect = onSelectCategory,
                        reducedMotion = reducedMotion,
                        modifier = Modifier.padding(top = if (showSuggestions) 4.dp else 0.dp, bottom = 4.dp, end = if (letters.size > 3 && !isSearchMode) 12.dp else 0.dp),
                    )
                }
            }

            if (!isSearchMode && selectedCategory != PhoneAppCategory.ALL && apps.isEmpty()) {
                item(key = "dr_empty_category", contentType = "empty", span = { GridItemSpan(cols) }) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.phone_drawer_empty_category),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.5.sp,
                        )
                    }
                }
            } else if (showAlphabetHeaders) {
                sections.forEach { section ->
                    item(key = "dr_hdr_${section.letter}", contentType = "letter_header", span = { GridItemSpan(cols) }) {
                        Text(
                            text = section.letter.toString(),
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.fillMaxWidth().padding(start = 6.dp, top = 8.dp, bottom = 2.dp),
                        )
                    }
                    items(
                        section.apps,
                        key = { "dr_${it.userSerial}_${it.packageName}" },
                        contentType = { "app_tile" },
                    ) { entry ->
                        val unavail = ecoCfg?.takeIf { app.flick.tv.apps.VirtualAppCatalogueBuilder.isVirtualPackage(entry.packageName) }
                            ?.let { de.faserf.common.FeatureAvailabilityResolver.forVirtualApp(it, entry.packageName) }
                            ?.takeIf { !it.available }
                        DrawerAppTile(
                            entry = entry,
                            config = config,
                            badgeCount = badges[entry.packageName]?.count ?: 0,
                            onClick = { rect ->
                                onHideKeyboard()
                                if (unavail != null && onUnavailableAppClick != null) onUnavailableAppClick(unavail)
                                else onLaunchApp(entry, rect)
                            },
                            onLongClick = { rect -> onLongPressApp(entry, rect) },
                            onDragAppToHome = onDragAppToHome,
                            unavailable = unavail != null,
                            modifier = itemAnimMod,
                        )
                    }
                }
            } else {
                items(
                    apps,
                    key = { "dr_${it.userSerial}_${it.packageName}" },
                    contentType = { "app_tile" },
                ) { entry ->
                    val unavail = ecoCfg?.takeIf { app.flick.tv.apps.VirtualAppCatalogueBuilder.isVirtualPackage(entry.packageName) }
                        ?.let { de.faserf.common.FeatureAvailabilityResolver.forVirtualApp(it, entry.packageName) }
                        ?.takeIf { !it.available }
                    DrawerAppTile(
                        entry = entry,
                        config = config,
                        badgeCount = badges[entry.packageName]?.count ?: 0,
                        onClick = { rect ->
                            onHideKeyboard()
                            if (unavail != null && onUnavailableAppClick != null) onUnavailableAppClick(unavail)
                            else onLaunchApp(entry, rect)
                        },
                        onLongClick = { rect -> onLongPressApp(entry, rect) },
                        onDragAppToHome = onDragAppToHome,
                        unavailable = unavail != null,
                        modifier = itemAnimMod,
                    )
                }
            }

            if (!isSearchMode && !isWorkPage && hasPrivateVault) {
                item(key = "private_space_card", span = { GridItemSpan(cols) }) {
                    PrivateSpaceHeaderCard(
                        unlocked = privateUnlocked,
                        reducedMotion = reducedMotion,
                        onToggle = onTogglePrivateVault,
                    )
                }
                item(key = "private_space_apps", span = { GridItemSpan(cols) }) {
                    AnimatedVisibility(
                        visible = privateUnlocked && privateApps.isNotEmpty(),
                        enter = if (reducedMotion) fadeIn(snap()) else expandVertically(FaserfMotion.spatialSnappy()) + fadeIn(FaserfMotion.fastTween()),
                        exit = if (reducedMotion) fadeOut(snap()) else shrinkVertically(FaserfMotion.fastTween()) + fadeOut(FaserfMotion.fastTween()),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(config.iconSpacing.drawerVerticalDp.dp)) {
                            privateApps.chunked(cols).forEach { rowApps ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(config.iconSpacing.drawerHorizontalDp.dp),
                                ) {
                                    rowApps.forEach { entry ->
                                        PhoneAdaptiveIconTile(
                                            entry = entry,
                                            config = config,
                                            showLabel = config.showDrawerLabels,
                                            fillCellWidth = true,
                                            labelColor = MaterialTheme.colorScheme.onSurface,
                                            themedOverride = config.themedDrawerIcons,
                                            onClick = { rect -> onHideKeyboard(); onLaunchApp(entry, rect) },
                                            onLongClick = { rect -> onLongPressApp(entry, rect) },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    repeat(cols - rowApps.size) { Box(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
            }

            if (!isSearchMode && isWorkPage && workProfile != null && onToggleWorkPause != null) {
                item(key = "work_pause_banner", span = { GridItemSpan(cols) }) {
                    PhoneDrawerWorkPauseBanner(
                        isPaused = workProfile.isQuietModeEnabled,
                        onToggle = onToggleWorkPause,
                        reducedMotion = reducedMotion,
                    )
                }
            }

            if (!isSearchMode && !isWorkPage && onOpenHiddenVault != null && onOpenLockedVault != null) {
                item(key = "drawer_vault_footer", span = { GridItemSpan(cols) }) {
                    de.faserf.designsystem.launcher.DrawerVaultFooterRow(
                        hiddenCount = hiddenCount,
                        lockedCount = lockedCount,
                        hiddenLabel = stringResource(R.string.vault_hidden_title),
                        lockedLabel = stringResource(R.string.vault_locked_title),
                        hiddenIcon = Icons.Rounded.VisibilityOff,
                        onOpenHidden = onOpenHiddenVault,
                        onOpenLocked = onOpenLockedVault,
                    )
                }
            }
        }

        if (!isSearchMode && letters.size > 3) {
            PhoneDrawerFastScroller(
                letters = letters,
                onSelectLetter = { letter ->
                    letterIndex[letter]?.let { target -> scope.launch { gridState.scrollToItem(target) } }
                },
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

@Composable
private fun DrawerSuggestedSection(
    suggestedApps: List<AppEntry>,
    allProfileApps: List<AppEntry>,
    badges: Map<String, PhoneNotificationBadge>,
    config: PhoneLauncherConfig,
    reducedMotion: Boolean,
    onLaunchApp: (AppEntry, Rect?) -> Unit,
    onLongPressApp: (AppEntry, Rect?) -> Unit,
    onDragAppToHome: ((AppEntry) -> Unit)? = null,
) {
    if (suggestedApps.isNotEmpty()) {
        Column(
            modifier = Modifier.animateContentSize(
                animationSpec = if (reducedMotion) snap() else FaserfMotion.spatialSnappy(),
            ),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.phone_drawer_suggested),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 6.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.56f))
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                suggestedApps.take(config.drawerColumns.coerceIn(3, 6)).forEach { entry ->
                    val sugBaseDp = when (config.drawerColumns.coerceIn(3, 6)) { 3 -> 64f; 4 -> 58f; 5 -> 50f; else -> 44f }
                    DrawerAppTile(
                        entry = entry,
                        config = config,
                        iconSize = (sugBaseDp * config.iconScale).dp,
                        badgeCount = badges[entry.packageName]?.count ?: 0,
                        isAiSuggestion = true,
                        onClick = { rect -> onLaunchApp(entry, rect) },
                        onLongClick = { rect -> onLongPressApp(entry, rect) },
                        onDragAppToHome = onDragAppToHome,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    } else {
        PixelAppSuggestionsRow(
            uiSurface = "drawer",
            maxCount = config.drawerColumns.coerceIn(3, 6),
            onLaunchPackage = { pkg ->
                allProfileApps.firstOrNull { it.packageName == pkg }?.let { onLaunchApp(it, null) }
            },
        )
    }
}

@Composable
private fun DrawerAppTile(
    entry: AppEntry,
    config: PhoneLauncherConfig,
    badgeCount: Int,
    onClick: (Rect?) -> Unit,
    onLongClick: (Rect?) -> Unit,
    onDragAppToHome: ((AppEntry) -> Unit)?,
    modifier: Modifier = Modifier,
    iconSize: Dp = (when (config.drawerColumns.coerceIn(3, 6)) { 3 -> 64f; 4 -> 58f; 5 -> 50f; else -> 44f } * config.iconScale).dp,
    isAiSuggestion: Boolean = false,
    unavailable: Boolean = false,
) {
    val view = LocalView.current
    val currentEntry by rememberUpdatedState(entry)
    val currentOnDragToHome by rememberUpdatedState(onDragAppToHome)
    val dragEnabled = onDragAppToHome != null
    val tracker = if (dragEnabled) {
        remember(entry.packageName, entry.userSerial) {
            DrawerDragToHomeTracker {
                PhoneHaptics.confirm(view)
                currentOnDragToHome?.invoke(currentEntry)
            }
        }
    } else {
        null
    }
    Box(modifier = modifier) {
        PhoneAdaptiveIconTile(
            entry = entry, config = config, showLabel = config.showDrawerLabels,
            iconSize = iconSize, badgeCount = badgeCount, isAiSuggestion = isAiSuggestion,
            fillCellWidth = true, labelColor = MaterialTheme.colorScheme.onSurface,
            themedOverride = config.themedDrawerIcons,
            onClick = onClick, onLongClick = onLongClick,
            onDragStart = tracker?.let { t -> { _ -> t.start() } },
            onDragMove = tracker?.let { t -> { delta -> t.move(delta) } },
            onDragEnd = tracker?.let { t -> { t.end() } },
            modifier = if (unavailable) Modifier.featureAvailabilityVisual(false) else Modifier,
        )
        if (unavailable) {
            FeatureUnavailableBadge(hint = "", compact = true, modifier = Modifier.align(Alignment.TopEnd).padding(2.dp))
        }
    }
}
