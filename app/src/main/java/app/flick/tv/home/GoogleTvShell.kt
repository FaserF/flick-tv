package app.flick.tv.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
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
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import app.flick.tv.homeassistant.HaControl
import app.flick.tv.profiles.Profile
import app.flick.tv.profiles.ProfileAvatar
import de.faserf.common.EcosystemConfigStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class LauncherTab(val label: String) {
    ForYou("For you"),
    MoviesTv("Movies & TV"),
    HomeAssistant("Home Assistant"),
    Hermes("Hermes"),
    Apps("Apps"),
}

/**
 * Single unified Google TV top chrome bar (ZERO overlap with Home content):
 * Left: emblem + tabs | Center-right: NowPlayingPill | Right: Profile avatar, Clock, Settings icon.
 */
@Composable
fun GoogleTvTopTabs(
    selected: LauncherTab,
    onSelect: (LauncherTab) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMediaHub: () -> Unit,
    activeProfile: Profile? = null,
    onOpenProfiles: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val timeText = remember { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color(0xDD020617), Color(0x00020617))))
            .padding(horizontal = 40.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(R.drawable.flick_icon),
            contentDescription = "Smart Home Launcher",
            modifier = Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)),
        )
        Spacer(Modifier.width(4.dp))
        LauncherTab.entries.forEach { tab ->
            val isActive = tab == selected
            Surface(
                onClick = { onSelect(tab) },
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = if (isActive) Color(0xFF38BDF8) else Color.Transparent,
                    contentColor = if (isActive) Color(0xFF020617) else Color(0xFFCBD5E1),
                    focusedContainerColor = if (isActive) Color.White else Color(0x551E293B),
                    focusedContentColor = if (isActive) Color(0xFF020617) else Color.White,
                ),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
            ) {
                Text(
                    tab.label,
                    fontSize = 13.sp,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                )
            }
        }
        Spacer(Modifier.weight(1f))
        NowPlayingPill(onOpenMediaHub = onOpenMediaHub)
        if (activeProfile != null) {
            Surface(
                onClick = onOpenProfiles,
                shape = ClickableSurfaceDefaults.shape(CircleShape),
                colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent),
                border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Color(0xFF38BDF8)), shape = CircleShape)),
                modifier = Modifier.size(34.dp),
            ) {
                ProfileAvatar(activeProfile, 34.dp)
            }
        }
        Text(timeText, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 4.dp))
        Surface(
            onClick = onOpenSettings,
            shape = ClickableSurfaceDefaults.shape(CircleShape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color(0x551E293B),
                contentColor = Color.White,
                focusedContainerColor = Color(0xFF38BDF8),
                focusedContentColor = Color(0xFF020617),
            ),
            modifier = Modifier.size(34.dp),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Settings, "Settings", modifier = Modifier.size(18.dp))
            }
        }
    }
}

/**
 * Native Home Assistant control tile grid + quick-launch button for fullscreen kiosk dashboard.
 */
@Composable
fun HomeAssistantTabScreen(
    configStore: EcosystemConfigStore,
    controls: List<HaControl>,
    onToggleControl: (HaControl) -> Unit,
    onOpenDashboard: () -> Unit,
    onOpenSettings: () -> Unit,
    onBackHome: () -> Unit,
) {
    val cfg = configStore.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF07111F), Color(0xFF030712), Color(0xFF020617))))
            .padding(horizontal = 40.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xAA0F172A))
                .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(16.dp))
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            HaBadgeDot("MQTT", if (cfg.mqttConfigured) "${cfg.mqttHost}:${cfg.mqttPort}" else "Pending", cfg.mqttConfigured)
            HaBadgeDot("Local ADB", if (cfg.localAdbEnabled) "${cfg.localAdbHost}:${cfg.localAdbPort}" else "Off", cfg.localAdbEnabled)
            HaBadgeDot("Media Hub", if (cfg.mediaHubConfigured) "Linked" else "Auto", cfg.mediaHubConfigured)
            Spacer(Modifier.weight(1f))
            Surface(
                onClick = onOpenDashboard,
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF38BDF8), contentColor = Color(0xFF020617), focusedContainerColor = Color.White),
            ) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Dashboard, null, modifier = Modifier.size(16.dp))
                    Text("Open Kiosk Dashboard", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Surface(
                onClick = onOpenSettings,
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                colors = ClickableSurfaceDefaults.colors(containerColor = Color(0x551E293B), contentColor = Color.White, focusedContainerColor = Color(0xFF38BDF8), focusedContentColor = Color(0xFF020617)),
            ) {
                Text("Configure", fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
            }
        }

        if (controls.isEmpty()) {
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0x880F172A)).border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(16.dp)).padding(28.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("No pinned Home Assistant controls yet", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Text("Open Settings → Home Assistant & MQTT to pair your server or launch the full Kiosk Dashboard above.", color = Color(0xFF94A3B8), fontSize = 13.sp)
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
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (isOn) Color(0x3338BDF8) else Color(0xAA0F172A),
                            focusedContainerColor = if (isOn) Color(0x5538BDF8) else Color(0xFF1E293B),
                        ),
                        border = ClickableSurfaceDefaults.border(
                            border = Border(BorderStroke(1.dp, if (isOn) Color(0x6638BDF8) else Color(0x22FFFFFF)), shape = RoundedCornerShape(16.dp)),
                            focusedBorder = Border(BorderStroke(2.dp, Color(0xFF38BDF8)), shape = RoundedCornerShape(16.dp)),
                        ),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
                        modifier = Modifier.height(104.dp),
                    ) {
                        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (ctrl.kind == "light") Icons.Default.Lightbulb else Icons.Default.PowerSettingsNew,
                                    null,
                                    tint = if (isOn) Color(0xFF38BDF8) else Color(0xFF64748B),
                                    modifier = Modifier.size(22.dp),
                                )
                                Text(
                                    (ctrl.state ?: "unknown").uppercase(),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isOn) Color(0xFF38BDF8) else Color(0xFF94A3B8),
                                )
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
 * Dedicated categorized Apps tab with filter chips & Pin/Unpin badges.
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
            .background(Brush.verticalGradient(listOf(Color(0xFF07111F), Color(0xFF020617))))
            .padding(horizontal = 40.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            AppFilter.entries.forEach { f ->
                val active = f == filter
                Surface(
                    onClick = { filter = f },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (active) Color(0xFF38BDF8) else Color(0x551E293B),
                        contentColor = if (active) Color(0xFF020617) else Color(0xFFE2E8F0),
                        focusedContainerColor = Color.White,
                        focusedContentColor = Color(0xFF020617),
                    ),
                ) {
                    Text(f.label, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp))
                }
            }
            Spacer(Modifier.weight(1f))
            Text("${filtered.size} apps · Long-press OK to Pin/Unpin", color = Color(0xFF94A3B8), fontSize = 12.sp)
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
                        AppCard(
                            app = app,
                            compact = false,
                            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                            onClick = { onLaunch(app) },
                            onLongClick = { onTogglePin(app, isPinned) },
                        )
                        if (isPinned) {
                            Box(
                                Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp).background(Color(0xDD38BDF8), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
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
