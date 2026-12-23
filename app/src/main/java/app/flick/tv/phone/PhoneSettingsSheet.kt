// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import app.flick.tv.R
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.apps.AppEntry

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
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0F172A),
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.phone_settings_title), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                TextButton(onClick = { onDismiss(); onOpenFullSettings() }) { Text(stringResource(R.string.phone_settings_all)) }
            }

            SectionLabel("Grid & Adaptive Icons")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(4 to 4, 4 to 5, 5 to 5, 5 to 6).forEach { (c, r) ->
                    ChoicePill("${c}×${r}", config.gridColumns == c && config.gridRows == r) {
                        onUpdate { it.copy(gridColumns = c, gridRows = r) }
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
            ToggleRow("Themed Monochrome Icons", config.themedIcons) { v -> onUpdate { it.copy(themedIcons = v) } }
            ToggleRow("Home App Labels", config.showHomeLabels) { v -> onUpdate { it.copy(showHomeLabels = v) } }
            ToggleRow("Notification Dots", config.showNotificationDots) { v -> onUpdate { it.copy(showNotificationDots = v) } }
            ToggleRow("Hybrid AI Hotseat Dock", config.hybridHotseatEnabled) { v -> onUpdate { it.copy(hybridHotseatEnabled = v) } }

            SectionLabel("Gestures")
            Text(stringResource(R.string.phone_settings_swipe_down), color = Color(0xFF94A3B8), fontSize = 12.sp)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PhoneSwipeDownAction.entries.forEach { act ->
                    ChoicePill(act.label, config.swipeDownAction == act) {
                        onUpdate { it.copy(swipeDownAction = act) }
                    }
                }
            }
            Text(stringResource(R.string.phone_settings_double_tap), color = Color(0xFF94A3B8), fontSize = 12.sp)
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

            if (config.hiddenPackages.isNotEmpty()) {
                SectionLabel("Hidden Apps (${config.hiddenPackages.size})")
                val byPkg = allApps.associateBy { it.packageName }
                config.hiddenPackages.forEach { pkg ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF1E293B)).padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(byPkg[pkg]?.name ?: pkg, color = Color.White, fontSize = 13.sp)
                        TextButton(onClick = { onUpdate { it.copy(hiddenPackages = it.hiddenPackages - pkg) } }) { Text(stringResource(R.string.phone_settings_unhide)) }
                    }
                }
            }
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
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0F172A),
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.phone_lock_title), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            Text(
                "Enables Home-Screen Swipe-Up-&-Hold Recent Apps and Double-Tap Screen Lock (keeping fingerprint/face unlock intact) via the SmartHome Launcher Accessibility Service.",
                color = Color(0xFFCBD5E1),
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
        color = if (selected) MaterialTheme.colorScheme.onPrimary else Color(0xFFE2E8F0),
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary else Color(0xFF1E293B))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF1E293B)).padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = Color.White, fontSize = 13.5.sp)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
