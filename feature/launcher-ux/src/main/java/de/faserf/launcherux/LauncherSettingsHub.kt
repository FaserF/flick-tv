package de.faserf.launcherux

import de.faserf.launcherux.R
import androidx.compose.ui.res.stringResource
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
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
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.UnifiedWallpaperStore
import de.faserf.common.WallpaperSourceMode

/**
 * Centered glassmorphic 3-way Launcher Virtual App modal:
 *  - Android System Settings (DEFAULT focus)
 *  - Hermes Agent
 *  - Launcher Settings
 */
@Composable
fun LauncherThreeWayPrompt(
    onSystemSettings: () -> Unit,
    onHermesAgent: () -> Unit,
    onLauncherSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val defaultFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { defaultFocus.requestFocus() } }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xDD020617)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(760.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xEE0F172A))
                .border(1.dp, Color(0x3338BDF8), RoundedCornerShape(24.dp))
                .padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Smart Home Launcher", style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.ux_choose_destination), color = Color(0xFF94A3B8), fontSize = 14.sp)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ThreeWayTileCard(
                    icon = Icons.Default.Tv,
                    title = "Android Settings",
                    subtitle = "TV system, display & network",
                    accent = Color(0xFF38BDF8),
                    modifier = Modifier.weight(1f).focusRequester(defaultFocus),
                    onClick = onSystemSettings,
                )
                ThreeWayTileCard(
                    icon = Icons.Default.SmartToy,
                    title = "Hermes Agent",
                    subtitle = "Inspector, vitals & screensaver",
                    accent = Color(0xFF2DD4BF),
                    modifier = Modifier.weight(1f),
                    onClick = onHermesAgent,
                )
                ThreeWayTileCard(
                    icon = Icons.Default.Settings,
                    title = "Launcher Settings",
                    subtitle = "Layout, MQTT & backups",
                    accent = Color(0xFF818CF8),
                    modifier = Modifier.weight(1f),
                    onClick = onLauncherSettings,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Surface(
                    onClick = onDismiss,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color(0x441E293B),
                        contentColor = Color(0xFFE2E8F0),
                        focusedContainerColor = Color.White,
                        focusedContentColor = Color(0xFF020617),
                    ),
                ) {
                    Text(stringResource(R.string.ux_close), fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun ThreeWayTileCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(156.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(18.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0xAA1E293B),
            focusedContainerColor = accent.copy(alpha = 0.2f),
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color(0x22FFFFFF)), shape = RoundedCornerShape(18.dp)),
            focusedBorder = Border(BorderStroke(2.5.dp, accent), shape = RoundedCornerShape(18.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(18.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(Modifier.size(44.dp).background(accent.copy(alpha = 0.2f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = accent, modifier = Modifier.size(24.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    subtitle,
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private enum class SettingsCategory(val label: String, val icon: ImageVector) {
    System("System & OS", Icons.Default.Tv),
    HomeLayout("Home & Layout", Icons.Default.Home),
    VirtualApps("Virtual Apps", Icons.Default.Apps),
    HomeAssistant("HA & MQTT", Icons.Default.Hub),
    MediaHub("Media Hub & Backups", Icons.Default.Backup),
    Hermes("Hermes & Wallpaper", Icons.Default.Slideshow),
    Updates("Updates (4 Managed)", Icons.Default.SystemUpdate),
    Appearance("Appearance & Profiles", Icons.Default.Palette),
    About("About", Icons.Default.Info),
}

/**
 * Full-screen two-pane Google TV OS-style Settings UI:
 * Left category rail + right detail pane with smooth crossfade transitions.
 */
@Composable
fun LauncherSettingsHub(
    configStore: EcosystemConfigStore,
    onOpenCoreSettings: () -> Unit,
    onOpenAndroidSettings: () -> Unit,
    onOpenHermes: () -> Unit,
    onOpenMediaHub: () -> Unit,
    onOpenScreensaverSettings: () -> Unit,
    onResetDefaultLayout: () -> Unit,
    onRestoreLauncherTile: () -> Unit,
    onTriggerBackup: () -> Unit,
    onTriggerRestore: () -> Unit,
    tuningStore: de.faserf.common.TuningConfigStore? = null,
    ambilightStatusText: String = "",
    onAmbilightCalibrate: () -> Unit = {},
    onAmbilightRestore: () -> Unit = {},
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val cfg by configStore.state.collectAsState()
    var wallState by remember { mutableStateOf(UnifiedWallpaperStore.get(context)) }
    var selected by remember { mutableStateOf(SettingsCategory.System) }
    var notice by remember { mutableStateOf("") }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.horizontalGradient(listOf(Color(0xFF040914), Color(0xFF07111F), Color(0xFF020617))))
            .padding(horizontal = 36.dp, vertical = 22.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        // Left Rail
        Column(
            modifier = Modifier.width(260.dp).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(R.string.ux_settings), style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp, bottom = 10.dp))
            SettingsCategory.entries.forEach { cat ->
                val active = cat == selected
                Surface(
                    onClick = { selected = cat },
                    modifier = Modifier.fillMaxWidth(),
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (active) Color(0x3338BDF8) else Color.Transparent,
                        contentColor = if (active) Color(0xFF38BDF8) else Color(0xFFCBD5E1),
                        focusedContainerColor = Color(0xFF38BDF8),
                        focusedContentColor = Color(0xFF020617),
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(cat.icon, null, modifier = Modifier.size(18.dp))
                        Text(cat.label, fontSize = 14.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Surface(
                onClick = onBack,
                modifier = Modifier.fillMaxWidth(),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = Color(0x441E293B),
                    contentColor = Color(0xFFE2E8F0),
                    focusedContainerColor = Color.White,
                    focusedContentColor = Color(0xFF020617),
                ),
            ) {
                Text(stringResource(R.string.ux_back_to_launcher), fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
            }
        }

        // Right Detail Pane
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0x880F172A))
                .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(20.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(selected.label, style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.SemiBold)
                if (notice.isNotBlank()) Text(notice, color = Color(0xFF38BDF8), fontSize = 12.sp)
            }
            AnimatedContent(
                targetState = selected,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                modifier = Modifier.weight(1f),
                label = "SettingsPane",
            ) { cat ->
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 28.dp)) {
                    when (cat) {
                        SettingsCategory.System -> {
                            val isPhoneUi = de.faserf.common.DeviceModeHelper.isPhoneMode(context, cfg.formFactorOverride)
                            item {
                                OsSettingRow(
                                    "Device Form Factor",
                                    "Current: ${cfg.formFactorOverride.uppercase()}  •  ${de.faserf.common.DeviceCopy.action(isPhoneUi, "cycle Auto / TV / Phone")}",
                                    Icons.Default.Tv,
                                ) {
                                    val modes = listOf("auto", "tv", "phone")
                                    val next = modes[(modes.indexOf(cfg.formFactorOverride) + 1) % modes.size]
                                    configStore.update { it.copy(formFactorOverride = next) }
                                    notice = "Form factor: ${next.uppercase()}"
                                }
                            }
                            item {
                                OsSettingRow(
                                    "AI Assistant Button",
                                    "Current: ${if (cfg.aiAssistantProvider == "gemini") "Google Gemini" else "Hermes Agent"}  •  ${de.faserf.common.DeviceCopy.action(isPhoneUi, "toggle")}",
                                    Icons.Default.SmartToy,
                                ) {
                                    val next = if (cfg.aiAssistantProvider == "gemini") "hermes" else "gemini"
                                    configStore.update { it.copy(aiAssistantProvider = next) }
                                    notice = "AI Assistant: ${if (next == "gemini") "Google Gemini" else "Hermes Agent"}"
                                }
                            }
                            item { OsSettingRow("Android TV OS Settings", "Open full system settings", Icons.Default.Tv, onClick = onOpenAndroidSettings) }
                            item { OsSettingRow("Display & Sound", "HDMI, resolution, audio output", Icons.Default.GraphicEq) { launchSystem(context, Settings.ACTION_DISPLAY_SETTINGS) } }
                            item { OsSettingRow("Network & Wi-Fi", "Connections & IP status", Icons.Default.Hub) { launchSystem(context, Settings.ACTION_WIFI_SETTINGS) } }
                            item { OsSettingRow("Apps & Permissions", "Manage installed TV apps", Icons.Default.Apps) { launchSystem(context, Settings.ACTION_APPLICATION_SETTINGS) } }
                            item { OsSettingRow("Screensaver (DreamService)", "Select active OS screensaver", Icons.Default.Slideshow, onClick = onOpenScreensaverSettings) }
                            item { OsSettingRow("TV Companion (Remote / APK / Processes)", "Direct LAN/Tailscale web-app on port 8765 — scan QR or enter 6-digit PIN", Icons.Default.Hub) { notice = "Open http://<tv-ip>:8765 in browser" } }
                            item { OsSettingRow("Accessibility Service", "Enable remote key & automation bridge", Icons.Default.Settings) { launchSystem(context, Settings.ACTION_ACCESSIBILITY_SETTINGS) } }
                        }
                        SettingsCategory.HomeLayout -> {
                            val isPhoneUi = de.faserf.common.DeviceModeHelper.isPhoneMode(context, cfg.formFactorOverride)
                            item {
                                OsSettingRow(
                                    "Open Wallpaper Space",
                                    "${cfg.homeTopSpacerDp}dp top space  •  ${de.faserf.common.DeviceCopy.action(isPhoneUi, "cycle 100 / 160 / 220 / 280dp")}",
                                    Icons.Default.Wallpaper,
                                ) {
                                    val steps = listOf(100, 160, 220, 280)
                                    val next = steps[(steps.indexOf(cfg.homeTopSpacerDp) + 1) % steps.size]
                                    configStore.update { it.copy(homeTopSpacerDp = next) }
                                    notice = "Wallpaper space: ${next}dp"
                                }
                            }
                            item {
                                OsSettingRow(
                                    "Home Row Order",
                                    "Current: ${cfg.homeRowOrder.replace(",", " → ")}  •  ${de.faserf.common.DeviceCopy.action(isPhoneUi, "cycle presets")}",
                                    Icons.Default.Home,
                                ) {
                                    val presets = listOf(
                                        "smart_feed,continue_watching,your_apps,channels",
                                        "your_apps,continue_watching,smart_feed,channels",
                                        "continue_watching,your_apps,smart_feed,channels",
                                    )
                                    val next = presets[(presets.indexOf(cfg.homeRowOrder) + 1) % presets.size]
                                    configStore.update { it.copy(homeRowOrder = next) }
                                    notice = "Row order updated"
                                }
                            }
                            item {
                                OsSettingRow(
                                    "Apps-Only Mode",
                                    if (cfg.appsOnlyMode) "ON — Clean apps dock only (hides Watch Next & channels)" else "OFF — Full Google TV recommendations",
                                    Icons.Default.Apps,
                                ) {
                                    configStore.update { it.copy(appsOnlyMode = !it.appsOnlyMode) }
                                    notice = "Apps-Only Mode: ${if (!cfg.appsOnlyMode) "ON" else "OFF"}"
                                }
                            }
                            item { OsSettingRow("Reset Home Layout to Default (13 Apps)", "Restores the 12 core slots + Media Hub before All Apps", Icons.Default.Home) { onResetDefaultLayout(); notice = "Default layout restored" } }
                            item { OsSettingRow("Core Themes, Clock & Controls", "Open classic launcher drawer options", Icons.Default.Palette, onClick = onOpenCoreSettings) }
                        }
                        SettingsCategory.VirtualApps -> {
                            val isPhoneUi = de.faserf.common.DeviceModeHelper.isPhoneMode(context, cfg.formFactorOverride)
                            item { OsSettingRow("Launcher Virtual App Tile", if (cfg.launcherTileHidden) "Hidden — ${de.faserf.common.DeviceCopy.action(isPhoneUi, "restore to dock")}" else "Visible in dock (deletable)", Icons.Default.Apps) { onRestoreLauncherTile(); notice = "Launcher tile visible" } }
                            item { OsSettingRow("Media Hub Virtual App", "Pinned at slot 13 before All Apps", Icons.Default.GraphicEq, onClick = onOpenMediaHub) }
                            item { OsSettingRow("Google Play Store Virtual App", "Auto-managed fallback tile for Play Store", Icons.Default.Apps) { launchSystem(context, Settings.ACTION_APPLICATION_SETTINGS) } }
                        }
                        SettingsCategory.HomeAssistant -> {
                            item { OsStatusPill("MQTT Broker", if (cfg.mqttConfigured) "${cfg.mqttHost}:${cfg.mqttPort}" else "Not configured", cfg.mqttConfigured) }
                            item { OsStatusPill("Home Assistant URL", if (cfg.haConfigured) cfg.haUrl else "Pending pairing", cfg.haConfigured) }
                            item { OsStatusPill("Local ADB Loopback", if (cfg.localAdbEnabled) "${cfg.localAdbHost}:${cfg.localAdbPort}" else "Disabled", cfg.localAdbEnabled) }
                            item {
                                OsSettingRow(
                                    "Mirror Phone Notifications to TV",
                                    if (cfg.forwardPhoneNotificationsToTv) "ON — Forwarding to ${cfg.pairedTvDeviceId.ifBlank { "unpaired TV" }}" else "OFF — Opt-in privacy protection",
                                    Icons.Default.Hub,
                                ) {
                                    configStore.update { it.copy(forwardPhoneNotificationsToTv = !it.forwardPhoneNotificationsToTv) }
                                    notice = "Phone mirroring: ${if (!cfg.forwardPhoneNotificationsToTv) "ON" else "OFF"}"
                                }
                            }
                            item {
                                AmbilightSettingsItems(
                                    tuningStore = tuningStore,
                                    statusSummary = ambilightStatusText,
                                    onCalibrate = onAmbilightCalibrate,
                                    onRestoreLights = onAmbilightRestore,
                                    onNotice = { notice = it },
                                )
                            }
                            item { OsSettingRow("Configure HA & Themes", "Open Home Assistant setup drawer", Icons.Default.Hub, onClick = onOpenCoreSettings) }
                        }
                        SettingsCategory.MediaHub -> {
                            item { OsStatusPill("Media Hub Broker", if (cfg.mediaHubConfigured) cfg.mediaHubUrl else "Auto-discovering via MQTT/mDNS", cfg.mediaHubConfigured) }
                            item { OsSettingRow("Open Media Hub", "Jellyfin, IPTV Live TV, Seerr & DJ Mix", Icons.Default.GraphicEq, onClick = onOpenMediaHub) }
                            item { MediaHubOptOutSettingsItems(configStore = configStore, onNotice = { notice = it }) }
                            item { OsSettingRow("Backup Config to Media Hub Now", "Uploads profile, layout & wallpaper ZIP", Icons.Default.Backup) { onTriggerBackup(); notice = "Backup queued" } }
                            item { OsSettingRow("Restore Latest Backup", "Checks Media Hub for newest backup archive", Icons.Default.Backup) { onTriggerRestore(); notice = "Checking Media Hub…" } }
                        }
                        SettingsCategory.Hermes -> {
                            item {
                                OsSettingRow(
                                    "Dream Mode",
                                    if (cfg.useHaWebViewDream) "HA WebView Kiosk (30s 4K ambient fallback)" else "4K Ambient Dashboard",
                                    Icons.Default.Slideshow,
                                ) {
                                    configStore.update { it.copy(useHaWebViewDream = !it.useHaWebViewDream) }
                                    notice = "Updated Dream mode"
                                }
                            }
                            item {
                                val isPhoneUi = de.faserf.common.DeviceModeHelper.isPhoneMode(context, cfg.formFactorOverride)
                                OsSettingRow(
                                    "Unified Wallpaper Source",
                                    "${wallState.sourceMode.label}  •  ${de.faserf.common.DeviceCopy.action(isPhoneUi, "cycle")}${if (cfg.seerrConnected) " (Seerr active)" else ""}",
                                    Icons.Default.Wallpaper,
                                ) {
                                    val modes = WallpaperSourceMode.availableModes(seerrConnected = cfg.seerrConnected)
                                    val idx = modes.indexOf(wallState.sourceMode).takeIf { it >= 0 } ?: 0
                                    val next = modes[(idx + 1) % modes.size]
                                    UnifiedWallpaperStore.updateSettings(context, sourceMode = next)
                                    wallState = UnifiedWallpaperStore.get(context)
                                    notice = "Source: ${next.label}"
                                }
                            }
                            item {
                                OsSettingRow(
                                    "Material You Dynamic Color",
                                    if (cfg.dynamicColorEnabled) "ON — Adaptive Monet palette on Android 12–17+" else "OFF — Fixed dark glass palette",
                                    Icons.Default.Palette,
                                ) {
                                    configStore.update { it.copy(dynamicColorEnabled = !it.dynamicColorEnabled) }
                                    notice = "Dynamic color: ${if (!cfg.dynamicColorEnabled) "ON" else "OFF"}"
                                }
                            }
                            if (cfg.seerrConnected) {
                                item {
                                    OsStatusPill(
                                        "Seerr Primary User",
                                        cfg.seerrUserOverride.ifBlank { "Auto-detected from Seerr" },
                                        true,
                                    )
                                }
                            }
                            item {
                                OsSettingRow(
                                    "Wallpaper Refresh Interval",
                                    "${wallState.intervalSeconds}s  •  synced across Launcher & Dream fallback",
                                    Icons.Default.Wallpaper,
                                ) {
                                    val steps = listOf(30, 60, 120, 300, 600)
                                    val next = steps[(steps.indexOf(wallState.intervalSeconds) + 1) % steps.size]
                                    UnifiedWallpaperStore.updateSettings(context, intervalSeconds = next)
                                    wallState = UnifiedWallpaperStore.get(context)
                                    notice = "Interval: ${next}s"
                                }
                            }
                            item { OsSettingRow("Open Hermes Agent & Inspector", "CPU, RAM, Storage, Network & APKs", Icons.Default.SmartToy, onClick = onOpenHermes) }
                            item {
                                OsSettingRow("Preview Screensaver Now", "Launch HermesTvDreamService immediately", Icons.Default.Slideshow) {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_MAIN)
                                                .setClassName("com.android.systemui", "com.android.systemui.Somnambulator")
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    }
                                }
                            }
                        }
                        SettingsCategory.Updates -> {
                            item { OsStatusPill("Android TV OS", "Managed via MQTT update entity", true) }
                            item { OsStatusPill("Smart Home Launcher", "GitHub Releases (${cfg.launcherRepo})", true) }
                            item { OsStatusPill("SmartTube", cfg.smartTubePackage, true) }
                            item { OsStatusPill("Google Play Store (Aggregated)", "Batch Play updates via MQTT", true) }
                            item { OsSettingRow("Open Core Update Panel", "Check & download signed APK update", Icons.Default.SystemUpdate, onClick = onOpenCoreSettings) }
                        }
                        SettingsCategory.Appearance -> {
                            item { OsSettingRow("Wallpapers, Themes & Profiles", "Open visual customization drawer", Icons.Default.Palette, onClick = onOpenCoreSettings) }
                        }
                        SettingsCategory.About -> {
                            item { OsStatusPill("App", "Smart Home Launcher", true) }
                            item { OsStatusPill("Maintainer", "@FaserF", true) }
                            item { OsStatusPill("Repository", "github.com/FaserF/smarthome-launcher", true) }
                            item { OsStatusPill("Documentation", "faserf.github.io/smarthome-launcher", true) }
                            item { OsStatusPill("Credits", "MIT · Upstream Flick TV foundation", true) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OsSettingRow(title: String, detail: String, icon: ImageVector, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x441E293B),
            contentColor = Color.White,
            focusedContainerColor = Color(0xFF38BDF8),
            focusedContentColor = Color(0xFF020617),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.015f),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(icon, null, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(detail, fontSize = 12.sp, color = androidx.tv.material3.LocalContentColor.current.copy(alpha = 0.78f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Default.ChevronRight, null, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun OsStatusPill(label: String, value: String, ok: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x331E293B))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(9.dp).background(if (ok) Color(0xFF22C55E) else Color(0xFFF59E0B), CircleShape))
        Text(label, color = Color(0xFF94A3B8), fontSize = 13.sp, modifier = Modifier.width(190.dp))
        Text(value, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

private fun launchSystem(context: android.content.Context, action: String) {
    runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
