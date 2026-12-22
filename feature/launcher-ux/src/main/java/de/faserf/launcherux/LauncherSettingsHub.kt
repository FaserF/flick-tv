package de.faserf.launcherux

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import de.faserf.common.EcosystemConfigStore

/**
 * 3-Way Launcher Virtual App prompt:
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xD9020617))
            .padding(64.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Smart Home Launcher", style = MaterialTheme.typography.headlineLarge, color = Color.White)
        Button(onClick = onSystemSettings, modifier = Modifier.fillMaxWidth().focusRequester(defaultFocus)) {
            Text("Android System Settings")
        }
        Button(onClick = onHermesAgent, modifier = Modifier.fillMaxWidth()) {
            Text("Hermes Agent")
        }
        Button(onClick = onLauncherSettings, modifier = Modifier.fillMaxWidth()) {
            Text("Launcher Settings")
        }
        Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
            Text("Back")
        }
    }
}

/**
 * Grouped Smart Home Launcher settings hub with smart jump-offs and ecosystem status.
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
    onBack: () -> Unit,
) {
    val cfg = configStore.current
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF020617))
            .padding(36.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("Smart Home Launcher Settings", style = MaterialTheme.typography.headlineMedium, color = Color.White)
        }
        item {
            SectionCard("Home Layout & Appearance") {
                Button(onClick = onOpenCoreSettings, modifier = Modifier.fillMaxWidth()) { Text("Themes, Wallpapers, Profiles & Controls") }
                Button(onClick = onResetDefaultLayout, modifier = Modifier.fillMaxWidth()) { Text("Reset Home Layout to Default (12 Apps)") }
                if (cfg.launcherTileHidden) {
                    Button(onClick = onRestoreLauncherTile, modifier = Modifier.fillMaxWidth()) { Text("Restore Launcher Virtual App Tile") }
                }
            }
        }
        item {
            SectionCard("Ecosystem & Auto-Discovery") {
                Text("MQTT: ${if (cfg.mqttConfigured) "${cfg.mqttHost}:${cfg.mqttPort}" else "Not configured"}", color = Color(0xFF94A3B8))
                Text("Media Hub: ${if (cfg.mediaHubConfigured) cfg.mediaHubUrl else "Discovering via MQTT/mDNS..."}", color = Color(0xFF94A3B8))
                Text("Local ADB Loopback: ${if (cfg.localAdbEnabled) "${cfg.localAdbHost}:${cfg.localAdbPort}" else "Disabled"}", color = Color(0xFF94A3B8))
                Button(onClick = onOpenMediaHub, modifier = Modifier.fillMaxWidth()) { Text("Open Media Hub (Jellyfin / IPTV / Seerr)") }
                Button(onClick = onOpenHermes, modifier = Modifier.fillMaxWidth()) { Text("Open Hermes Agent & TV Inspector") }
            }
        }
        item {
            SectionCard("Backups & Screensaver") {
                Button(onClick = onTriggerBackup, modifier = Modifier.fillMaxWidth()) { Text("Backup Config to Media Hub Now") }
                Button(onClick = onTriggerRestore, modifier = Modifier.fillMaxWidth()) { Text("Restore Latest Backup from Media Hub") }
                Button(onClick = onOpenScreensaverSettings, modifier = Modifier.fillMaxWidth()) { Text("Screensaver (DreamService) Settings") }
            }
        }
        item {
            SectionCard("System Jump-Offs") {
                Button(onClick = onOpenAndroidSettings, modifier = Modifier.fillMaxWidth()) { Text("Android System Settings") }
                Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back to Home") }
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF0F172A), RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = Color(0xFF38BDF8))
        content()
    }
}
