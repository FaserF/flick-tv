// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import app.flick.tv.homeassistant.HaControl
import de.faserf.hamqtt.PhoneNotificationBadge
import de.faserf.plugin.PluginSearchHit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 120Hz Pixel-style All Apps Drawer & Universal Search:
 * - Swipeable Personal ↔ Work `HorizontalPager` with smooth sliding segment indicator
 * - Zero-hardcode hybrid app categorization (`ApplicationInfo.category` + `PackageManager` capabilities + optional AI)
 * - Scrolling Suggested Apps row, ultra-compact category micro-chips, grouped A–Z headers, finger-tracking scroller
 * - Biometric / Device-Credential Private Space vault footer & Work quiet-mode banner
 * - Universal Search (Apps, Math, HA toggles, Contacts, Shortcuts, Plugins, Web, AI) with `imePadding()`
 */
@Composable
fun PhoneUniversalSearchDrawer(
    apps: List<AppEntry>,
    suggestedApps: List<AppEntry>,
    homeControls: List<HaControl>,
    badges: Map<String, PhoneNotificationBadge>,
    config: PhoneLauncherConfig,
    motion: PhoneDrawerMotion,
    searchQuery: String,
    focusSearchTrigger: Int,
    onSearchChange: (String) -> Unit,
    onLaunchApp: (AppEntry, Rect?) -> Unit,
    onLongPressApp: (AppEntry, Rect?) -> Unit,
    onToggleHaControl: (HaControl) -> Unit,
    onAskAi: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    pluginSearchProvider: (suspend (String) -> List<PluginSearchHit>)? = null,
    onOpenPluginHit: ((PluginSearchHit) -> Unit)? = null,
    ecoCfg: de.faserf.common.FaserfRuntimeConfig = de.faserf.common.FaserfRuntimeConfig(),
    onOpenCinemaItem: ((String) -> Unit)? = null,
    onOpenMusicHub: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    val personalGridState = rememberLazyGridState()
    val workGridState = rememberLazyGridState()
    val searchGridState = rememberLazyGridState()

    var selectedCategory by remember { mutableStateOf(PhoneAppCategory.ALL) }
    var privateUnlocked by remember { mutableStateOf(false) }
    var profiles by remember { mutableStateOf<List<AndroidUserProfileInfo>>(emptyList()) }
    var contactMatches by remember { mutableStateOf<List<PhoneContactMatch>>(emptyList()) }
    var shortcutIndex by remember { mutableStateOf<List<PhoneShortcutMatch>>(emptyList()) }
    var shortcutMatches by remember { mutableStateOf<List<PhoneShortcutMatch>>(emptyList()) }
    var appSearchHits by remember { mutableStateOf<List<IndexedSearchHit>>(emptyList()) }
    var pluginHits by remember { mutableStateOf<List<PluginSearchHit>>(emptyList()) }
    var liveBundle by remember { mutableStateOf(LiveSearchBundle()) }

    val capabilities by PhoneAppCategorizer.capabilities.collectAsState()
    val aiOverrides by PhoneAppAiCategorizer.overrides.collectAsState()

    val personalApps = remember(apps) { apps.filter { !it.isWorkProfile && !it.isPrivateSpace } }
    val workApps = remember(apps) { apps.filter { it.isWorkProfile } }
    val privateApps = remember(apps) { apps.filter { it.isPrivateSpace } }
    val workProfile = remember(profiles) { profiles.firstOrNull { it.kind == UserProfileKind.WORK } }
    val privateProfile = remember(profiles) { profiles.firstOrNull { it.kind == UserProfileKind.PRIVATE_SPACE } }
    val hasWorkTab = workProfile != null || workApps.isNotEmpty()
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { if (hasWorkTab) 2 else 1 })
    val onWorkPage = hasWorkTab && pagerState.currentPage == 1

    LaunchedEffect(apps.size) { profiles = withContext(Dispatchers.IO) { PhoneProfileSupport.listProfiles(context) } }
    LaunchedEffect(apps, config.drawerAiCategorization) {
        val snap = withContext(Dispatchers.IO) { if (capabilities.isEmpty()) PhoneAppCategorizer.refreshCapabilities(context) else capabilities }
        PhoneAppAiCategorizer.refreshIfNeeded(context, apps, PhoneAppCategorizer.resolveAll(apps, snap), config.drawerAiCategorization)
    }
    LaunchedEffect(personalApps.size) {
        shortcutIndex = withContext(Dispatchers.IO) {
            personalApps.flatMap { app -> PhoneShortcuts.loadForPackage(context, app.packageName, 3).map { PhoneShortcutMatch(app.packageName, it.id, it.shortLabel.ifBlank { it.longLabel }, it.intentUri) } }.filter { it.label.isNotBlank() }
        }
    }
    LaunchedEffect(searchQuery, pluginSearchProvider) {
        val provider = pluginSearchProvider ?: run { pluginHits = emptyList(); return@LaunchedEffect }
        val q = searchQuery.trim()
        if (q.length < 2) { pluginHits = emptyList(); return@LaunchedEffect }
        delay(180); pluginHits = runCatching { provider(q) }.getOrDefault(emptyList()).take(6)
    }
    LaunchedEffect(searchQuery, shortcutIndex) {
        val q = searchQuery.trim()
        if (q.length < 2) { contactMatches = emptyList(); shortcutMatches = emptyList(); appSearchHits = emptyList(); liveBundle = LiveSearchBundle(); return@LaunchedEffect }
        delay(90L); val ql = q.lowercase()
        shortcutMatches = shortcutIndex.filter { it.label.lowercase().contains(ql) }.take(4)
        contactMatches = LocalCalendarAndContactsProvider.searchContacts(context, q)
        appSearchHits = PhoneAppSearchIndexer.search(context, q, limit = 6)
        delay(90L)
        liveBundle = PhoneLiveSearchEngine.searchAll(q, ecoCfg, config)
    }
    LaunchedEffect(focusSearchTrigger) {
        if (focusSearchTrigger > 0) {
            val settled = withTimeoutOrNull(450L) { snapshotFlow { motion.isSettledOpen }.first { it } } ?: false
            if (settled) {
                withFrameNanos {}
                runCatching { focusRequester.requestFocus() }
                keyboard?.show()
            }
        }
    }
    DisposableEffect(Unit) { onDispose { PhoneAppSearchIndexer.closeSession() } }

    val unlockLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) { privateUnlocked = true; privateProfile?.let { PhoneProfileSupport.setProfileQuietMode(context, it.userHandle, false) } }
    }

    val effectiveOverrides = if (config.drawerAiCategorization) aiOverrides else emptyMap()
    val resolvedPersonal = remember(personalApps, capabilities, effectiveOverrides) { PhoneAppCategorizer.resolveAll(personalApps, capabilities, effectiveOverrides) }
    val resolvedWork = remember(workApps, capabilities, effectiveOverrides) { PhoneAppCategorizer.resolveAll(workApps, capabilities, effectiveOverrides) }
    val personalCategories = remember(personalApps, resolvedPersonal, config.hiddenPackages) { PhoneAppCategorizer.availableCategories(personalApps.filter { it.packageName !in config.hiddenPackages }, resolvedPersonal) }
    val workCategories = remember(workApps, resolvedWork, config.hiddenPackages) { PhoneAppCategorizer.availableCategories(workApps.filter { it.packageName !in config.hiddenPackages }, resolvedWork) }
    val activeCategories = if (onWorkPage) workCategories else personalCategories
    LaunchedEffect(activeCategories) { if (selectedCategory != PhoneAppCategory.ALL && selectedCategory !in activeCategories) selectedCategory = PhoneAppCategory.ALL }

    val personalFiltered = remember(personalApps, selectedCategory, config.hiddenPackages, resolvedPersonal) { PhoneSearchEngine.filterByCategory(personalApps, selectedCategory, config.hiddenPackages, resolvedPersonal) }
    val workFiltered = remember(workApps, selectedCategory, config.hiddenPackages, resolvedWork) { PhoneSearchEngine.filterByCategory(workApps, selectedCategory, config.hiddenPackages, resolvedWork) }
    val searchPool = if (onWorkPage) workApps else personalApps
    val searchIndex = remember(searchPool) { PhoneSearchIndex(searchPool) }
    val searchResults = remember(searchQuery, searchIndex, config.hiddenPackages, homeControls, appSearchHits) {
        val base = PhoneSearchEngine.search(searchQuery, searchPool, config.hiddenPackages, homeControls, precomputed = searchIndex)
        if (appSearchHits.isEmpty()) base else {
            val hitPkgs = appSearchHits.mapTo(HashSet()) { it.packageName }
            base.copy(apps = (base.apps + searchPool.filter { it.packageName in hitPkgs && it.packageName !in config.hiddenPackages }).distinctBy { "${it.userSerial}_${it.packageName}" })
        }
    }

    val isSearchMode = searchQuery.isNotBlank()
    val density = LocalDensity.current
    val isImeVisible = WindowInsets.ime.getBottom(density) > 0
    val searchAtTop = isImeVisible || isSearchMode
    val activeGridState = when {
        isSearchMode -> searchGridState
        onWorkPage -> workGridState
        else -> personalGridState
    }
    val nestedScroll = remember(motion, activeGridState) {
        motion.createDrawerNestedScroll {
            activeGridState.firstVisibleItemIndex == 0 && activeGridState.firstVisibleItemScrollOffset == 0
        }
    }

    val backdropTop = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = (config.drawerOpacity * 0.94f).coerceIn(0.60f, 0.98f))
    val backdropBottom = MaterialTheme.colorScheme.surface.copy(alpha = config.drawerOpacity.coerceIn(0.65f, 1.0f))
    val togglePrivateVault: () -> Unit = {
        handleTogglePrivateVault(context, privateProfile, privateUnlocked, { unlockLauncher.launch(it) }) { privateUnlocked = it }
    }
    val toggleWorkPause: (() -> Unit)? = workProfile?.let { wp ->
        { PhoneProfileSupport.setProfileQuietMode(context, wp.userHandle, !wp.isQuietModeEnabled); scope.launch { profiles = withContext(Dispatchers.IO) { PhoneProfileSupport.listProfiles(context) } } }
    }

    val searchBarSlot: @Composable () -> Unit = {
        PhoneDrawerSearchPill(
            query = searchQuery,
            focusRequester = focusRequester,
            onQueryChange = onSearchChange,
            onSubmit = {
                val top = searchResults.apps.firstOrNull()
                if (top != null) { keyboard?.hide(); onLaunchApp(top, null) }
                else if (searchQuery.isNotBlank()) { keyboard?.hide(); PhoneSystemActions.openWebSearch(context, searchQuery) }
            },
            onClose = { keyboard?.hide(); onClose() },
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
    val profileBarSlot: @Composable () -> Unit = {
        if (!isSearchMode && hasWorkTab) {
            PhoneDrawerProfileSegmentBar(
                pagerState = pagerState,
                personalLabel = stringResource(R.string.phone_tab_personal),
                workLabel = stringResource(R.string.phone_tab_work),
                onSelectPage = { idx -> scope.launch { pagerState.animateScrollToPage(idx) } },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(backdropTop, backdropBottom)))
            .nestedScroll(nestedScroll)
            .statusBarsPadding()
            .displayCutoutPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(top = 10.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.align(Alignment.CenterHorizontally).width(38.dp).height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.36f)),
            )
            if (searchAtTop) {
                searchBarSlot()
                profileBarSlot()
            }
            if (isSearchMode) {
                Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PhoneLiveSearchResultsSection(
                        query = searchQuery.trim(),
                        bundle = liveBundle,
                        showStoreSearchChip = config.liveSearchStore && searchQuery.trim().length >= 2,
                        onOpenCinemaItem = { id -> onSearchChange(""); onClose(); onOpenCinemaItem?.invoke(id) },
                        onOpenMusicHub = { onSearchChange(""); onClose(); onOpenMusicHub?.invoke() },
                        onHideKeyboard = { keyboard?.hide() },
                    )
                    PhoneDrawerSearchExtras(searchResults, contactMatches, shortcutMatches, pluginHits, onToggleHaControl, { keyboard?.hide() }, onOpenPluginHit)
                }
                PhoneDrawerGridPage(
                    gridState = searchGridState, apps = searchResults.apps, allProfileApps = searchPool,
                    suggestedApps = emptyList(), availableCategories = emptyList(), selectedCategory = PhoneAppCategory.ALL,
                    badges = badges, config = config, isWorkPage = onWorkPage, isSearchMode = true,
                    hasPrivateVault = false, privateApps = emptyList(), privateUnlocked = false, workProfile = null,
                    onSelectCategory = {}, onLaunchApp = onLaunchApp, onLongPressApp = onLongPressApp,
                    onTogglePrivateVault = {}, onToggleWorkPause = null, onHideKeyboard = { keyboard?.hide() },
                    modifier = Modifier.weight(1f),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SearchDispatchPill(Icons.Rounded.AutoAwesome, stringResource(R.string.phone_search_ask_ai, searchQuery), Modifier.weight(1f)) {
                        keyboard?.hide(); onAskAi(searchQuery)
                    }
                    SearchDispatchPill(Icons.Rounded.Search, stringResource(R.string.phone_search_web)) {
                        keyboard?.hide(); PhoneSystemActions.openWebSearch(context, searchQuery)
                    }
                }
            } else {
                HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth().weight(1f)) { page ->
                    val pageIsWork = hasWorkTab && page == 1
                    PhoneDrawerGridPage(
                        gridState = if (pageIsWork) workGridState else personalGridState,
                        apps = if (pageIsWork) workFiltered else personalFiltered,
                        allProfileApps = if (pageIsWork) workApps else personalApps,
                        suggestedApps = if (pageIsWork) emptyList() else suggestedApps,
                        availableCategories = if (pageIsWork) workCategories else personalCategories,
                        selectedCategory = selectedCategory, badges = badges, config = config,
                        isWorkPage = pageIsWork, isSearchMode = false,
                        hasPrivateVault = !pageIsWork && (privateProfile != null || privateApps.isNotEmpty()),
                        privateApps = privateApps, privateUnlocked = privateUnlocked,
                        workProfile = if (pageIsWork) workProfile else null,
                        onSelectCategory = { selectedCategory = it }, onLaunchApp = onLaunchApp,
                        onLongPressApp = onLongPressApp, onTogglePrivateVault = togglePrivateVault,
                        onToggleWorkPause = if (pageIsWork) toggleWorkPause else null,
                        onHideKeyboard = { keyboard?.hide() },
                    )
                }
            }
            if (!searchAtTop) {
                profileBarSlot()
                searchBarSlot()
            }
        }
    }
}
