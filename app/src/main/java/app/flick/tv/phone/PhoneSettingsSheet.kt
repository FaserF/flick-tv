// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.flick.tv.R
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.apps.AppEntry
import de.faserf.common.M3ExpressiveTokens

/**
 * Pixel+ Home, Adaptive Icons, Gestures, QSB & Hidden Apps configuration bottom sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneSettingsSheet(
    config: PhoneLauncherConfig,
    allApps: List<AppEntry>,
    onUpdate: ((PhoneLauncherConfig) -> PhoneLauncherConfig) -> Unit,
    onOpenFullSettings: () -> Unit,
    onOpenUpdates: () -> Unit = onOpenFullSettings,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = LauncherShapeTokens.SheetTop,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.94f),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 540.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.phone_settings_title),
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val quickCtx = LocalContext.current
                FilledTonalButton(
                    onClick = {
                        onDismiss()
                        (quickCtx.applicationContext as? app.flick.tv.FlickApplication)
                            ?.ecosystem?.openOverlay(app.flick.tv.EcosystemOverlay.AiNotificationHub())
                    },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f),
                ) { Text("AI Notifications", maxLines = 1) } // i18n-ignore
                FilledTonalButton(
                    onClick = { onDismiss(); onOpenUpdates() },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f),
                ) { Text("Updates (OTA)", maxLines = 1) } // i18n-ignore
                Button(
                    onClick = { onDismiss(); onOpenFullSettings() },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.phone_settings_all), maxLines = 1) }
            }

            SectionLabel("Style & Custom-DPI Grid")
            ToggleRow("Auto-Scale Grid to Custom DPI", config.autoDpiGrid) { v -> onUpdate { it.copy(autoDpiGrid = v) } }
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(4 to 5, 5 to 6, 6 to 7, 7 to 8, 8 to 10).forEach { (c, r) ->
                    ChoicePill("${c}×${r}", !config.autoDpiGrid && config.gridColumns == c && config.gridRows == r) {
                        onUpdate { it.copy(autoDpiGrid = false, gridColumns = c, gridRows = r) }
                    }
                }
            }
            Text("Dock Slots (${config.dockSlots})", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (4..7).forEach { slots ->
                    ChoicePill("$slots", config.dockSlots == slots) {
                        onUpdate { it.copy(dockSlots = slots) }
                    }
                }
            }
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PhoneIconShape.entries.forEach { shape ->
                    ChoicePill(shape.label, config.iconShape == shape) {
                        onUpdate { it.copy(iconShape = shape) }
                    }
                }
            }
            ToggleRow("Compact Edge Margins", config.compactMargins) { v -> onUpdate { it.copy(compactMargins = v) } }
            ToggleRow("One-Hand Reachability Pull-Down", config.oneHandReachability) { v -> onUpdate { it.copy(oneHandReachability = v) } }
            ToggleRow("Themed Monochrome Icons", config.themedIcons) { v -> onUpdate { it.copy(themedIcons = v) } }
            ToggleRow("Home App Labels", config.showHomeLabels) { v -> onUpdate { it.copy(showHomeLabels = v) } }
            ToggleRow("Notification Dots", config.showNotificationDots) { v -> onUpdate { it.copy(showNotificationDots = v) } }
            ToggleRow("Hybrid AI Hotseat Dock", config.hybridHotseatEnabled) { v -> onUpdate { it.copy(hybridHotseatEnabled = v) } }

            SectionLabel("Gestures")
            Text(stringResource(R.string.phone_settings_swipe_down), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PhoneSwipeDownAction.entries.forEach { act ->
                    ChoicePill(act.label, config.swipeDownAction == act) {
                        onUpdate { it.copy(swipeDownAction = act) }
                    }
                }
            }
            Text("Gesture Sensitivity", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PhoneGestureSensitivity.entries.forEach { level ->
                    ChoicePill(level.label, config.gestureSensitivity == level) {
                        onUpdate { it.copy(gestureSensitivity = level) }
                    }
                }
            }
            Text(stringResource(R.string.phone_settings_double_tap), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PhoneDoubleTapAction.entries.forEach { act ->
                    ChoicePill(act.label, config.doubleTapAction == act) {
                        onUpdate { it.copy(doubleTapAction = act) }
                    }
                }
            }
            ToggleRow("Swipe Up on Icon / Folder", config.swipeOnIconEnabled) { v -> onUpdate { it.copy(swipeOnIconEnabled = v) } }
            ToggleRow("Drawer Category Chips", config.drawerCategoryChips) { v -> onUpdate { it.copy(drawerCategoryChips = v) } }
            ToggleRow("Auto-Open Keyboard in Drawer", config.drawerAutoKeyboard) { v -> onUpdate { it.copy(drawerAutoKeyboard = v) } }

            SectionLabel("Search Bar (QSB)")
            ToggleRow("Show Voice Button", config.qsbShowVoice) { v -> onUpdate { it.copy(qsbShowVoice = v) } }
            ToggleRow("Show QR / Lens Button", config.qsbShowLensQr) { v -> onUpdate { it.copy(qsbShowLensQr = v) } }
            ToggleRow("Show AI Button", config.qsbShowAi) { v -> onUpdate { it.copy(qsbShowAi = v) } }

            val ctx = LocalContext.current
            val ecoStore = remember(ctx) { de.faserf.common.EcosystemConfigStore.get(ctx) }
            val ecoCfg by ecoStore.state.collectAsState()
            val dw = ecoCfg.dynamicWallpaper
            SectionLabel("Dynamic Media & Lockscreen")
            ToggleRow("Media-Adaptive Wallpaper", dw.dynamicMediaWallpaperEnabled) { v ->
                ecoStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(dynamicMediaWallpaperEnabled = v)) }
            }
            ToggleRow("Auto-Update Lockscreen (FLAG_LOCK)", dw.dynamicMediaLockscreenEnabled) { v ->
                ecoStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(dynamicMediaLockscreenEnabled = v)) }
            }
            ToggleRow("Sync Monet Colors with Media", dw.dynamicMediaMonetSyncEnabled) { v ->
                ecoStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(dynamicMediaMonetSyncEnabled = v)) }
            }
            ToggleRow("Include HA Media Players", dw.dynamicMediaIncludeHaPlayers) { v ->
                ecoStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(dynamicMediaIncludeHaPlayers = v)) }
            }
            ToggleRow("Screensaver Auto-Dim (to ${dw.screensaverAutoDimMinPercent}%)", dw.screensaverAutoDimEnabled) { v ->
                ecoStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(screensaverAutoDimEnabled = v)) }
            }
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(20, 30, 40, 50).forEach { pct ->
                    ChoicePill("Min $pct%", dw.screensaverAutoDimMinPercent == pct) {
                        ecoStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(screensaverAutoDimMinPercent = pct)) }
                    }
                }
            }
            SectionLabel("Clock & Date Format")
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("24h" to "24h", "12h" to "12h", "system" to "System").forEach { (id, label) ->
                    ChoicePill(label, dw.timeFormatMode == id) {
                        ecoStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(timeFormatMode = id)) }
                    }
                }
            }
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "dd.MM.yyyy" to "DD.MM.YYYY",
                    "yyyy-MM-dd" to "YYYY-MM-DD",
                    "MM/dd/yyyy" to "MM/DD/YYYY",
                    "locale_long" to "Locale",
                ).forEach { (id, label) ->
                    ChoicePill(label, dw.dateFormatMode == id) {
                        ecoStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(dateFormatMode = id)) }
                    }
                }
            }
            TextButton(
                onClick = {
                    val intent = android.content.Intent(android.app.WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                        putExtra(
                            android.app.WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                            android.content.ComponentName(ctx, app.flick.tv.style.MediaAdaptiveLiveWallpaperService::class.java),
                        )
                    }
                    runCatching { ctx.startActivity(intent) }
                },
            ) { Text(stringResource(R.string.phone_settings_set_live_wallpaper)) }

            Text(
                "All gesture, QSB, Smart Home & system options live in Settings.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
            if (config.hiddenPackages.isNotEmpty()) {
                SectionLabel("Hidden Apps (${config.hiddenPackages.size})")
                val byPkg = buildPersonalPreferredMap(allApps)
                config.hiddenPackages.forEach { pkg ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(byPkg[pkg]?.name ?: pkg, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
                        TextButton(onClick = { onUpdate { it.copy(hiddenPackages = it.hiddenPackages - pkg) } }) { Text(stringResource(R.string.phone_settings_unhide)) }
                    }
                }
            }
            SectionLabel("Backup & Restore")
            app.flick.tv.backup.PhoneBackupRestoreCard()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneLockOptInSheet(
    onEnableAccessibility: () -> Unit,
    onUseAiInstead: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = scheme.surfaceContainerLow,
        contentColor = scheme.onSurface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.phone_lock_title), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = scheme.onSurface)
            Text(
                "Enables Home-Screen Swipe-Up-&-Hold Recent Apps and Double-Tap Screen Lock (keeping fingerprint/face unlock intact) via the SmartHome Launcher Accessibility Service.",
                color = scheme.onSurfaceVariant,
                fontSize = 13.5.sp,
            )
            Button(onClick = { onEnableAccessibility(); onDismiss() }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.phone_lock_open_accessibility))
            }
            TextButton(onClick = { onUseAiInstead(); onDismiss() }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.phone_lock_use_ai))
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, color = MaterialTheme.colorScheme.primary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun ChoicePill(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
