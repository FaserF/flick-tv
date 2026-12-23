package app.flick.tv.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.tv.material3.Glow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.flick.tv.apps.AppEntry
import app.flick.tv.homeassistant.HaControl
import app.flick.tv.profiles.Profile
import app.flick.tv.profiles.ProfileAvatar
import de.faserf.common.EcosystemConfigStore

enum class LauncherTab(val label: String, val icon: ImageVector) {
    ForYou("For you", Icons.Default.Home),
    MoviesTv("Movies & TV", Icons.Default.Movie),
    HomeAssistant("Home Assistant", Icons.Default.Hub),
    Hermes("Hermes", Icons.Default.SmartToy),
    Widgets("Widgets", Icons.Default.Widgets),
    Apps("Apps", Icons.Default.Apps),
}

/**
 * Seamless floating Google TV top bar (no redundant top-left logo, distinct icons):
 * - Icon-only for inactive tabs; smoothly expands to Icon + Label ONLY for the active tab.
 * - Distinct Hermes (`SmartToy`) vs AI Assistant (`AutoAwesome`) icons.
 * - `focusRestorer` targets the active tab whenever pressing D-Pad UP from content.
 * - Live updating clock (ticks every 15s).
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
    showWidgetsTab: Boolean = false,
    clock24: Boolean = true,
    showWeather: Boolean = true,
    weather: app.flick.tv.weather.WeatherReading? = null,
    onMoveDown: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val barAlpha by animateFloatAsState(if (isIdle) 0.45f else 1f, tween(if (isIdle) 420 else 120), label = "topBarAlpha")
    val visibleTabs = remember(showWidgetsTab) {
        if (showWidgetsTab) LauncherTab.entries else LauncherTab.entries.filter { it != LauncherTab.Widgets }
    }
    val tabRequesters = remember { LauncherTab.entries.associateWith { FocusRequester() } }
    val activeRequester = tabRequesters[selected] ?: FocusRequester.Default

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color(0xB8020617), Color(0x55020617), Color.Transparent)))
            .padding(horizontal = 40.dp, vertical = 8.dp)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown && onMoveDown != null) {
                    onMoveDown()
                    true
                } else false
            }
            .focusRestorer { activeRequester },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .graphicsLayer { alpha = barAlpha }
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0x520B1221))
                .border(1.dp, Color(0x2AFFFFFF), RoundedCornerShape(999.dp))
                .padding(4.dp)
                .animateContentSize(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                ),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            visibleTabs.forEach { tab ->
                val isActive = tab == selected
                val tabBg by animateColorAsState(
                    targetValue = if (isActive) Color(0xE8FFFFFF) else Color.Transparent,
                    animationSpec = tween(200, easing = FastOutSlowInEasing),
                    label = "tabBg_${tab.name}",
                )
                val tabFg by animateColorAsState(
                    targetValue = if (isActive) Color(0xFF020617) else Color(0xFFE2E8F0),
                    animationSpec = tween(200, easing = FastOutSlowInEasing),
                    label = "tabFg_${tab.name}",
                )
                Surface(
                    onClick = { onSelect(tab) },
                    modifier = Modifier.focusRequester(tabRequesters.getValue(tab)),
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = tabBg,
                        contentColor = tabFg,
                        focusedContainerColor = Color.White,
                        focusedContentColor = Color(0xFF020617),
                    ),
                    border = ClickableSurfaceDefaults.border(
                        focusedBorder = Border(BorderStroke(1.5.dp, Color(0xFF38BDF8)), shape = RoundedCornerShape(999.dp)),
                    ),
                    glow = ClickableSurfaceDefaults.glow(
                        focusedGlow = Glow(Color(0x4D38BDF8), 8.dp),
                    ),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
                ) {
                    Row(
                        modifier = Modifier
                            .animateContentSize(
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow,
                                ),
                            )
                            .padding(horizontal = if (isActive) 15.dp else 11.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Icon(tab.icon, contentDescription = tab.label, modifier = Modifier.size(18.dp))
                        if (isActive) {
                            Text(tab.label, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Row(
            modifier = Modifier
                .graphicsLayer { alpha = barAlpha }
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0x440B1221))
                .border(1.dp, Color(0x24FFFFFF), RoundedCornerShape(999.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NowPlayingPill(onOpenMediaHub = onOpenMediaHub)
            GlassCircleButton(icon = Icons.Default.AutoAwesome, desc = "AI Assistant (Hermes / Gemini)", onClick = onOpenAiAssistant)
            GlassCircleButton(icon = Icons.Default.QrCode2, desc = "Sign in with QR / HA SSO", onClick = onOpenQrLogin)
            if (activeProfile != null) {
                Surface(
                    onClick = onOpenProfiles,
                    shape = ClickableSurfaceDefaults.shape(CircleShape),
                    colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent),
                    border = ClickableSurfaceDefaults.border(
                        border = Border(BorderStroke(1.dp, Color(0x33FFFFFF)), shape = CircleShape),
                        focusedBorder = Border(BorderStroke(2.dp, Color(0xFF38BDF8)), shape = CircleShape),
                    ),
                    glow = ClickableSurfaceDefaults.glow(focusedGlow = Glow(Color(0x5538BDF8), 8.dp)),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
                    modifier = Modifier.size(36.dp),
                ) {
                    ProfileAvatar(activeProfile, 36.dp)
                }
            }
            GlassCircleButton(icon = Icons.Default.Settings, desc = "Settings", onClick = onOpenSettings)
        }
        Spacer(Modifier.width(4.dp))
        HomeClockHeader(
            clock24 = clock24,
            showWeather = showWeather,
            weather = weather,
            horizontalAlignment = Alignment.End,
        )
    }
}

@Composable
private fun GlassCircleButton(icon: ImageVector, desc: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = Color.White,
            focusedContainerColor = Color(0xFF38BDF8),
            focusedContentColor = Color(0xFF020617),
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color(0x22FFFFFF)), shape = CircleShape),
            focusedBorder = Border(BorderStroke(1.5.dp, Color.White), shape = CircleShape),
        ),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = Glow(Color(0x5538BDF8), 8.dp)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
        modifier = Modifier.size(36.dp),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, desc, modifier = Modifier.size(18.dp))
        }
    }
}

private enum class AppFilter(val label: String) {
    All("All"),
    Pinned("Pinned on Home"),
    Virtual("Virtual Apps"),
    Other("In All Apps"),
}

/**
 * Glassmorphic Apps tab with descriptive header, filter chips & Pin badges.
 */
@Composable
fun AppsTabScreen(
    apps: List<AppEntry>,
    pinnedPackages: Set<String>,
    onLaunch: (AppEntry) -> Unit,
    onTogglePin: (AppEntry, Boolean) -> Unit,
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
) {
    val entryFocus = remember { FocusRequester() }
    LaunchedEffect(onBindFocusAction) {
        onBindFocusAction?.invoke { runCatching { entryFocus.requestFocus() } }
    }
    var filter by remember { mutableStateOf(AppFilter.All) }
    val filtered = remember(apps, pinnedPackages, filter) {
        when (filter) {
            AppFilter.All -> apps
            AppFilter.Pinned -> apps.filter { it.packageName in pinnedPackages }
            AppFilter.Virtual -> apps.filter { it.packageName.startsWith("virtual.") }
            AppFilter.Other -> apps.filter { it.packageName !in pinnedPackages }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 40.dp, end = 40.dp, top = 76.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Apps", style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                Text("All installed & virtual TV apps. Long-press OK on any tile to pin or move to All Apps.", color = Color(0xCCCBD5E1), fontSize = 12.5.sp)
            }
            Text("${filtered.size} shown", color = Color(0xFF7DD3FC), fontSize = 12.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            AppFilter.entries.forEachIndexed { idx, f ->
                val active = f == filter
                val count = when (f) {
                    AppFilter.All -> apps.size
                    AppFilter.Pinned -> apps.count { it.packageName in pinnedPackages }
                    AppFilter.Virtual -> apps.count { it.packageName.startsWith("virtual.") }
                    AppFilter.Other -> apps.count { it.packageName !in pinnedPackages }
                }
                Surface(
                    onClick = { filter = f },
                    modifier = if (idx == 0) Modifier.focusRequester(entryFocus) else Modifier,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (active) Color(0xCC38BDF8) else Color(0x440F172A),
                        contentColor = if (active) Color(0xFF020617) else Color(0xFFE2E8F0),
                        focusedContainerColor = Color.White,
                        focusedContentColor = Color(0xFF020617),
                    ),
                    border = ClickableSurfaceDefaults.border(border = Border(BorderStroke(1.dp, Color(0x28FFFFFF)), shape = RoundedCornerShape(999.dp))),
                ) {
                    Text("${f.label} ($count)", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp))
                }
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(168.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.weight(1f),
        ) {
            items(filtered, key = { it.packageName }) { app ->
                val isPinned = app.packageName in pinnedPackages
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box {
                        AppCard(app = app, compact = false, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f), onClick = { onLaunch(app) }, onLongClick = { onTogglePin(app, isPinned) })
                        if (isPinned) {
                            Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp).background(Color(0xDD38BDF8), CircleShape), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.PushPin, "Pinned", tint = Color(0xFF020617), modifier = Modifier.size(12.dp))
                            }
                        }
                    }
                    Text(app.name, color = Color(0xFFE2E8F0), fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
