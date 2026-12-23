// SPDX-License-Identifier: MIT
package app.flick.tv.phone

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
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import app.flick.tv.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.apps.AppEntry
import app.flick.tv.homeassistant.HaControl
import de.faserf.hamqtt.PhoneNotificationBadge
import kotlinx.coroutines.launch

/**
 * Permanently-mounted 120Hz All Apps Drawer & Instant Universal Search:
 * - Zero mount lag (position/alpha driven purely via `graphicsLayer` in parent)
 * - Seamless pull-down dismissal via `NestedScrollConnection` when scrolled to top
 * - Category chips, Suggested Apps row, right-edge haptic A-Z fast-scroller
 * - Universal Search: instant fuzzy app launch on Enter, inline Calculator,
 *   directly toggleable Home Assistant controls, and Hermes / Web dispatch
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
) {
    val context = LocalContext.current
    val view = LocalView.current
    val clipboard = LocalClipboardManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()
    val focusRequester = remember { FocusRequester() }
    var selectedCategory by remember { mutableStateOf(PhoneAppCategory.ALL) }
    var activeLetter by remember { mutableStateOf<Char?>(null) }
    var scrollerHeightPx by remember { mutableIntStateOf(1) }

    LaunchedEffect(focusSearchTrigger) {
        if (focusSearchTrigger > 0) {
            runCatching { focusRequester.requestFocus() }
            keyboard?.show()
        }
    }

    val nestedScroll = remember(motion, gridState) {
        motion.createDrawerNestedScroll {
            gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0
        }
    }

    val searchResults = remember(searchQuery, apps, config.hiddenPackages, homeControls) {
        PhoneSearchEngine.search(searchQuery, apps, config.hiddenPackages, homeControls)
    }
    val browseApps = remember(apps, selectedCategory, config.hiddenPackages) {
        PhoneSearchEngine.filterByCategory(apps, selectedCategory, config.hiddenPackages)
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Drag handle indicator
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(42.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0x55FFFFFF)),
            )

            // Search Pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xCC1E293B))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp))
                    .padding(horizontal = 16.dp),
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
                            else if (searchQuery.isNotBlank()) { keyboard?.hide(); onAskAi(searchQuery) }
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

            // Category Chips (Browse mode)
            if (searchQuery.isBlank() && config.drawerCategoryChips) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PhoneAppCategory.entries.forEach { cat ->
                        val active = cat == selectedCategory
                        Text(
                            text = cat.label,
                            color = if (active) MaterialTheme.colorScheme.onPrimary else Color(0xFFE2E8F0),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (active) MaterialTheme.colorScheme.primary else Color(0x331E293B))
                                .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(999.dp))
                                .clickable { PhoneHaptics.tick(view); selectedCategory = cat }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            // Universal Search Inline Math & HA Controls
            if (searchQuery.isNotBlank()) {
                searchResults.mathResult?.let { res ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f))
                            .clickable { clipboard.setText(AnnotatedString(res)); PhoneHaptics.confirm(view) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Calculate, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Text("= $res", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)) // i18n-ignore
                        Text(stringResource(R.string.phone_search_tap_copy), color = Color(0xB3FFFFFF), fontSize = 11.sp)
                    }
                }
                searchResults.haControls.forEach { ctrl ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0x441E293B))
                            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Lightbulb, null, tint = if (ctrl.state == "on") Color(0xFFFDE047) else Color(0xFF94A3B8), modifier = Modifier.size(18.dp))
                        Text(ctrl.name, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Switch(checked = ctrl.state == "on", onCheckedChange = { onToggleHaControl(ctrl) })
                    }
                }
            }

            // Suggested Apps Row (Browse ALL)
            if (searchQuery.isBlank() && selectedCategory == PhoneAppCategory.ALL && suggestedApps.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0x381E293B))
                        .padding(vertical = 10.dp),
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
            }

            // App Grid
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(config.gridColumns.coerceIn(4, 5)),
                contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(displayedApps, key = { "dr_${it.packageName}" }) { entry ->
                    PhoneAdaptiveIconTile(
                        entry = entry,
                        config = config,
                        showLabel = config.showDrawerLabels,
                        badgeCount = badges[entry.packageName]?.count ?: 0,
                        onClick = { rect -> keyboard?.hide(); onLaunchApp(entry, rect) },
                        onLongClick = { rect -> onLongPressApp(entry, rect) },
                    )
                }
            }

            if (searchQuery.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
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
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(top = 152.dp, bottom = 36.dp, end = 3.dp)
                    .width(20.dp)
                    .fillMaxHeight()
                    .onSizeChanged { scrollerHeightPx = it.height.coerceAtLeast(1) }
                    .pointerInput(letters, firstIndexByLetter) {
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
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.94f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(ch.toString(), color = MaterialTheme.colorScheme.onPrimary, fontSize = 32.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun SearchDispatchPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x441E293B))
            .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        Text(label, color = Color.White, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
