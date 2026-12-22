package app.flick.tv.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class LauncherTab(val label: String, val icon: ImageVector) {
    ForYou("For you", Icons.Default.Home),
    MoviesTv("Movies & TV", Icons.Default.Movie),
    HomeAssistant("Home Assistant", Icons.Default.Hub),
    Hermes("Hermes", Icons.Default.SmartToy),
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
    onMoveDown: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val barAlpha by animateFloatAsState(if (isIdle) 0.38f else 1f, tween(if (isIdle) 420 else 120), label = "topBarAlpha")
    var timeText by remember { mutableStateOf(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())) }
    LaunchedEffect(Unit) {
        while (true) {
            timeText = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            delay(15_000L)
        }
    }
    val tabRequesters = remember { LauncherTab.entries.associateWith { FocusRequester() } }
    val activeRequester = tabRequesters[selected] ?: FocusRequester.Default

    Row(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = barAlpha }
            .background(Brush.verticalGradient(listOf(Color(0x99020617), Color(0x44020617), Color.Transparent)))
            .padding(horizontal = 44.dp, vertical = 18.dp)
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown && onMoveDown != null) {
                    onMoveDown()
                    true
                } else false
            }
            .focusRestorer { activeRequester },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LauncherTab.entries.forEach { tab ->
            val isActive = tab == selected
            Surface(
                onClick = { onSelect(tab) },
                modifier = Modifier.focusRequester(tabRequesters.getValue(tab)),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = if (isActive) Color(0xCCFFFFFF) else Color(0x380F172A),
                    contentColor = if (isActive) Color(0xFF020617) else Color(0xFFE2E8F0),
                    focusedContainerColor = Color.White,
                    focusedContentColor = Color(0xFF020617),
                ),
                border = ClickableSurfaceDefaults.border(
                    border = Border(BorderStroke(1.dp, if (isActive) Color.Transparent else Color(0x28FFFFFF)), shape = RoundedCornerShape(999.dp)),
                    focusedBorder = Border(BorderStroke(1.5.dp, Color(0xFF38BDF8)), shape = RoundedCornerShape(999.dp)),
                ),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = if (isActive) 14.dp else 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Icon(tab.icon, contentDescription = tab.label, modifier = Modifier.size(18.dp))
                    if (isActive) {
                        Text(tab.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }
        Spacer(Modifier.weight(1f))
        NowPlayingPill(onOpenMediaHub = onOpenMediaHub)
        GlassCircleButton(icon = Icons.Default.AutoAwesome, desc = "AI Assistant (Hermes / Gemini)", onClick = onOpenAiAssistant)
        GlassCircleButton(icon = Icons.Default.QrCode2, desc = "Sign in with QR / HA SSO", onClick = onOpenQrLogin)
        if (activeProfile != null) {
            Surface(
                onClick = onOpenProfiles,
                shape = ClickableSurfaceDefaults.shape(CircleShape),
                colors = ClickableSurfaceDefaults.colors(containerColor = Color(0x440F172A)),
                border = ClickableSurfaceDefaults.border(
                    border = Border(BorderStroke(1.dp, Color(0x33FFFFFF)), shape = CircleShape),
                    focusedBorder = Border(BorderStroke(2.dp, Color(0xFF38BDF8)), shape = CircleShape),
                ),
                modifier = Modifier.size(34.dp),
            ) {
                ProfileAvatar(activeProfile, 34.dp)
            }
        }
        Text(timeText, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 4.dp))
        GlassCircleButton(icon = Icons.Default.Settings, desc = "Settings", onClick = onOpenSettings)
    }
}

@Composable
private fun GlassCircleButton(icon: ImageVector, desc: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x380F172A),
            contentColor = Color.White,
            focusedContainerColor = Color(0xFF38BDF8),
            focusedContentColor = Color(0xFF020617),
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color(0x28FFFFFF)), shape = CircleShape),
            focusedBorder = Border(BorderStroke(1.5.dp, Color.White), shape = CircleShape),
        ),
        modifier = Modifier.size(34.dp),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, desc, modifier = Modifier.size(18.dp))
        }
    }
}

/**
 * Glassmorphic Home Assistant control grid with clear Title + 1-line explanation + QR/SSO button.
 */
@Composable
fun HomeAssistantTabScreen(
    configStore: EcosystemConfigStore,
    controls: List<HaControl>,
    onToggleControl: (HaControl) -> Unit,
    onOpenDashboard: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenQrLogin: () -> Unit = {},
    onBackHome: () -> Unit,
) {
    val cfg = configStore.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 44.dp, end = 44.dp, top = 84.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Home Assistant", style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                Text("Control your rooms, live telemetry & kiosk dashboard from one glass view.", color = Color(0xCCCBD5E1), fontSize = 13.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    onClick = onOpenQrLogin,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(containerColor = Color(0x440F172A), contentColor = Color.White, focusedContainerColor = Color(0xFF38BDF8), focusedContentColor = Color(0xFF020617)),
                    border = ClickableSurfaceDefaults.border(border = Border(BorderStroke(1.dp, Color(0x33FFFFFF)), shape = RoundedCornerShape(999.dp))),
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.QrCode2, null, modifier = Modifier.size(16.dp))
                        Text("QR Sign-In", fontSize = 13.sp)
                    }
                }
                Surface(
                    onClick = onOpenDashboard,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xDD38BDF8), contentColor = Color(0xFF020617), focusedContainerColor = Color.White),
                ) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Dashboard, null, modifier = Modifier.size(16.dp))
                        Text("Kiosk Dashboard", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0x520F172A))
                .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(16.dp))
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            HaBadgeDot("MQTT", if (cfg.mqttConfigured) "${cfg.mqttHost}:${cfg.mqttPort}" else "Pending", cfg.mqttConfigured)
            HaBadgeDot("Local ADB", if (cfg.localAdbEnabled) "${cfg.localAdbHost}:${cfg.localAdbPort}" else "Off", cfg.localAdbEnabled)
            HaBadgeDot("Media Hub", if (cfg.mediaHubConfigured) "Linked" else "Auto", cfg.mediaHubConfigured)
            Spacer(Modifier.weight(1f))
            Text("HA: ${if (cfg.haConfigured) cfg.haUrl else "Not paired"}", color = Color(0xFF94A3B8), fontSize = 12.sp)
        }

        if (controls.isEmpty()) {
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0x520F172A)).border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(18.dp)).padding(28.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("No pinned Home Assistant controls yet", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Text("Use QR Sign-In above or Settings → HA & MQTT to link your server and pin lights, switches or scenes.", color = Color(0xFFCBD5E1), fontSize = 13.sp)
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(210.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(controls, key = { it.id }) { ctrl ->
                    val isOn = ctrl.state == "on"
                    Surface(
                        onClick = { onToggleControl(ctrl) },
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(18.dp)),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (isOn) Color(0x4438BDF8) else Color(0x520F172A),
                            focusedContainerColor = if (isOn) Color(0x6638BDF8) else Color(0x881E293B),
                        ),
                        border = ClickableSurfaceDefaults.border(
                            border = Border(BorderStroke(1.dp, if (isOn) Color(0x8838BDF8) else Color(0x28FFFFFF)), shape = RoundedCornerShape(18.dp)),
                            focusedBorder = Border(BorderStroke(2.dp, Color(0xFF38BDF8)), shape = RoundedCornerShape(18.dp)),
                        ),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
                        modifier = Modifier.height(104.dp),
                    ) {
                        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Icon(if (ctrl.kind == "light") Icons.Default.Lightbulb else Icons.Default.PowerSettingsNew, null, tint = if (isOn) Color(0xFF38BDF8) else Color(0xFF94A3B8), modifier = Modifier.size(22.dp))
                                Text((ctrl.state ?: "unknown").uppercase(), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (isOn) Color(0xFF7DD3FC) else Color(0xFF94A3B8))
                            }
                            Text(ctrl.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HaBadgeDot(label: String, value: String, ok: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).background(if (ok) Color(0xFF22C55E) else Color(0xFFF59E0B), CircleShape))
        Text("$label:", color = Color(0xFF94A3B8), fontSize = 12.sp)
        Text(value, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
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
) {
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
            .padding(start = 44.dp, end = 44.dp, top = 84.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Apps", style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                Text("All installed & virtual TV apps. Long-press OK on any tile to pin or move to All Apps.", color = Color(0xCCCBD5E1), fontSize = 13.sp)
            }
            Text("${filtered.size} shown", color = Color(0xFF7DD3FC), fontSize = 12.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            AppFilter.entries.forEach { f ->
                val active = f == filter
                Surface(
                    onClick = { filter = f },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (active) Color(0xCC38BDF8) else Color(0x440F172A),
                        contentColor = if (active) Color(0xFF020617) else Color(0xFFE2E8F0),
                        focusedContainerColor = Color.White,
                        focusedContentColor = Color(0xFF020617),
                    ),
                    border = ClickableSurfaceDefaults.border(border = Border(BorderStroke(1.dp, Color(0x28FFFFFF)), shape = RoundedCornerShape(999.dp))),
                ) {
                    Text(f.label, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp))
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
                    Text(app.name, color = Color(0xFFE2E8F0), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
