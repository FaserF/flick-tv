// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.launcherux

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Tv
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
import androidx.compose.ui.res.stringResource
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
import de.faserf.common.TuningConfigStore
import de.faserf.common.UnifiedWallpaperStore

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

    Box(Modifier.fillMaxSize().background(Color(0xDD020617)), contentAlignment = Alignment.Center) {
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
                ThreeWayTileCard(Icons.Default.Tv, "Android Settings", "TV system, display & network", Color(0xFF38BDF8), Modifier.weight(1f).focusRequester(defaultFocus), onSystemSettings)
                ThreeWayTileCard(Icons.Default.SmartToy, "Hermes Agent", "Inspector, vitals & screensaver", Color(0xFF2DD4BF), Modifier.weight(1f), onHermesAgent)
                ThreeWayTileCard(Icons.Default.Settings, "Launcher Settings", "Layout, MQTT & backups", Color(0xFF818CF8), Modifier.weight(1f), onLauncherSettings)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Surface(
                    onClick = onDismiss,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(Color(0x441E293B), Color(0xFFE2E8F0), Color.White, Color(0xFF020617)),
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
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xAA1E293B), focusedContainerColor = accent.copy(alpha = 0.2f)),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color(0x22FFFFFF)), shape = RoundedCornerShape(18.dp)),
            focusedBorder = Border(BorderStroke(2.5.dp, accent), shape = RoundedCornerShape(18.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) {
        Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Box(Modifier.size(44.dp).background(accent.copy(alpha = 0.2f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = accent, modifier = Modifier.size(24.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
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
    tuningStore: TuningConfigStore? = null,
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
        Column(Modifier.width(260.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
                colors = ClickableSurfaceDefaults.colors(Color(0x441E293B), Color(0xFFE2E8F0), Color.White, Color(0xFF020617)),
            ) {
                Text(stringResource(R.string.ux_back_to_launcher), fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
            }
        }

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
                    renderSettingsCategoryItems(
                        cat = cat, context = context, cfg = cfg, wallState = wallState,
                        configStore = configStore, tuningStore = tuningStore, ambilightStatusText = ambilightStatusText,
                        onUpdateWallState = { wallState = it }, onNotice = { notice = it },
                        onOpenCoreSettings = onOpenCoreSettings, onOpenAndroidSettings = onOpenAndroidSettings,
                        onOpenHermes = onOpenHermes, onOpenMediaHub = onOpenMediaHub,
                        onOpenScreensaverSettings = onOpenScreensaverSettings, onResetDefaultLayout = onResetDefaultLayout,
                        onRestoreLauncherTile = onRestoreLauncherTile, onTriggerBackup = onTriggerBackup,
                        onTriggerRestore = onTriggerRestore, onAmbilightCalibrate = onAmbilightCalibrate,
                        onAmbilightRestore = onAmbilightRestore,
                    )
                }
            }
        }
    }
}
