// SPDX-License-Identifier: MIT
package app.flick.tv.style

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import app.flick.tv.phone.InstalledIconPack
import app.flick.tv.phone.PhoneBadgeStyle
import app.flick.tv.phone.PhoneDockStyle
import app.flick.tv.phone.PhoneIconCache
import app.flick.tv.phone.PhoneIconPackManager
import app.flick.tv.phone.PhoneLauncherConfig
import app.flick.tv.phone.PhoneLauncherPrefsStore

/**
 * Lawnchair-grade Phone personalization card embedded in [WallpaperAndStyleScreen]:
 * Dock style (Pixel Clear / Frosted Glass / Pill Outline), Badge style, Drawer opacity & grid,
 * Lock Home Layout, and Third-Party Android Icon Pack picker.
 */
@Composable
internal fun LawnchairStyleSection(
    phoneCfg: PhoneLauncherConfig,
    phonePrefsStore: PhoneLauncherPrefsStore,
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val installedPacks = remember(context) {
        listOf(InstalledIconPack("", "System Default")) + PhoneIconPackManager.listInstalledIconPacks(context)
    }

    StyleSectionCard("Dock, Drawer & Icon Packs") {
        Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_dock_style), color = scheme.onSurfaceVariant, fontSize = 12.sp)
        StylePillRow(
            items = PhoneDockStyle.entries,
            selected = phoneCfg.dockStyle,
            labelOf = { it.label },
            onSelect = { style -> phonePrefsStore.update { it.copy(dockStyle = style) } },
        )

        Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_badge_style), color = scheme.onSurfaceVariant, fontSize = 12.sp)
        StylePillRow(
            items = PhoneBadgeStyle.entries,
            selected = phoneCfg.badgeStyle,
            labelOf = { it.label },
            onSelect = { style -> phonePrefsStore.update { it.copy(badgeStyle = style) } },
        )

        StyleSliderRow(
            label = "App Drawer Opacity",
            valueText = "${(phoneCfg.drawerOpacity * 100).toInt()}%",
            value = phoneCfg.drawerOpacity,
            valueRange = 0.65f..1.0f,
            onValueChange = { v -> phonePrefsStore.update { it.copy(drawerOpacity = v) } },
        )

        Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_drawer_columns), color = scheme.onSurfaceVariant, fontSize = 12.sp)
        StylePillRow(
            items = listOf(3, 4, 5, 6),
            selected = phoneCfg.drawerColumns,
            labelOf = { "$it cols" },
            onSelect = { cols -> phonePrefsStore.update { it.copy(drawerColumns = cols) } },
        )

        Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_icon_pack), color = scheme.onSurfaceVariant, fontSize = 12.sp)
        StylePillRow(
            items = installedPacks,
            selected = installedPacks.firstOrNull { it.packageName == phoneCfg.iconPackPackage } ?: installedPacks.first(),
            labelOf = { it.label },
            onSelect = { pack ->
                PhoneIconCache.clear()
                phonePrefsStore.update { it.copy(iconPackPackage = pack.packageName) }
            },
        )

        StyleToggleRow(
            title = "Auto-Open Keyboard in Drawer",
            subtitle = "Open keyboard immediately for instant search when opening the App Drawer (opt-out)",
            checked = phoneCfg.drawerAutoKeyboard,
            onCheckedChange = { v -> phonePrefsStore.update { it.copy(drawerAutoKeyboard = v) } },
        )
        StyleToggleRow(
            title = "Live Google Suggestions",
            checked = phoneCfg.liveSearchGoogle,
            onCheckedChange = { v -> phonePrefsStore.update { it.copy(liveSearchGoogle = v) } },
        )
        StyleToggleRow(
            title = "Live Jellyfin & Spotify Search",
            checked = phoneCfg.liveSearchMedia,
            onCheckedChange = { v -> phonePrefsStore.update { it.copy(liveSearchMedia = v) } },
        )
        StyleToggleRow(
            title = "Live Aurora / App Store Search",
            checked = phoneCfg.liveSearchStore,
            onCheckedChange = { v -> phonePrefsStore.update { it.copy(liveSearchStore = v) } },
        )
        StyleToggleRow(
            title = "Lock Home Layout",
            subtitle = "Prevent accidental icon drags and removals",
            checked = phoneCfg.lockLayout,
            onCheckedChange = { locked -> phonePrefsStore.update { it.copy(lockLayout = locked) } },
        )
    }
}
