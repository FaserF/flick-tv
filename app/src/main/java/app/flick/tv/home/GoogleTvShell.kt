package app.flick.tv.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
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
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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

enum class LauncherTab(val label: String, val icon: ImageVector) {
    ForYou("For you", Icons.Default.Home),
    MoviesTv("Media", Icons.Default.Movie),
    Music("Music", Icons.Default.LibraryMusic),
    HomeAssistant("Home", Icons.Default.Hub),
    Hermes("Hermes", Icons.Default.SmartToy),
    Widgets("Widgets", Icons.Default.Widgets),
}

internal const val SUB_TAB_SCRIM_ALPHA = 0.48f
internal const val SUB_TAB_TOP_INSET_DP = 92

internal fun subTabScrimAlpha(isSubTab: Boolean): Float = if (isSubTab) SUB_TAB_SCRIM_ALPHA else 0f

internal fun shouldCollapseActiveTab(isActive: Boolean): Boolean = false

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
    showMusicTab: Boolean = true,
    showWidgetsTab: Boolean = false,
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
    headerFocusRequester: FocusRequester? = null,
    modifier: Modifier = Modifier,
) {
    val navAlpha by animateFloatAsState(if (isIdle) 0.55f else 1f, tween(if (isIdle) 420 else 120), label = "navAlpha")
    val visibleTabs = remember(showMusicTab, showWidgetsTab) {
        LauncherTab.entries.filter { tab ->
            when (tab) {
                LauncherTab.Music -> showMusicTab
                LauncherTab.Widgets -> showWidgetsTab
                else -> true
            }
        }
    }
    val tabRequesters = remember { LauncherTab.entries.associateWith { FocusRequester() } }
    val activeRequester = tabRequesters[selected] ?: FocusRequester.Default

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
        Row(
            modifier = Modifier.graphicsLayer { alpha = navAlpha },
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            visibleTabs.forEach { tab ->
                val isActive = tab == selected
                val labelColor by animateColorAsState(
                    targetValue = if (isActive) Color.White else Color(0xB8E2E8F0),
                    animationSpec = tween(160),
                    label = "tabColor_${tab.name}",
                )
                val bgColor by animateColorAsState(
                    targetValue = if (isActive) Color(0x28FFFFFF) else Color.Transparent,
                    animationSpec = tween(160),
                    label = "tabBg_${tab.name}",
                )
                val pillShape = RoundedCornerShape(999.dp)
                val tabModifier = if (isActive && headerFocusRequester != null) {
                    Modifier.focusRequester(headerFocusRequester).focusRequester(tabRequesters.getValue(tab))
                } else {
                    Modifier.focusRequester(tabRequesters.getValue(tab))
                }
                Surface(
                    onClick = { onSelect(tab) },
                    modifier = tabModifier,
                    shape = ClickableSurfaceDefaults.shape(pillShape),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = bgColor,
                        contentColor = labelColor,
                        focusedContainerColor = Color(0xFFE8EAED),
                        focusedContentColor = Color(0xFF141820),
                    ),
                    border = ClickableSurfaceDefaults.border(
                        border = if (isActive) Border(BorderStroke(1.dp, Color(0x48FFFFFF)), shape = pillShape) else Border.None,
                        focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = pillShape),
                    ),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            tab.label,
                            fontSize = 13.5.sp,
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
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
                            .background(Color(0xFFFB7185)),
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
private fun HeaderNowPlayingPill(title: String, isPlaying: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x2EFFFFFF),
            contentColor = Color.White,
            focusedContainerColor = Color(0xFFE8EAED),
            focusedContentColor = Color(0xFF141820),
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(0.8.dp, Color(0x38FFFFFF)), shape = CircleShape),
            focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = CircleShape),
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
                tint = if (isPlaying) Color(0xFF7DD3FC) else Color(0xDCE2E8F0),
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
}

@Composable
private fun MinimalIconButton(icon: ImageVector, desc: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = Color(0xDCE2E8F0),
            focusedContainerColor = Color(0xFFE8EAED),
            focusedContentColor = Color(0xFF141820),
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = CircleShape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
        modifier = Modifier.size(38.dp),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = desc, modifier = Modifier.size(20.dp))
        }
    }
}
