// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.launcherux

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.DeviceCopy
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.TuningConfigStore
import de.faserf.common.UnifiedWallpaperState
import de.faserf.common.UnifiedWallpaperStore
import de.faserf.common.WallpaperSourceMode
import de.faserf.updater.FaserfGithubLinks

internal enum class SettingsCategory(val label: String, val icon: ImageVector) {
    System("System & OS", Icons.Default.Tv),
    HomeLayout("Home & Layout", Icons.Default.Home),
    VirtualApps("Virtual Apps", Icons.Default.Apps),
    HomeAssistant("HA & MQTT", Icons.Default.Hub),
    Handoff("Handoff & Continuity", Icons.Default.Cast),
    MediaHub("Media Hub & Backups", Icons.Default.Backup),
    Hermes("Hermes & Wallpaper", Icons.Default.Slideshow),
    Updates("Updates (4 Managed)", Icons.Default.SystemUpdate),
    Appearance("Appearance & Profiles", Icons.Default.Palette),
    About("About", Icons.Default.Info),
}

internal fun LazyListScope.renderSettingsCategoryItems(
    cat: SettingsCategory,
    context: Context,
    cfg: FaserfRuntimeConfig,
    wallState: UnifiedWallpaperState,
    configStore: EcosystemConfigStore,
    tuningStore: TuningConfigStore?,
    ambilightStatusText: String,
    onUpdateWallState: (UnifiedWallpaperState) -> Unit,
    onNotice: (String) -> Unit,
    onOpenCoreSettings: () -> Unit,
    onOpenAndroidSettings: () -> Unit,
    onOpenHermes: () -> Unit,
    onOpenMediaHub: () -> Unit,
    onOpenScreensaverSettings: () -> Unit,
    onResetDefaultLayout: () -> Unit,
    onRestoreLauncherTile: () -> Unit,
    onTriggerBackup: () -> Unit,
    onTriggerRestore: () -> Unit,
    onAmbilightCalibrate: () -> Unit,
    onAmbilightRestore: () -> Unit,
) {
    val isPhoneUi = DeviceModeHelper.isPhoneMode(context, cfg.formFactorOverride)
    when (cat) {
        SettingsCategory.System -> {
            item {
                OsSettingRow("Device Form Factor", "Current: ${cfg.formFactorOverride.uppercase()}  •  ${DeviceCopy.action(isPhoneUi, "cycle Auto / TV / Phone")}", Icons.Default.Tv) {
                    val modes = listOf("auto", "tv", "phone")
                    val next = modes[(modes.indexOf(cfg.formFactorOverride) + 1) % modes.size]
                    configStore.update { it.copy(formFactorOverride = next) }
                    onNotice("Form factor: ${next.uppercase()}")
                }
            }
            item {
                OsSettingRow("AI Assistant Button", "Current: ${if (cfg.aiAssistantProvider == "gemini") "Google Gemini" else "Hermes Agent"}  •  ${DeviceCopy.action(isPhoneUi, "toggle")}", Icons.Default.SmartToy) {
                    val next = if (cfg.aiAssistantProvider == "gemini") "hermes" else "gemini"
                    configStore.update { it.copy(aiAssistantProvider = next) }
                    onNotice("AI Assistant: ${if (next == "gemini") "Google Gemini" else "Hermes Agent"}")
                }
            }
            item { OsSettingRow("Android TV OS Settings", "Open full system settings", Icons.Default.Tv, onClick = onOpenAndroidSettings) }
            item { OsSettingRow("Display & Sound", "HDMI, resolution, audio output", Icons.Default.GraphicEq) { launchSystem(context, Settings.ACTION_DISPLAY_SETTINGS) } }
            item { OsSettingRow("Network & Wi-Fi", "Connections & IP status", Icons.Default.Hub) { launchSystem(context, Settings.ACTION_WIFI_SETTINGS) } }
            item { OsSettingRow("Apps & Permissions", "Manage installed TV apps", Icons.Default.Apps) { launchSystem(context, Settings.ACTION_APPLICATION_SETTINGS) } }
            item { OsSettingRow("Screensaver (DreamService)", "Select active OS screensaver", Icons.Default.Slideshow, onClick = onOpenScreensaverSettings) }
            item { OsSettingRow("TV Companion (Remote / APK / Processes)", "Direct LAN web-app on port 8765 — scan QR or enter 6-digit PIN", Icons.Default.Hub) { onNotice("Open http://<tv-ip>:8765 in browser") } }
            item { OsSettingRow("Accessibility Service", "Enable remote key & automation bridge", Icons.Default.Settings) { launchSystem(context, Settings.ACTION_ACCESSIBILITY_SETTINGS) } }
        }
        SettingsCategory.HomeLayout -> {
            item {
                OsSettingRow("Open Wallpaper Space", "${cfg.homeTopSpacerDp}dp top space  •  ${DeviceCopy.action(isPhoneUi, "cycle 100 / 160 / 220 / 280dp")}", Icons.Default.Wallpaper) {
                    val steps = listOf(100, 160, 220, 280)
                    val next = steps[(steps.indexOf(cfg.homeTopSpacerDp) + 1) % steps.size]
                    configStore.update { it.copy(homeTopSpacerDp = next) }
                    onNotice("Wallpaper space: ${next}dp")
                }
            }
            item {
                OsSettingRow("Home Row Order", "Current: ${cfg.homeRowOrder.replace(",", " → ")}  •  ${DeviceCopy.action(isPhoneUi, "cycle presets")}", Icons.Default.Home) {
                    val presets = listOf(
                        "smart_feed,continue_watching,your_apps,channels",
                        "your_apps,continue_watching,smart_feed,channels",
                        "continue_watching,your_apps,smart_feed,channels",
                    )
                    val next = presets[(presets.indexOf(cfg.homeRowOrder) + 1) % presets.size]
                    configStore.update { it.copy(homeRowOrder = next) }
                    onNotice("Row order updated")
                }
            }
            item {
                OsSettingRow("Apps-Only Mode", if (cfg.appsOnlyMode) "ON — Clean apps dock only (hides Watch Next & channels)" else "OFF — Full Google TV recommendations", Icons.Default.Apps) {
                    configStore.update { it.copy(appsOnlyMode = !it.appsOnlyMode) }
                    onNotice("Apps-Only Mode: ${if (!cfg.appsOnlyMode) "ON" else "OFF"}")
                }
            }
            item {
                val tabSummary = listOfNotNull(
                    "Media".takeIf { cfg.tvMediaTabEnabled },
                    "Music".takeIf { cfg.mediaHubTabEnabled },
                    "Home".takeIf { cfg.tvHomeTabEnabled },
                    "Hermes".takeIf { cfg.tvHermesTabEnabled },
                    "Agents".takeIf { cfg.agyPluginEnabled },
                    "Widgets".takeIf { cfg.tvWidgetsTabEnabled },
                ).joinToString(" · ").ifBlank { "For you only" }
                OsSettingRow("TV Header Tabs", tabSummary, Icons.Default.Tv, onClick = onOpenCoreSettings)
            }
            item { OsSettingRow("TV Tab: Media", if (cfg.tvMediaTabEnabled) "ON (opt-out)" else "OFF", Icons.Default.Tv) { configStore.update { it.copy(tvMediaTabEnabled = !it.tvMediaTabEnabled) } } }
            item { OsSettingRow("TV Tab: Music", if (cfg.mediaHubTabEnabled) "ON (opt-out)" else "OFF", Icons.Default.GraphicEq) { configStore.update { it.copy(mediaHubTabEnabled = !it.mediaHubTabEnabled) } } }
            item { OsSettingRow("TV Tab: Home", if (cfg.tvHomeTabEnabled) "ON (opt-out)" else "OFF", Icons.Default.Hub) { configStore.update { it.copy(tvHomeTabEnabled = !it.tvHomeTabEnabled) } } }
            item { OsSettingRow("TV Tab: Hermes", if (cfg.tvHermesTabEnabled) "ON (opt-out)" else "OFF", Icons.Default.SmartToy) { configStore.update { it.copy(tvHermesTabEnabled = !it.tvHermesTabEnabled) } } }
            item { OsSettingRow("TV Tab: Widgets", if (cfg.tvWidgetsTabEnabled) "ON (opt-out)" else "OFF", Icons.Default.Apps) { configStore.update { it.copy(tvWidgetsTabEnabled = !it.tvWidgetsTabEnabled) } } }
            item { OsSettingRow("TV Tab: Agents (Opt-In)", if (cfg.agyPluginEnabled) "ON" else "OFF", Icons.Default.SmartToy) { configStore.update { it.copy(agyPluginEnabled = !it.agyPluginEnabled) } } }
            item { OsSettingRow("Reset Home Layout to Default (13 Apps)", "Restores the 12 core slots + Media Hub before All Apps", Icons.Default.Home) { onResetDefaultLayout(); onNotice("Default layout restored") } }
            item { OsSettingRow("Core Themes, Clock & Controls", "Open classic launcher drawer options", Icons.Default.Palette, onClick = onOpenCoreSettings) }
        }
        SettingsCategory.VirtualApps -> {
            item { OsSettingRow("Launcher Virtual App Tile", if (cfg.launcherTileHidden) "Hidden — ${DeviceCopy.action(isPhoneUi, "restore to dock")}" else "Visible in dock (deletable)", Icons.Default.Apps) { onRestoreLauncherTile(); onNotice("Launcher tile visible") } }
            item { OsSettingRow("Media Hub Virtual App", "Pinned at slot 13 before All Apps", Icons.Default.GraphicEq, onClick = onOpenMediaHub) }
            item { OsSettingRow("Google Play Store Virtual App", "Auto-managed fallback tile for Play Store", Icons.Default.Apps) { launchSystem(context, Settings.ACTION_APPLICATION_SETTINGS) } }
        }
        SettingsCategory.HomeAssistant -> {
            item { OsStatusPill("MQTT Broker", if (cfg.mqttConfigured) "${cfg.mqttHost}:${cfg.mqttPort}" else "Not configured", cfg.mqttConfigured) }
            item { OsStatusPill("Home Assistant URL", if (cfg.haConfigured) cfg.haUrl else "Pending pairing", cfg.haConfigured) }
            item { OsStatusPill("Local ADB Loopback", if (cfg.localAdbEnabled) "${cfg.localAdbHost}:${cfg.localAdbPort}" else "Disabled", cfg.localAdbEnabled) }
            item {
                OsSettingRow("Mirror Phone Notifications to TV", if (cfg.forwardPhoneNotificationsToTv) "ON — Forwarding to ${cfg.pairedTvDeviceId.ifBlank { "unpaired TV" }}" else "OFF — Opt-in privacy protection", Icons.Default.Hub) {
                    configStore.update { it.copy(forwardPhoneNotificationsToTv = !it.forwardPhoneNotificationsToTv) }
                    onNotice("Phone mirroring: ${if (!cfg.forwardPhoneNotificationsToTv) "ON" else "OFF"}")
                }
            }
            item { AmbilightSettingsItems(tuningStore, ambilightStatusText, onAmbilightCalibrate, onAmbilightRestore, onNotice) }
            item { OsSettingRow("Configure HA & Themes", "Open Home Assistant setup drawer", Icons.Default.Hub, onClick = onOpenCoreSettings) }
        }
        SettingsCategory.Handoff -> {
            renderHandoffContinuityItems(context = context, deviceId = cfg.deviceId, onNotice = onNotice)
        }
        SettingsCategory.MediaHub -> {
            item { OsStatusPill("Media Hub Broker", if (cfg.mediaHubConfigured) cfg.mediaHubUrl else "Auto-discovering via MQTT/mDNS", cfg.mediaHubConfigured) }
            item { OsSettingRow("Open Media Hub", "Jellyfin, IPTV Live TV, Seerr & DJ Mix", Icons.Default.GraphicEq, onClick = onOpenMediaHub) }
            item { MediaHubOptOutSettingsItems(configStore = configStore, onNotice = onNotice) }
            item { OsSettingRow("Backup Config to Media Hub Now", "Uploads profile, layout & wallpaper ZIP", Icons.Default.Backup) { onTriggerBackup(); onNotice("Backup queued") } }
            item { OsSettingRow("Restore Latest Backup", "Checks Media Hub for newest backup archive", Icons.Default.Backup) { onTriggerRestore(); onNotice("Checking Media Hub…") } }
        }
        SettingsCategory.Hermes -> {
            item {
                OsSettingRow("Dream Mode", if (cfg.useHaWebViewDream) "HA WebView Kiosk (30s 4K ambient fallback)" else "4K Ambient Dashboard", Icons.Default.Slideshow) {
                    configStore.update { it.copy(useHaWebViewDream = !it.useHaWebViewDream) }; onNotice("Updated Dream mode")
                }
            }
            item {
                val modes = listOf("off", "subtle", "cinema")
                val labels = mapOf("off" to "Off (Flat)", "subtle" to "Subtle (Default)", "cinema" to "Cinema Depth")
                val cur = de.faserf.tokens.SpatialDepthMode.fromWire(cfg.spatialDepthMode).wireValue
                OsSettingRow("3D Spatial Depth", "${labels[cur]}  •  ${DeviceCopy.action(isPhoneUi, "cycle")} (synced with HA)", Icons.Default.Layers) {
                    val next = modes[(modes.indexOf(cur) + 1) % modes.size]
                    configStore.update { it.copy(spatialDepthMode = next) }; onNotice("3D Depth: ${labels[next]}")
                }
            }
            item {
                OsSettingRow("Unified Wallpaper Source", "${wallState.sourceMode.label}  •  ${DeviceCopy.action(isPhoneUi, "cycle")}${if (cfg.seerrConnected) " (Seerr active)" else ""}", Icons.Default.Wallpaper) {
                    val modes = WallpaperSourceMode.availableModes(seerrConnected = cfg.seerrConnected)
                    val idx = modes.indexOf(wallState.sourceMode).takeIf { it >= 0 } ?: 0
                    val next = modes[(idx + 1) % modes.size]
                    UnifiedWallpaperStore.updateSettings(context, sourceMode = next)
                    onUpdateWallState(UnifiedWallpaperStore.get(context)); onNotice("Source: ${next.label}")
                }
            }
            item {
                OsSettingRow("Material You Dynamic Color", if (cfg.dynamicColorEnabled) "ON — Adaptive Monet palette on Android 12–17+" else "OFF — Fixed dark glass palette", Icons.Default.Palette) {
                    configStore.update { it.copy(dynamicColorEnabled = !it.dynamicColorEnabled) }
                    onNotice("Dynamic color: ${if (!cfg.dynamicColorEnabled) "ON" else "OFF"}")
                }
            }
            if (cfg.seerrConnected) item { OsStatusPill("Seerr Primary User", cfg.seerrUserOverride.ifBlank { "Auto-detected from Seerr" }, true) }
            item {
                OsSettingRow("Wallpaper Refresh Interval", "${wallState.intervalSeconds}s  •  synced across Launcher & Dream fallback", Icons.Default.Wallpaper) {
                    val steps = listOf(30, 60, 120, 300, 600)
                    val next = steps[(steps.indexOf(wallState.intervalSeconds) + 1) % steps.size]
                    UnifiedWallpaperStore.updateSettings(context, intervalSeconds = next)
                    onUpdateWallState(UnifiedWallpaperStore.get(context)); onNotice("Interval: ${next}s")
                }
            }
            item { OsSettingRow("Open Hermes Agent & Inspector", "CPU, RAM, Storage, Network & APKs", Icons.Default.SmartToy, onClick = onOpenHermes) }
            item {
                OsSettingRow("Preview Screensaver Now", "Launch HermesTvDreamService immediately", Icons.Default.Slideshow) {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_MAIN).setClassName("com.android.systemui", "com.android.systemui.Somnambulator").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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
        SettingsCategory.Appearance -> item { OsSettingRow("Wallpapers, Themes & Profiles", "Open visual customization drawer", Icons.Default.Palette, onClick = onOpenCoreSettings) }
        SettingsCategory.About -> {
            item { OsStatusPill("App", "Smart Home Launcher", true) }
            item { OsStatusPill("Maintainer", "@FaserF", true) }
            item {
                val repoLabel = FaserfGithubLinks.repoUrl(cfg.launcherRepo.ifBlank { "FaserF/smarthome-launcher" })
                    .removePrefix("https://")
                OsStatusPill("Repository", repoLabel, true)
            }
            item { OsStatusPill("Documentation", "faserf.github.io/smarthome-launcher", true) }
            item { OsStatusPill("Credits", "MIT · Upstream Flick TV foundation", true) }
        }
    }
}

@Composable
internal fun OsSettingRow(title: String, detail: String, icon: ImageVector, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.27f), Color.White, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.015f),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(icon, null, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(detail, fontSize = 12.sp, color = LocalContentColor.current.copy(alpha = 0.78f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Default.ChevronRight, null, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun OsStatusPill(label: String, value: String, ok: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.20f)).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(9.dp).background(if (ok) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary, CircleShape))
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.width(190.dp))
        Text(value, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

private fun launchSystem(context: Context, action: String) {
    runCatching { context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
