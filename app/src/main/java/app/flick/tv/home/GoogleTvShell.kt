package app.flick.tv.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.automirrored.filled.Input
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.flick.tv.profiles.Profile
import app.flick.tv.ui.components.horizontalFadingEdges
import app.flick.tv.weather.WeatherReading
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.designsystem.tv.LocalFaserfTvGraphicsTier
import de.faserf.designsystem.tv.rememberTvGraphicsCapabilityTier
import de.faserf.designsystem.tv.tvAdaptiveGlass
import de.faserf.common.M3ExpressiveTokens

enum class LauncherTab(val label: String, val icon: ImageVector) {
    ForYou("Start", Icons.Default.Home),
    Movies("Movies", Icons.Default.Movie),
    Series("Series", Icons.Default.Tv),
    Collections("Collections", Icons.Default.CollectionsBookmark),
    Seerr("Seerr", Icons.Default.Explore),
    LiveTv("Live TV", Icons.Default.LiveTv),
    Music("Music", Icons.Default.LibraryMusic),
    HomeAssistant("Home", Icons.Default.Hub),
    Hermes("Hermes", Icons.Default.SmartToy),
    Agents("Agents", Icons.Default.AutoAwesome),
    Widgets("Widgets", Icons.Default.Widgets),
}

internal const val SUB_TAB_SCRIM_ALPHA = 0.48f
internal const val SUB_TAB_TOP_INSET_DP = 92

internal fun subTabScrimAlpha(isSubTab: Boolean): Float = if (isSubTab) SUB_TAB_SCRIM_ALPHA else 0f

internal fun shouldCollapseActiveTab(isActive: Boolean, isFocused: Boolean = false): Boolean = isActive && !isFocused

internal fun topBarGradientStops(isScrolled: Boolean): Array<Pair<Float, Color>> =
    if (isScrolled) {
        arrayOf(
            0.0f to Color.Black.copy(alpha = 0.55f),
            0.60f to Color.Black.copy(alpha = 0.24f),
            1.0f to Color.Transparent,
        )
    } else {
        arrayOf(
            0.0f to Color.Black.copy(alpha = 0.33f),
            0.60f to Color.Black.copy(alpha = 0.11f),
            1.0f to Color.Transparent,
        )
    }

/**
 * Ultra-minimal Apple-TV / Projectivy top header:
 * - Left: plain text tabs with a subtle bottom underline indicator (zero bloated pill boxes).
 * - Right: Notification Center bell (with count badge) + Settings + borderless 46.sp always-bright clock.
 * - QR Sign-In lives cleanly inside Settings.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun GoogleTvTopTabs(
    selected: LauncherTab,
    onSelect: (LauncherTab) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMediaHub: () -> Unit,
    onOpenQrLogin: () -> Unit = {},
    onOpenAiAssistant: () -> Unit = {},
    activeProfile: Profile? = null,
    onOpenProfiles: () -> Unit = {},
    isIdle: Boolean = false,
    isScrolled: Boolean = false,
    showMediaTab: Boolean = true,
    showMoviesTab: Boolean = showMediaTab,
    showSeriesTab: Boolean = showMediaTab,
    showCollectionsTab: Boolean = showMediaTab,
    showSeerrTab: Boolean = showMediaTab,
    showLiveTvTab: Boolean = showMediaTab,
    showMusicTab: Boolean = true,
    showHomeTab: Boolean = true,
    showHermesTab: Boolean = true,
    showAgentsTab: Boolean = false,
    showWidgetsTab: Boolean = true,
    showMiniPlayer: Boolean = false,
    nowPlayingTitle: String = "",
    nowPlayingPlaying: Boolean = false,
    onOpenNowPlaying: () -> Unit = {},
    nowPlayingEnvelope: de.faserf.designsystem.media.NowPlayingEnvelope? = null,
    onOpenQuickRemote: (() -> Unit)? = null,
    notificationCount: Int = 0,
    onOpenNotifications: () -> Unit = {},
    clock24: Boolean = true,
    showWeather: Boolean = true,
    weather: WeatherReading? = null,
    onMoveDown: (() -> Unit)? = null,
    onCastClick: (() -> Unit)? = null,
    onOpenTvInputs: (() -> Unit)? = null,
    onOpenSearch: (() -> Unit)? = null,
    playbackController: de.faserf.mediahub.controller.FaserfPlaybackController? = null,
    videoHubController: de.faserf.videohub.VideoHubController? = null,
    focusActiveTabTrigger: Int = 0,
    smartGroupingEnabled: Boolean = true,
    pinMediaTabsToTvHome: Boolean = !smartGroupingEnabled,
    unavailableTabHints: Map<LauncherTab, String> = emptyMap(),
    onUnavailableTabClick: ((LauncherTab) -> Unit)? = null,
    onNowPlayingVisibleChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val tvTier = rememberTvGraphicsCapabilityTier()
    val navAlpha by animateFloatAsState(if (isIdle) 0.55f else 1f, tween(if (isIdle) 420 else 120), label = "navAlpha")
    val visibleTabs = remember(showMoviesTab, showSeriesTab, showCollectionsTab, showSeerrTab, showLiveTvTab, showMusicTab, showHomeTab, showHermesTab, showAgentsTab, showWidgetsTab) {
        LauncherTab.entries.filter { tab ->
            when (tab) {
                LauncherTab.ForYou -> true
                LauncherTab.Movies -> showMoviesTab
                LauncherTab.Series -> showSeriesTab
                LauncherTab.Collections -> showCollectionsTab
                LauncherTab.Seerr -> showSeerrTab
                LauncherTab.LiveTv -> showLiveTvTab
                LauncherTab.Music -> showMusicTab
                LauncherTab.HomeAssistant -> showHomeTab
                LauncherTab.Hermes -> showHermesTab
                LauncherTab.Agents -> showAgentsTab
                LauncherTab.Widgets -> showWidgetsTab
            }
        }
    }
    var lastMediaTab by remember { mutableStateOf<LauncherTab?>(null) }
    LaunchedEffect(selected) {
        if (isMediaTab(selected)) lastMediaTab = selected
    }
    val effectiveGrouping = smartGroupingEnabled && !pinMediaTabsToTvHome
    val headerSlots = remember(visibleTabs, selected, effectiveGrouping, lastMediaTab) {
        computeHeaderSlots(visibleTabs, selected, groupingEnabled = effectiveGrouping, lastMediaTab = lastMediaTab)
    }
    val slotRequesters = remember { mutableStateMapOf<String, FocusRequester>() }
    fun requesterFor(id: String): FocusRequester = slotRequesters.getOrPut(id) { FocusRequester() }
    val activeSlot = headerSlots.firstOrNull { it.isActive } ?: headerSlots.firstOrNull()
    val activeRequester = activeSlot?.let { requesterFor(it.id) } ?: FocusRequester.Default
    val stripState = rememberLazyListState()
    var focusedSlotId by remember { mutableStateOf<String?>(null) }
    var headerHasFocus by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    val effectiveHeaderFocused = headerHasFocus || showOverflowMenu
    val displayedSlots = remember(visibleTabs, selected, effectiveGrouping, lastMediaTab, effectiveHeaderFocused) {
        computeHeaderSlots(
            visibleTabs = visibleTabs,
            selected = selected,
            groupingEnabled = effectiveGrouping,
            lastMediaTab = lastMediaTab,
            headerFocused = effectiveHeaderFocused,
        )
    }
    val displayedActiveSlot = displayedSlots.firstOrNull { it.isActive } ?: displayedSlots.firstOrNull()
    val displayedActiveRequester = displayedActiveSlot?.let { requesterFor(it.id) } ?: activeRequester

    LaunchedEffect(focusActiveTabTrigger) {
        if (focusActiveTabTrigger > 0) {
            runCatching { displayedActiveRequester.requestFocus() }
        }
    }
    // Keep the active/focused tab scrolled cleanly inside the weighted LazyRow.
    LaunchedEffect(displayedActiveSlot?.id, displayedSlots.size) {
        val idx = displayedSlots.indexOfFirst { it.id == displayedActiveSlot?.id }
        if (idx >= 0) runCatching { stripState.animateScrollToItem(idx) }
    }
    // Switch tabs explicitly on OK/Click so D-Pad navigation across the header stays instant and never mounts heavy tabs accidentally.
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(colorStops = topBarGradientStops(isScrolled))),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 72.dp)
                .padding(horizontal = 36.dp, vertical = 10.dp)
                .onFocusChanged { headerHasFocus = it.hasFocus }
                .onPreviewKeyEvent { event ->
                    if (
                        !showOverflowMenu &&
                        event.type == KeyEventType.KeyDown &&
                        event.key == Key.DirectionDown &&
                        event.nativeKeyEvent.repeatCount == 0 &&
                        onMoveDown != null
                    ) {
                        onMoveDown()
                        true
                    } else false
                }
                .focusRestorer { displayedActiveRequester },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Far-left Search button (Google TV placement next to Start / Media).
            if (onOpenSearch != null) {
                Box(
                    modifier = if (navAlpha < 0.99f) Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; alpha = navAlpha } else Modifier,
                ) {
                    MinimalIconButton(
                        icon = Icons.Default.Search,
                        desc = "Global Search",
                        onClick = onOpenSearch,
                    )
                }
            }
            // Left tab strip strictly weighted so right utility cluster (Settings + Clock) is NEVER clipped.
            LazyRow(
                state = stripState,
                modifier = Modifier
                    .weight(1f)
                    .let { m -> if (navAlpha < 0.99f) m.graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; alpha = navAlpha } else m }
                    .let { m ->
                        if (stripState.canScrollForward || stripState.canScrollBackward) {
                            m.horizontalFadingEdges(stripState, startFade = 10.dp, endFade = 10.dp)
                        } else m
                    },
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(
                    displayedSlots,
                    key = { _, slot -> slot.id },
                    contentType = { _, _ -> "header_tab_slot" },
                ) { _, slot ->
                    val isSlotActive = slot.isActive
                    val isSlotFocused = focusedSlotId == slot.id
                    val unavailableHint = unavailableTabHints[slot.primaryTab]
                        ?.takeIf { slot.kind == HeaderSlotKind.SINGLE || slot.subTabs.all { st -> st in unavailableTabHints } }
                    val isSlotUnavailable = unavailableHint != null
                    val bgColor by animateColorAsState(
                        targetValue = when {
                            isSlotFocused -> M3Theme.colorScheme.inverseSurface.copy(alpha = 0.95f)
                            isSlotActive -> Color.White.copy(alpha = 0.15f)
                            else -> Color.Transparent
                        },
                        animationSpec = FaserfMotion.tabPill(),
                        label = "slotBg_${slot.id}",
                    )
                    val labelColor by animateColorAsState(
                        targetValue = when {
                            isSlotFocused -> M3Theme.colorScheme.inverseOnSurface
                            isSlotActive -> Color.White
                            else -> Color.White.copy(alpha = 0.80f)
                        },
                        animationSpec = FaserfMotion.tabPill(),
                        label = "slotColor_${slot.id}",
                    )
                    Box {
                        Surface(
                            onClick = {
                                if (isSlotUnavailable && onUnavailableTabClick != null) onUnavailableTabClick(slot.primaryTab)
                                else if (slot.kind == HeaderSlotKind.OVERFLOW) showOverflowMenu = true
                                else onSelect(slot.primaryTab)
                            },
                            modifier = Modifier
                                .height(36.dp)
                                .graphicsLayer {
                                    alpha = if (isSlotUnavailable && !isSlotFocused) app.flick.tv.ui.components.FEATURE_DISABLED_ALPHA else 1f
                                }
                                .focusRequester(requesterFor(slot.id))
                                .onFocusChanged { f ->
                                    if (f.isFocused) focusedSlotId = slot.id
                                    else if (focusedSlotId == slot.id) focusedSlotId = null
                                },
                            shape = ClickableSurfaceDefaults.shape(CircleShape),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = bgColor,
                                contentColor = labelColor,
                                focusedContainerColor = M3Theme.colorScheme.inverseSurface.copy(alpha = 0.95f),
                                focusedContentColor = M3Theme.colorScheme.inverseOnSurface,
                            ),
                            border = ClickableSurfaceDefaults.border(
                                border = Border.None,
                                focusedBorder = Border.None,
                            ),
                            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.0f),
                        ) {
                            Row(
                                modifier = Modifier.height(36.dp).padding(horizontal = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    imageVector = slot.icon,
                                    contentDescription = if (isSlotActive && !isSlotFocused) slot.label else null,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = slot.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (isSlotActive || isSlotFocused) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                if (isSlotUnavailable) {
                                    Icon(Icons.Default.CloudOff, contentDescription = unavailableHint, modifier = Modifier.size(12.dp))
                                }
                                if (slot.kind == HeaderSlotKind.OVERFLOW) {
                                    Icon(Icons.Default.ExpandMore, contentDescription = null, modifier = Modifier.size(15.dp))
                                }
                            }
                        }
                        if (slot.kind == HeaderSlotKind.OVERFLOW) {
                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false },
                                modifier = Modifier.tvAdaptiveGlass(tier = tvTier, shape = RoundedCornerShape(14.dp), baseFill = M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.95f)),
                            ) {
                                slot.subTabs.forEach { extra ->
                                    DropdownMenuItem(
                                        text = { Text(extra.label, color = if (extra == selected) M3Theme.colorScheme.onSurface else M3Theme.colorScheme.onSurfaceVariant) },
                                        leadingIcon = { Icon(extra.icon, contentDescription = null, tint = M3Theme.colorScheme.onSurface, modifier = Modifier.size(18.dp)) },
                                        onClick = {
                                            showOverflowMenu = false
                                            onSelect(extra)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            // Pinned right utility cluster: reveal HDMI only when Header is focused.
            Row(
                modifier = if (navAlpha < 0.99f) Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; alpha = navAlpha } else Modifier,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onOpenTvInputs != null && effectiveHeaderFocused) {
                    MinimalIconButton(
                        icon = Icons.AutoMirrored.Filled.Input,
                        desc = "HDMI / TV Inputs",
                        onClick = onOpenTvInputs,
                    )
                }
                if (showMiniPlayer && nowPlayingEnvelope?.isActive == true) {
                    de.faserf.designsystem.media.FaserfOmnipresentMiniPlayer(
                        envelope = nowPlayingEnvelope,
                        presentation = de.faserf.designsystem.media.MiniPlayerPresentation.TV_TOP_PILL,
                        onOpenPlayer = onOpenNowPlaying,
                        onTogglePlayPause = {
                            if (nowPlayingEnvelope.source == de.faserf.designsystem.media.NowPlayingSource.MUSIC) {
                                playbackController?.togglePlayPause()
                            } else onOpenNowPlaying()
                        },
                        onOpenQuickRemote = onOpenQuickRemote,
                    )
                } else if (onOpenQuickRemote != null) {
                    MinimalIconButton(
                        icon = androidx.compose.material.icons.Icons.Default.SettingsRemote,
                        desc = "Quick Remote",
                        onClick = onOpenQuickRemote,
                    )
                }
                Box {
                    MinimalIconButton(icon = Icons.Default.Notifications, desc = "Notifications", onClick = onOpenNotifications)
                    if (notificationCount > 0) {
                        Box(
                            Modifier.align(Alignment.TopEnd).offset(x = (-3).dp, y = 3.dp).size(16.dp).clip(CircleShape).background(M3ExpressiveTokens.AccentDanger),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(if (notificationCount > 9) "9+" else "$notificationCount", color = Color.White, fontSize = 8.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                MinimalIconButton(icon = Icons.Default.Settings, desc = "Settings", onClick = onOpenSettings)
            }
            Spacer(Modifier.width(8.dp))
            HomeClockHeader(clock24 = clock24, showWeather = showWeather, weather = weather, horizontalAlignment = Alignment.End)
        }
        // Contextual inline Media sub-bar when inside the grouped Media Hub.
        val mediaHub = headerSlots.firstOrNull { it.kind == HeaderSlotKind.MEDIA_HUB && it.isActive }
        if (mediaHub != null && mediaHub.subTabs.size > 1) {
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(start = 36.dp, end = 36.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(mediaHub.subTabs, key = { _, sub -> sub.name }) { _, sub ->
                    val active = sub == selected
                    Surface(
                        onClick = { onSelect(sub) },
                        shape = ClickableSurfaceDefaults.shape(CircleShape),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (active) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.09f),
                            contentColor = if (active) Color.White else Color.White.copy(alpha = 0.72f),
                            focusedContainerColor = M3Theme.colorScheme.inverseSurface.copy(alpha = 0.90f),
                            focusedContentColor = M3Theme.colorScheme.inverseOnSurface,
                        ),
                        border = ClickableSurfaceDefaults.border(
                            border = if (active) Border(BorderStroke(0.8.dp, Color.White.copy(alpha = 0.44f)), shape = CircleShape) else Border.None,
                            focusedBorder = Border(BorderStroke(1.dp, Color.White), shape = CircleShape),
                        ),
                        modifier = Modifier.height(30.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(sub.icon, contentDescription = null, modifier = Modifier.size(13.dp))
                            Text(sub.label, style = MaterialTheme.typography.labelMedium, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
                        }
                    }
                }
            }
        }
        // Integrated Now Playing bar docked cleanly below the header (never overlaps tabs or clock).
        if (showMiniPlayer) {
            NowPlayingSubBar(
                onOpenMediaHub = onOpenNowPlaying, playbackController = playbackController,
                videoHubController = videoHubController, onCastClick = onCastClick,
                onVisibilityChanged = onNowPlayingVisibleChanged,
                modifier = Modifier.onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionDown && ev.nativeKeyEvent.repeatCount == 0 && onMoveDown != null) {
                        onMoveDown(); true
                    } else false
                },
            )
        } else { LaunchedEffect(Unit) { onNowPlayingVisibleChanged(false) } }
    }
}
