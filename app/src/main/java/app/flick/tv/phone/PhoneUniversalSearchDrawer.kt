// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.VirtualAppCatalogueBuilder
import app.flick.tv.homeassistant.HaControl
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.hamqtt.PhoneNotificationBadge
import de.faserf.plugin.PluginSearchHit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 120Hz Pixel-style All Apps Drawer & Universal Search:
 * - Single permanently-mounted bottom search bar riding smoothly above the IME (never recreated!)
 * - Animated Browse <-> Search transition via `AnimatedContent` + `FaserfMotion`
 * - Scrollable Universal Search feed (apps, math, HA toggles, live cards, contacts, shortcuts, plugins)
 * - Swipeable Personal <-> Work `HorizontalPager` with sliding segment indicator
 * - Biometric / Device-Credential Private Space vault footer & Work quiet-mode banner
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
    reducedMotion: Boolean = false,
    pluginSearchProvider: (suspend (String) -> List<PluginSearchHit>)? = null,
    onOpenPluginHit: ((PluginSearchHit) -> Unit)? = null,
    ecoCfg: de.faserf.common.FaserfRuntimeConfig = de.faserf.common.FaserfRuntimeConfig(),
    onOpenCinemaItem: ((String) -> Unit)? = null,
    onOpenMusicHub: (() -> Unit)? = null,
    onDragAppToHome: ((AppEntry) -> Unit)? = null,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    val autoKeyboardEnabled by rememberUpdatedState(config.drawerAutoKeyboard)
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
    var isLiveSearching by remember { mutableStateOf(false) }

    val capabilities by PhoneAppCategorizer.capabilities.collectAsState()
    val aiOverrides by PhoneAppAiCategorizer.overrides.collectAsState()

    val personalApps = remember(apps) {
        VirtualAppCatalogueBuilder.sortCatalogueAlpha(
            DuplicateMediaAppLabeler.disambiguateOriginalMediaApps(apps.filter { !it.isWorkProfile && !it.isPrivateSpace }),
        )
    }
    val workApps = remember(apps) {
        VirtualAppCatalogueBuilder.sortCatalogueAlpha(apps.filter { it.isWorkProfile })
    }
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
            personalApps.flatMap { app ->
                PhoneShortcuts.loadForPackage(context, app.packageName, 3).map {
                    PhoneShortcutMatch(app.packageName, it.id, it.shortLabel.ifBlank { it.longLabel }, it.intentUri)
                }
            }.filter { it.label.isNotBlank() }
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
        if (q.length < 2) {
            contactMatches = emptyList()
            shortcutMatches = emptyList()
            appSearchHits = emptyList()
            liveBundle = LiveSearchBundle()
            isLiveSearching = false
            return@LaunchedEffect
        }
        delay(90L)
        val ql = q.lowercase()
        shortcutMatches = shortcutIndex.filter { it.label.lowercase().contains(ql) }.take(4)
        contactMatches = LocalCalendarAndContactsProvider.searchContacts(context, q)
        appSearchHits = PhoneAppSearchIndexer.search(context, q, limit = 6)
        delay(90L)
        isLiveSearching = true
        try {
            val eco = (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem
            liveBundle = PhoneLiveSearchEngine.searchAll(q, ecoCfg, config, ecosystem = eco)
        } finally {
            isLiveSearching = false
        }
    }
    suspend fun requestDrawerSearchKeyboard() {
        withFrameNanos {}
        runCatching { focusRequester.requestFocus() }
        keyboard?.show()
        withFrameNanos {}
        keyboard?.show()
        val imm = context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        runCatching { imm?.showSoftInput(view, 0) }
    }
    LaunchedEffect(focusSearchTrigger) {
        if (focusSearchTrigger > 0) {
            val settled = withTimeoutOrNull(2_500L) { snapshotFlow { motion.isSettledOpen }.first { it } } ?: false
            if (settled && shouldRequestSearchFocus(motion.currentFraction())) {
                requestDrawerSearchKeyboard()
            }
        }
    }
    LaunchedEffect(motion) {
        var wasOpen = motion.isSettledOpen
        snapshotFlow { motion.isSettledOpen }
            .distinctUntilChanged()
            .collect { nowOpen ->
                if (shouldStartAutoKeyboardOnDrawerTransition(wasOpen, nowOpen, autoKeyboardEnabled) &&
                    shouldAutoOpenDrawerKeyboard(autoKeyboardEnabled, nowOpen, motion.isDragging)
                ) {
                    requestDrawerSearchKeyboard()
                }
                wasOpen = nowOpen
            }
    }
    LaunchedEffect(motion) {
        snapshotFlow { motion.currentFraction() }
            .distinctUntilChanged()
            .collect { frac ->
                if (shouldClearSearchFocusOnClose(frac)) {
                    focusManager.clearFocus()
                    keyboard?.hide()
                }
            }
    }
    DisposableEffect(Unit) { onDispose { PhoneAppSearchIndexer.closeSession() } }

    val unlockLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            privateUnlocked = true
            privateProfile?.let { PhoneProfileSupport.setProfileQuietMode(context, it.userHandle, false) }
        }
    }
    val voiceSearchLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = PhoneSystemActions.extractTopVoiceResult(res.data)
            if (!spoken.isNullOrBlank()) {
                onSearchChange(spoken)
            }
        }
    }
    val startDrawerVoiceSearch: () -> Unit = {
        val intent = PhoneSystemActions.buildVoiceSearchIntent()
        val ok = runCatching {
            if (intent.resolveActivity(context.packageManager) != null) {
                voiceSearchLauncher.launch(intent)
                true
            } else {
                false
            }
        }.getOrDefault(false)
        if (!ok) {
            onAskAi(searchQuery)
        }
    }

    val effectiveOverrides = if (config.drawerAiCategorization) aiOverrides else emptyMap()
    val excludedPkgs = config.excludedPackages
    val resolvedPersonal = remember(personalApps, capabilities, effectiveOverrides) { PhoneAppCategorizer.resolveAll(personalApps, capabilities, effectiveOverrides) }
    val resolvedWork = remember(workApps, capabilities, effectiveOverrides) { PhoneAppCategorizer.resolveAll(workApps, capabilities, effectiveOverrides) }
    val personalCategories = remember(personalApps, resolvedPersonal, excludedPkgs) { PhoneAppCategorizer.availableCategories(personalApps.filter { it.packageName !in excludedPkgs }, resolvedPersonal) }
    val workCategories = remember(workApps, resolvedWork, excludedPkgs) { PhoneAppCategorizer.availableCategories(workApps.filter { it.packageName !in excludedPkgs }, resolvedWork) }
    val activeCategories = if (onWorkPage) workCategories else personalCategories
    LaunchedEffect(activeCategories) {
        if (selectedCategory != PhoneAppCategory.ALL && selectedCategory !in activeCategories) selectedCategory = PhoneAppCategory.ALL
    }

    val personalFiltered = remember(personalApps, selectedCategory, excludedPkgs, resolvedPersonal) { PhoneSearchEngine.filterByCategory(personalApps, selectedCategory, excludedPkgs, resolvedPersonal) }
    val workFiltered = remember(workApps, selectedCategory, excludedPkgs, resolvedWork) { PhoneSearchEngine.filterByCategory(workApps, selectedCategory, excludedPkgs, resolvedWork) }
    val searchPool = if (onWorkPage) workApps else personalApps
    val searchIndex = remember(searchPool) { PhoneSearchIndex(searchPool) }
    val recentPackages = remember(focusSearchTrigger, searchQuery) { PhoneRecentAppsTracker.recentList() }
    val searchResults = remember(searchQuery, searchIndex, excludedPkgs, homeControls, appSearchHits, recentPackages) {
        val base = PhoneSearchEngine.search(
            query = searchQuery,
            apps = searchPool,
            hiddenPackages = excludedPkgs,
            homeControls = homeControls,
            precomputed = searchIndex,
            recentPackages = recentPackages,
        )
        if (appSearchHits.isEmpty()) base else {
            val hitPkgs = appSearchHits.mapTo(HashSet()) { it.packageName }
            base.copy(apps = (base.apps + searchPool.filter { it.packageName in hitPkgs && it.packageName !in excludedPkgs }).distinctBy { "${it.userSerial}_${it.packageName}" })
        }
    }

    val isSearchMode = searchQuery.isNotBlank()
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

    val baseAlpha = config.drawerOpacity.coerceIn(0.45f, 1.0f)
    val backdropTop = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = (baseAlpha * 0.88f).coerceIn(0.38f, 0.96f))
    val backdropBottom = MaterialTheme.colorScheme.surface.copy(alpha = baseAlpha)
    val togglePrivateVault: () -> Unit = {
        handleTogglePrivateVault(context, privateProfile, privateUnlocked, { unlockLauncher.launch(it) }) { privateUnlocked = it }
    }
    val vaultAuth = rememberVaultAuthRequester()
    val prefsStore = remember(context) { PhoneLauncherPrefsStore.get(context) }
    var openVaultKind by remember { mutableStateOf<de.faserf.designsystem.launcher.AppVaultKind?>(null) }
    val hiddenAuthTitle = stringResource(R.string.vault_hidden_title)
    val lockedAuthTitle = stringResource(R.string.vault_locked_title)
    val vaultAuthDesc = stringResource(R.string.vault_auth_prompt_desc)

    val toggleWorkPause: (() -> Unit)? = workProfile?.let { wp ->
        {
            PhoneProfileSupport.setProfileQuietMode(context, wp.userHandle, !wp.isQuietModeEnabled)
            scope.launch { profiles = withContext(Dispatchers.IO) { PhoneProfileSupport.listProfiles(context) } }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .clip(LauncherShapeTokens.SheetTop)
            .background(Brush.verticalGradient(listOf(backdropTop, backdropBottom)))
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
                shape = LauncherShapeTokens.SheetTop,
            )
            .nestedScroll(nestedScroll)
            .displayCutoutPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(top = 10.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier.align(Alignment.CenterHorizontally).width(38.dp).height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.36f)),
            )

            if (!isSearchMode && hasWorkTab) {
                PhoneDrawerProfileSegmentBar(
                    pagerState = pagerState,
                    personalLabel = stringResource(R.string.phone_tab_personal),
                    workLabel = stringResource(R.string.phone_tab_work),
                    onSelectPage = { idx -> scope.launch { pagerState.animateScrollToPage(idx) } },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            AnimatedContent(
                targetState = isSearchMode,
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(snap()) togetherWith fadeOut(snap())
                    } else {
                        (fadeIn(FaserfMotion.fastTween()) + slideInVertically(FaserfMotion.spatialSnappy()) { it / 16 }) togetherWith
                            fadeOut(FaserfMotion.fastTween())
                    }
                },
                label = "drawer_browse_search_mode",
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) { searching ->
                if (searching) {
                    PhoneDrawerSearchContent(
                        gridState = searchGridState,
                        searchQuery = searchQuery,
                        searchResults = searchResults,
                        contactMatches = contactMatches,
                        shortcutMatches = shortcutMatches,
                        pluginHits = pluginHits,
                        liveBundle = liveBundle,
                        badges = badges,
                        config = config,
                        reducedMotion = reducedMotion,
                        onLaunchApp = onLaunchApp,
                        onLongPressApp = onLongPressApp,
                        onToggleHaControl = onToggleHaControl,
                        onOpenPluginHit = onOpenPluginHit,
                        onOpenCinemaItem = { id -> onSearchChange(""); onClose(); onOpenCinemaItem?.invoke(id) },
                        onOpenMusicHub = { onSearchChange(""); onClose(); onOpenMusicHub?.invoke() },
                        onHideKeyboard = { keyboard?.hide() },
                        onAskGoogleAi = { q -> PhoneSystemActions.openGoogleAiSearch(context, q) },
                        onWebSearch = { q -> PhoneSystemActions.openWebSearch(context, q) },
                    )
                } else {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize().testTag("drawer/browse_pager"),
                    ) { page ->
                        val pageIsWork = hasWorkTab && page == 1
                        PhoneDrawerGridPage(
                            gridState = if (pageIsWork) workGridState else personalGridState,
                            apps = if (pageIsWork) workFiltered else personalFiltered,
                            allProfileApps = if (pageIsWork) workApps else personalApps,
                            suggestedApps = if (pageIsWork) emptyList() else suggestedApps,
                            availableCategories = if (pageIsWork) workCategories else personalCategories,
                            selectedCategory = selectedCategory,
                            badges = badges,
                            config = config,
                            isWorkPage = pageIsWork,
                            isSearchMode = false,
                            hasPrivateVault = !pageIsWork && (privateProfile != null || privateApps.isNotEmpty()),
                            privateApps = privateApps,
                            privateUnlocked = privateUnlocked,
                            workProfile = if (pageIsWork) workProfile else null,
                            reducedMotion = reducedMotion,
                            onSelectCategory = { selectedCategory = it },
                            onLaunchApp = onLaunchApp,
                            onLongPressApp = onLongPressApp,
                            onDragAppToHome = onDragAppToHome,
                            onTogglePrivateVault = togglePrivateVault,
                            onToggleWorkPause = if (pageIsWork) toggleWorkPause else null,
                            onHideKeyboard = { keyboard?.hide() },
                            hiddenCount = config.hiddenPackages.size,
                            lockedCount = config.lockedPackages.size,
                            onOpenHiddenVault = {
                                if (config.hiddenAppsAuthRequired) {
                                    vaultAuth.verify(hiddenAuthTitle, vaultAuthDesc) { ok ->
                                        if (ok) openVaultKind = de.faserf.designsystem.launcher.AppVaultKind.HIDDEN
                                    }
                                } else {
                                    openVaultKind = de.faserf.designsystem.launcher.AppVaultKind.HIDDEN
                                }
                            },
                            onOpenLockedVault = {
                                vaultAuth.verify(lockedAuthTitle, vaultAuthDesc) { ok ->
                                    if (ok) openVaultKind = de.faserf.designsystem.launcher.AppVaultKind.LOCKED
                                }
                            },
                        )
                    }
                }
            }

            PhoneDrawerSearchDispatchBar(
                searchQuery = searchQuery,
                reducedMotion = reducedMotion,
                onAskAi = { keyboard?.hide(); PhoneSystemActions.openGoogleAiSearch(context, searchQuery) },
                onWebSearch = { keyboard?.hide(); PhoneSystemActions.openWebSearch(context, searchQuery) },
            )

            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PhoneDrawerUniversalSearchBar(
                    query = searchQuery,
                    focusRequester = focusRequester,
                    onQueryChange = onSearchChange,
                    onSubmit = {
                        val top = searchResults.apps.firstOrNull()
                        if (top != null && PhoneSearchEngine.isStrongAppMatch(searchQuery, top)) {
                            keyboard?.hide()
                            onLaunchApp(top, null)
                        } else if (searchQuery.isNotBlank()) {
                            keyboard?.hide()
                            PhoneSystemActions.openGoogleAiSearch(context, searchQuery)
                        }
                    },
                    onVoiceClick = startDrawerVoiceSearch,
                    onClose = { keyboard?.hide(); focusManager.clearFocus(); onClose() },
                    isLiveSearching = isLiveSearching,
                    reducedMotion = reducedMotion,
                )
            }
        }

        openVaultKind?.let { kind ->
            PhoneAppVaultModal(
                kind = kind,
                allApps = personalApps + workApps,
                config = config,
                onLaunchApp = onLaunchApp,
                onUpdatePackages = { next ->
                    prefsStore.update { cur ->
                        if (kind == de.faserf.designsystem.launcher.AppVaultKind.HIDDEN) cur.copy(hiddenPackages = next)
                        else cur.copy(lockedPackages = next)
                    }
                },
                onToggleHiddenAuth = { req ->
                    prefsStore.update { it.copy(hiddenAppsAuthRequired = req) }
                },
                onDismiss = { openVaultKind = null },
            )
        }
    }
}
