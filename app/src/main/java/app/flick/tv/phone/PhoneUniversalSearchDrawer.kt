// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shortcut
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import app.flick.tv.homeassistant.HaControl
import de.faserf.feature.pixelai.PixelAppSuggestionsRow
import de.faserf.hamqtt.PhoneNotificationBadge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ProfileTab { PERSONAL, WORK }

/**
 * 120Hz All Apps Drawer & Universal Search:
 * - Automatic **Work** profile tab when a managed Work profile exists
 * - Biometric / Device-Credential lockable **Private Space** vault at bottom
 * - `AppSearchManager`, Contacts, deep Launcher Shortcuts, Math, HA toggles, Web (`ACTION_WEB_SEARCH`)
 * - Wired `PixelAppSuggestionsRow` + UsageStats fallback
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
    pluginSearchProvider: (suspend (String) -> List<de.faserf.plugin.PluginSearchHit>)? = null,
    onOpenPluginHit: ((de.faserf.plugin.PluginSearchHit) -> Unit)? = null,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val clipboard = LocalClipboardManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()
    val focusRequester = remember { FocusRequester() }
    var selectedCategory by remember { mutableStateOf(PhoneAppCategory.ALL) }
    var activeProfileTab by remember { mutableStateOf(ProfileTab.PERSONAL) }
    var activeLetter by remember { mutableStateOf<Char?>(null) }
    var scrollerHeightPx by remember { mutableIntStateOf(1) }
    var privateUnlocked by remember { mutableStateOf(false) }

    var profiles by remember { mutableStateOf<List<AndroidUserProfileInfo>>(emptyList()) }
    LaunchedEffect(apps.size) {
        profiles = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            PhoneProfileSupport.listProfiles(context)
        }
    }
    val workProfile = remember(profiles) { profiles.firstOrNull { it.kind == UserProfileKind.WORK } }
    val privateProfile = remember(profiles) { profiles.firstOrNull { it.kind == UserProfileKind.PRIVATE_SPACE } }

    val personalApps = remember(apps) { apps.filter { !it.isWorkProfile && !it.isPrivateSpace } }
    val workApps = remember(apps) { apps.filter { it.isWorkProfile } }
    val privateApps = remember(apps) { apps.filter { it.isPrivateSpace } }
    val hasWorkTab = workProfile != null || workApps.isNotEmpty()
    val activeProfileApps = if (activeProfileTab == ProfileTab.WORK && hasWorkTab) workApps else personalApps
    val searchIndex = remember(activeProfileApps) { PhoneSearchIndex(activeProfileApps) }

    var contactMatches by remember { mutableStateOf<List<PhoneContactMatch>>(emptyList()) }
    var shortcutIndex by remember { mutableStateOf<List<PhoneShortcutMatch>>(emptyList()) }
    var shortcutMatches by remember { mutableStateOf<List<PhoneShortcutMatch>>(emptyList()) }
    var appSearchHits by remember { mutableStateOf<List<IndexedSearchHit>>(emptyList()) }
    var pluginHits by remember { mutableStateOf<List<de.faserf.plugin.PluginSearchHit>>(emptyList()) }
    LaunchedEffect(searchQuery, pluginSearchProvider) {
        val provider = pluginSearchProvider ?: run { pluginHits = emptyList(); return@LaunchedEffect }
        val q = searchQuery.trim()
        if (q.length < 2) { pluginHits = emptyList(); return@LaunchedEffect }
        kotlinx.coroutines.delay(180)
        pluginHits = runCatching { provider(q) }.getOrDefault(emptyList()).take(6)
    }

    DisposableEffect(Unit) {
        onDispose { PhoneAppSearchIndexer.closeSession() }
    }

    // One-shot async A-Z shortcut index so keystrokes never trigger 30x Binder IPCs.
    LaunchedEffect(personalApps.size) {
        shortcutIndex = withContext(Dispatchers.IO) {
            personalApps.flatMap { app ->
                PhoneShortcuts.loadForPackage(context, app.packageName, limit = 3).map { sc ->
                    PhoneShortcutMatch(app.packageName, sc.id, sc.shortLabel.ifBlank { sc.longLabel }, sc.intentUri)
                }
            }.filter { it.label.isNotBlank() }
        }
    }

    val unlockLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            privateUnlocked = true
            privateProfile?.let { PhoneProfileSupport.setProfileQuietMode(context, it.userHandle, false) }
        }
    }

    LaunchedEffect(focusSearchTrigger) {
        if (focusSearchTrigger > 0) {
            runCatching { focusRequester.requestFocus() }
            keyboard?.show()
        }
    }

    LaunchedEffect(searchQuery, shortcutIndex) {
        val q = searchQuery.trim()
        if (q.length < 2) {
            contactMatches = emptyList()
            shortcutMatches = emptyList()
            appSearchHits = emptyList()
            return@LaunchedEffect
        }
        delay(90L)
        val ql = q.lowercase()
        shortcutMatches = shortcutIndex.filter { it.label.lowercase().contains(ql) }.take(4)
        contactMatches = LocalCalendarAndContactsProvider.searchContacts(context, q)
        appSearchHits = PhoneAppSearchIndexer.search(context, q, limit = 6)
    }

    val nestedScroll = remember(motion, gridState) {
        motion.createDrawerNestedScroll {
            gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0
        }
    }

    val searchResults = remember(searchQuery, searchIndex, config.hiddenPackages, homeControls, appSearchHits) {
        val base = PhoneSearchEngine.search(searchQuery, activeProfileApps, config.hiddenPackages, homeControls, precomputed = searchIndex)
        if (appSearchHits.isEmpty()) base
        else {
            val hitPkgs = appSearchHits.map { it.packageName }.toSet()
            val extra = activeProfileApps.filter { it.packageName in hitPkgs && it.packageName !in config.hiddenPackages }
            base.copy(apps = (base.apps + extra).distinctBy { "${it.userSerial}_${it.packageName}" })
        }
    }
    val browseApps = remember(activeProfileApps, selectedCategory, config.hiddenPackages) {
        PhoneSearchEngine.filterByCategory(activeProfileApps, selectedCategory, config.hiddenPackages)
    }
    val displayedApps = if (searchQuery.isNotBlank()) searchResults.apps else browseApps
    val letters = remember(browseApps) {
        browseApps.map { it.name.firstOrNull()?.uppercaseChar() ?: '#' }.distinct().sorted()
    }
    val firstIndexByLetter = remember(browseApps) {
        LinkedHashMap<Char, Int>().also { map ->
            browseApps.forEachIndexed { i, app -> map.putIfAbsent(app.name.firstOrNull()?.uppercaseChar() ?: '#', i) }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xF50B111E), Color(0xFC060A13))))
            .nestedScroll(nestedScroll)
            .statusBarsPadding()
            .displayCutoutPadding()
            .navigationBarsPadding(),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(start = 16.dp, end = 24.dp, top = 12.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).width(42.dp).height(4.dp).clip(RoundedCornerShape(999.dp)).background(Color(0x55FFFFFF)))

            // Search Pill
            Row(
                modifier = Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(999.dp)).background(Color(0xCC1E293B)).border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp)).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.Search, null, tint = Color(0xFFCBD5E1), modifier = Modifier.size(20.dp))
                Box(Modifier.weight(1f)) {
                    if (searchQuery.isEmpty()) Text(stringResource(R.string.phone_search_hint), color = Color(0xFF94A3B8), fontSize = 15.sp)
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        singleLine = true,
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            val top = searchResults.apps.firstOrNull()
                            if (top != null) { keyboard?.hide(); onLaunchApp(top, null) }
                            else if (searchQuery.isNotBlank()) { keyboard?.hide(); PhoneSystemActions.openWebSearch(context, searchQuery) }
                        }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = if (searchQuery.isNotEmpty()) "Clear" else "Close",
                    tint = Color(0xFFCBD5E1),
                    modifier = Modifier.size(20.dp).clickable {
                        if (searchQuery.isNotEmpty()) onSearchChange("")
                        else { keyboard?.hide(); onClose() }
                    },
                )
            }

            // Personal / Work Profile Tabs
            if (searchQuery.isBlank() && hasWorkTab) {
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)).background(Color(0x551E293B)).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ProfileSegment(stringResource(R.string.phone_tab_personal), activeProfileTab == ProfileTab.PERSONAL, Modifier.weight(1f)) {
                        activeProfileTab = ProfileTab.PERSONAL
                    }
                    ProfileSegment(stringResource(R.string.phone_tab_work), activeProfileTab == ProfileTab.WORK, Modifier.weight(1f)) {
                        activeProfileTab = ProfileTab.WORK
                    }
                }
            }

            // Category Chips (Browse mode)
            if (searchQuery.isBlank() && config.drawerCategoryChips && activeProfileTab == ProfileTab.PERSONAL) {
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PhoneAppCategory.entries.forEach { cat ->
                        val active = cat == selectedCategory
                        Text(
                            text = cat.label,
                            color = if (active) MaterialTheme.colorScheme.onPrimary else Color(0xFFE2E8F0),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(if (active) MaterialTheme.colorScheme.primary else Color(0x331E293B)).border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(999.dp)).clickable { PhoneHaptics.tick(view); selectedCategory = cat }.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            // Inline Math, HA, Contacts & Shortcuts
            if (searchQuery.isNotBlank()) {
                searchResults.mathResult?.let { res ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f)).clickable { clipboard.setText(AnnotatedString(res)); PhoneHaptics.confirm(view) }.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Calculate, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Text("= $res", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text(stringResource(R.string.phone_search_tap_copy), color = Color(0xB3FFFFFF), fontSize = 11.sp)
                    }
                }
                searchResults.haControls.forEach { ctrl ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0x441E293B)).border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Lightbulb, null, tint = if (ctrl.state == "on") Color(0xFFFDE047) else Color(0xFF94A3B8), modifier = Modifier.size(18.dp))
                        Text(ctrl.name, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Switch(checked = ctrl.state == "on", onCheckedChange = { onToggleHaControl(ctrl) })
                    }
                }
                contactMatches.forEach { contact ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0x331E293B)).clickable { keyboard?.hide(); LocalCalendarAndContactsProvider.openContact(context, contact) }.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Person, null, tint = Color(0xFF7DD3FC), modifier = Modifier.size(18.dp))
                        Text(contact.displayName, color = Color.White, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                shortcutMatches.forEach { sc ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0x331E293B)).clickable { keyboard?.hide(); PhoneShortcuts.launchPinned(context, sc.packageName, sc.shortcutId, sc.intentUri, view) }.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Shortcut, null, tint = Color(0xFFC4B5FD), modifier = Modifier.size(18.dp))
                        Text(sc.label, color = Color.White, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (pluginHits.isNotEmpty()) {
                    PhonePluginSearchHitsList(pluginHits) { hit -> keyboard?.hide(); onOpenPluginHit?.invoke(hit) }
                }
            }

            // Suggested Apps Row
            if (searchQuery.isBlank() && activeProfileTab == ProfileTab.PERSONAL && selectedCategory == PhoneAppCategory.ALL) {
                if (suggestedApps.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color(0x381E293B)).padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        suggestedApps.take(4).forEach { entry ->
                            PhoneAdaptiveIconTile(
                                entry = entry,
                                config = config,
                                showLabel = config.showDrawerLabels,
                                badgeCount = badges[entry.packageName]?.count ?: 0,
                                isAiSuggestion = true,
                                onClick = { rect -> keyboard?.hide(); onLaunchApp(entry, rect) },
                                onLongClick = { rect -> onLongPressApp(entry, rect) },
                            )
                        }
                    }
                } else {
                    PixelAppSuggestionsRow(
                        uiSurface = "drawer",
                        maxCount = 4,
                        onLaunchPackage = { pkg ->
                            apps.firstOrNull { it.packageName == pkg }?.let { onLaunchApp(it, null) }
                        },
                    )
                }
            }

            // App Grid + Private Space vault footer
            val cols = config.gridColumns.coerceIn(4, 8)
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(cols),
                contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(displayedApps, key = { "dr_${it.userSerial}_${it.packageName}" }) { entry ->
                    PhoneAdaptiveIconTile(
                        entry = entry,
                        config = config,
                        showLabel = config.showDrawerLabels,
                        badgeCount = badges[entry.packageName]?.count ?: 0,
                        onClick = { rect -> keyboard?.hide(); onLaunchApp(entry, rect) },
                        onLongClick = { rect -> onLongPressApp(entry, rect) },
                    )
                }

                if (searchQuery.isBlank() && (privateProfile != null || privateApps.isNotEmpty())) {
                    item(key = "private_space_card", span = { GridItemSpan(cols) }) {
                        PrivateSpaceHeaderCard(
                            unlocked = privateUnlocked,
                            onToggle = {
                                if (privateUnlocked) {
                                    privateUnlocked = false
                                    privateProfile?.let { PhoneProfileSupport.setProfileQuietMode(context, it.userHandle, true) }
                                } else {
                                    val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                                    @Suppress("DEPRECATION")
                                    val confirmIntent = km?.createConfirmDeviceCredentialIntent(
                                        context.getString(R.string.phone_private_space_title),
                                        context.getString(R.string.phone_private_space_locked),
                                    )
                                    if (confirmIntent != null) {
                                        runCatching { unlockLauncher.launch(confirmIntent) }
                                    } else {
                                        privateUnlocked = true
                                        privateProfile?.let { PhoneProfileSupport.setProfileQuietMode(context, it.userHandle, false) }
                                    }
                                }
                            },
                        )
                    }
                    if (privateUnlocked) {
                        items(privateApps, key = { "priv_${it.userSerial}_${it.packageName}" }) { entry ->
                            PhoneAdaptiveIconTile(
                                entry = entry,
                                config = config,
                                showLabel = config.showDrawerLabels,
                                onClick = { rect -> keyboard?.hide(); onLaunchApp(entry, rect) },
                                onLongClick = { rect -> onLongPressApp(entry, rect) },
                            )
                        }
                    }
                }
            }

            if (searchQuery.isNotBlank()) {
                Row(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SearchDispatchPill(Icons.Rounded.AutoAwesome, "Ask AI: \"$searchQuery\"", Modifier.weight(1f)) {
                        keyboard?.hide(); onAskAi(searchQuery)
                    }
                    SearchDispatchPill(Icons.Rounded.Search, "Web") {
                        keyboard?.hide(); PhoneSystemActions.openWebSearch(context, searchQuery)
                    }
                }
            }
        }

        // Right-edge Alphabet Fast-Scroller
        if (searchQuery.isBlank() && letters.size > 3) {
            Column(
                modifier = Modifier.align(Alignment.CenterEnd).padding(top = 152.dp, bottom = 36.dp, end = 3.dp).width(20.dp).fillMaxHeight().onSizeChanged { scrollerHeightPx = it.height.coerceAtLeast(1) }.pointerInput(letters, firstIndexByLetter) {
                    detectVerticalDragGestures(
                        onDragEnd = { activeLetter = null },
                        onDragCancel = { activeLetter = null },
                        onVerticalDrag = { change, _ ->
                            val frac = (change.position.y / scrollerHeightPx).coerceIn(0f, 0.999f)
                            val idx = (frac * letters.size).toInt().coerceIn(0, letters.lastIndex)
                            val letter = letters[idx]
                            if (letter != activeLetter) {
                                activeLetter = letter
                                PhoneHaptics.tick(view)
                                firstIndexByLetter[letter]?.let { t -> scope.launch { gridState.scrollToItem(t) } }
                            }
                        },
                    )
                },
                verticalArrangement = Arrangement.SpaceEvenly,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                letters.forEach { ch ->
                    Text(
                        text = ch.toString(),
                        color = if (ch == activeLetter) MaterialTheme.colorScheme.primary else Color(0x99CBD5E1),
                        fontSize = if (ch == activeLetter) 11.sp else 9.sp,
                        fontWeight = if (ch == activeLetter) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }

        activeLetter?.let { ch ->
            Box(Modifier.align(Alignment.Center).size(72.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.94f)), contentAlignment = Alignment.Center) {
                Text(ch.toString(), color = MaterialTheme.colorScheme.onPrimary, fontSize = 32.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
