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
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Input
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Pause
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.widthIn
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.flick.tv.profiles.Profile
import app.flick.tv.weather.WeatherReading
import de.faserf.designsystem.dpad.SlidingFocusPillIndicator
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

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
            0.0f to Color(0x80020617),
            0.55f to Color(0x38020617),
            1.0f to Color.Transparent,
        )
    } else {
        arrayOf(
            0.0f to Color(0x55020617),
            0.60f to Color(0x1C020617),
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
    notificationCount: Int = 0,
    onOpenNotifications: () -> Unit = {},
    clock24: Boolean = true,
    showWeather: Boolean = true,
    weather: WeatherReading? = null,
    onMoveDown: (() -> Unit)? = null,
    onCastClick: (() -> Unit)? = null,
    onOpenTvInputs: (() -> Unit)? = null,
    focusActiveTabTrigger: Int = 0,
    modifier: Modifier = Modifier,
) {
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
    val tabRequesters = remember { LauncherTab.entries.associateWith { FocusRequester() } }
    val activeRequester = tabRequesters[selected] ?: FocusRequester.Default
    val tabBounds = remember { mutableStateMapOf<LauncherTab, Pair<Dp, Dp>>() }
    var focusedTab by remember { mutableStateOf<LauncherTab?>(null) }
    val density = LocalDensity.current

    LaunchedEffect(focusActiveTabTrigger) {
        if (focusActiveTabTrigger > 0) {
            runCatching { activeRequester.requestFocus() }
        }
    }
    // Live tab switching when D-Pad moves focus across top tabs (no OK press needed).
    LaunchedEffect(focusedTab) {
        val target = focusedTab ?: return@LaunchedEffect
        if (target != selected) {
            kotlinx.coroutines.delay(85L)
            if (focusedTab == target && target != selected) {
                onSelect(target)
            }
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 84.dp)
            .background(
                Brush.verticalGradient(colorStops = topBarGradientStops(isScrolled)),
            )
            .padding(horizontal = 44.dp, vertical = 14.dp)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown && onMoveDown != null) {
                    onMoveDown()
                    true
                } else false
            }
            .focusRestorer { activeRequester },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val pillTarget = tabBounds[focusedTab ?: selected]
        Box(modifier = Modifier.graphicsLayer { alpha = navAlpha }) {
            if (pillTarget != null) {
                SlidingFocusPillIndicator(
                    targetOffsetX = pillTarget.first,
                    targetWidth = pillTarget.second,
                    height = 38.dp,
                    fillColor = if (focusedTab != null) Color(0xE6FFFFFF) else M3ExpressiveTokens.GlassHairline,
                    borderColor = if (focusedTab != null) Color.White else Color(0x52FFFFFF),
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                visibleTabs.forEach { tab ->
                    val isActive = tab == selected
                    val isTabFocused = focusedTab == tab
                    val labelColor by animateColorAsState(
                        targetValue = when {
                            isTabFocused -> Color(0xFF0B1120)
                            isActive -> Color.White
                            else -> Color(0xB8E2E8F0)
                        },
                        animationSpec = FaserfMotion.tabPill(),
                        label = "tabColor_${tab.name}",
                    )
                    val iconAlpha by animateFloatAsState(
                        targetValue = if (isActive || isTabFocused) 1f else 0f,
                        animationSpec = FaserfMotion.tabPill(),
                        label = "tabIconAlpha_${tab.name}",
                    )
                    Surface(
                        onClick = { onSelect(tab) },
                        modifier = Modifier
                            .height(38.dp)
                            .focusRequester(tabRequesters.getValue(tab))
                            .onGloballyPositioned { coords ->
                                val offsetX = with(density) { coords.positionInParent().x.toDp() }
                                val width = with(density) { coords.size.width.toDp() }
                                val current = tabBounds[tab]
                                if (current == null || kotlin.math.abs((current.first - offsetX).value) > 0.5f || kotlin.math.abs((current.second - width).value) > 0.5f) {
                                    tabBounds[tab] = offsetX to width
                                }
                            }
                            .onFocusChanged { f ->
                                if (f.isFocused) focusedTab = tab
                                else if (focusedTab == tab) focusedTab = null
                            },
                        shape = ClickableSurfaceDefaults.shape(CircleShape),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = Color.Transparent,
                            contentColor = labelColor,
                            focusedContainerColor = Color.Transparent,
                            focusedContentColor = Color(0xFF0B1120),
                        ),
                        border = ClickableSurfaceDefaults.border(
                            border = Border.None,
                            focusedBorder = Border.None,
                        ),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.0f),
                    ) {
                        Row(
                            modifier = Modifier
                                .height(38.dp)
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = if (isActive && !isTabFocused) tab.label else null,
                                modifier = Modifier
                                    .size(16.dp)
                                    .graphicsLayer { alpha = if (isActive || isTabFocused) iconAlpha else 0.72f },
                            )
                            Text(
                                text = tab.label,
                                fontSize = 13.5.sp,
                                fontWeight = if (isActive || isTabFocused) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Row(
            modifier = Modifier.graphicsLayer { alpha = navAlpha },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showMiniPlayer && nowPlayingTitle.isNotBlank()) {
                HeaderNowPlayingPill(
                    title = nowPlayingTitle,
                    isPlaying = nowPlayingPlaying,
                    onClick = onOpenNowPlaying,
                    onCastClick = onCastClick,
                )
            }
            if (onOpenTvInputs != null) {
                MinimalIconButton(
                    icon = Icons.Default.Input,
                    desc = "HDMI / TV Inputs",
                    onClick = onOpenTvInputs,
                )
            }
            Box {
                MinimalIconButton(
                    icon = Icons.Default.Notifications,
                    desc = "Notifications",
                    onClick = onOpenNotifications,
                )
                if (notificationCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = (-3).dp, y = 3.dp)
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(M3ExpressiveTokens.AccentDanger),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (notificationCount > 9) "9+" else "$notificationCount",
                            color = Color.White,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            MinimalIconButton(
                icon = Icons.Default.Settings,
                desc = "Settings",
                onClick = onOpenSettings,
            )
        }
        Spacer(Modifier.width(12.dp))
        // Always crisp 1.0f contrast borderless 46.sp clock
        HomeClockHeader(
            clock24 = clock24,
            showWeather = showWeather,
            weather = weather,
            horizontalAlignment = Alignment.End,
        )
    }
}

@Composable
private fun HeaderNowPlayingPill(
    title: String,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onCastClick: (() -> Unit)? = null,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(
            onClick = onClick,
            shape = ClickableSurfaceDefaults.shape(CircleShape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color(0x40FFFFFF),
                contentColor = Color.White,
                focusedContainerColor = Color(0x66FFFFFF),
                focusedContentColor = Color.White,
            ),
            border = ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(0.8.dp, Color(0x33FFFFFF)), shape = CircleShape),
                focusedBorder = Border(BorderStroke(1.2.dp, Color.White), shape = CircleShape),
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
            modifier = Modifier.height(34.dp).widthIn(max = 176.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    if (isPlaying) Icons.Default.MusicNote else Icons.Default.Pause,
                    contentDescription = "Open Now Playing",
                    tint = if (isPlaying) FaserfDarkColors.Info else Color(0xDCE2E8F0),
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    title,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onCastClick != null) {
            MinimalIconButton(
                icon = Icons.Default.Cast,
                desc = "Cast to device",
                onClick = onCastClick,
            )
        }
    }
}

@Composable
private fun MinimalIconButton(icon: ImageVector, desc: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = Color(0xDCE2E8F0),
            focusedContainerColor = Color(0x33FFFFFF),
            focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(1.dp, Color(0x66FFFFFF)), shape = CircleShape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
        modifier = Modifier.size(38.dp),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = desc, modifier = Modifier.size(20.dp))
        }
    }
}
