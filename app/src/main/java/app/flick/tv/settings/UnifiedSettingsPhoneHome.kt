// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import app.flick.tv.phone.PhoneBadgeStyle
import app.flick.tv.phone.PhoneClockStyle
import app.flick.tv.phone.PhoneDockStyle
import app.flick.tv.phone.PhoneDoubleTapAction
import app.flick.tv.phone.PhoneIconShape
import app.flick.tv.phone.PhoneIconSpacing
import app.flick.tv.phone.PhoneLauncherPrefsStore
import app.flick.tv.phone.PhoneSwipeDownAction
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsFormFactor
import de.faserf.settingsui.SettingsSection
import de.faserf.settingsui.SettingsTone

/**
 * Phone-only Pixel 11 Pro / Android 18 Beta "Home Screen & Gestures" settings category.
 */
internal fun buildPhoneHomeSection(
    context: Context,
    onMessage: (String) -> Unit,
    onOpenWallpaperAndStyle: () -> Unit = {},
): SettingsSection {
    val store = PhoneLauncherPrefsStore.get(context)
    val cfg = store.current
    val phoneOnly = setOf(SettingsFormFactor.PHONE)

    val hiddenEntries = if (cfg.hiddenPackages.isEmpty()) {
        listOf(
            SettingsEntry.StatusPill(
                id = "phone_hidden_empty",
                title = "Hidden Apps",
                summary = "No apps hidden from drawer",
                statusLabel = "0",
                tone = SettingsTone.SUCCESS,
                visibleOn = phoneOnly,
            ),
        )
    } else {
        cfg.hiddenPackages.sorted().map { pkg ->
            SettingsEntry.Action(
                id = "phone_unhide_$pkg",
                title = pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() },
                summary = "Tap to restore $pkg in app drawer",
                iconKey = "apps",
                iconTint = SettingsTone.AMBER,
                visibleOn = phoneOnly,
                onClick = {
                    store.update { it.copy(hiddenPackages = it.hiddenPackages - pkg) }
                    onMessage("Restored $pkg")
                },
            )
        }
    }

    return SettingsSection(
        id = "phone_home_gestures",
        title = "Home & Gestures",
        subtitle = "${cfg.gridColumns}×${cfg.gridRows} · ${cfg.iconShape.label} icons · ${if (cfg.themedIcons) "Themed" else "Color"}",
        iconKey = "home",
        iconTint = SettingsTone.PRIMARY,
        order = 0,
        keywords = listOf("home", "grid", "icons", "themed", "monochrome", "gesture", "swipe", "double tap", "qsb", "drawer", "hidden"),
        groups = listOf(
            SettingsCardGroup(
                id = "phone_grid_icons",
                title = "Grid & Adaptive Icons",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "phone_open_wallpaper_style",
                        title = "Wallpaper & style",
                        summary = "Material You colors, collections, clock style & live preview",
                        iconKey = "palette",
                        iconTint = SettingsTone.PURPLE,
                        visibleOn = phoneOnly,
                        onClick = onOpenWallpaperAndStyle,
                    ),
                    SettingsEntry.SingleChoice(
                        id = "phone_clock_style",
                        title = "Home Clock Style",
                        iconKey = "tune",
                        iconTint = SettingsTone.PRIMARY,
                        selectedId = cfg.clockStyle.name,
                        visibleOn = phoneOnly,
                        options = PhoneClockStyle.entries.map { SettingsChoiceOption(it.name, it.label) },
                        onSelect = { id ->
                            val st = PhoneClockStyle.entries.firstOrNull { it.name == id } ?: return@SingleChoice
                            store.update { it.copy(clockStyle = st) }
                        },
                    ),
                    SettingsEntry.Toggle(
                        id = "phone_auto_dpi_grid",
                        title = "Auto-Scale Grid to Display DPI",
                        summary = "Automatically adjusts rows & columns for phones and foldables",
                        checked = cfg.autoDpiGrid,
                        visibleOn = phoneOnly,
                        onCheckedChange = { v -> store.update { it.copy(autoDpiGrid = v) } },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "phone_grid_size",
                        title = "Home Screen Grid",
                        iconKey = "apps",
                        iconTint = SettingsTone.PRIMARY,
                        selectedId = "${cfg.gridColumns}x${cfg.gridRows}",
                        visibleOn = phoneOnly,
                        options = listOf(
                            SettingsChoiceOption("4x4", "4 × 4", "Spacious Pixel layout"),
                            SettingsChoiceOption("4x5", "4 × 5", "Balanced default"),
                            SettingsChoiceOption("5x5", "5 × 5", "High density"),
                            SettingsChoiceOption("5x6", "5 × 6", "Compact flagship"),
                            SettingsChoiceOption("6x7", "6 × 7", "Tablet / high-DPI"),
                            SettingsChoiceOption("7x8", "7 × 8", "Foldable dense"),
                            SettingsChoiceOption("8x10", "8 × 10", "Maximum density"),
                        ),
                        onSelect = { id ->
                            val parts = id.split('x')
                            val c = parts.getOrNull(0)?.toIntOrNull() ?: 4
                            val r = parts.getOrNull(1)?.toIntOrNull() ?: 5
                            store.update { it.copy(autoDpiGrid = false, gridColumns = c, gridRows = r) }
                        },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "phone_dock_slots",
                        title = "Dock Slots",
                        selectedId = cfg.dockSlots.toString(),
                        visibleOn = phoneOnly,
                        options = (4..7).map { SettingsChoiceOption(it.toString(), "$it icons") },
                        onSelect = { id ->
                            val slots = id.toIntOrNull() ?: 5
                            store.update { it.copy(dockSlots = slots) }
                        },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "phone_icon_scale",
                        title = "Icon Scale",
                        selectedId = ((cfg.iconScale * 100).toInt()).toString(),
                        visibleOn = phoneOnly,
                        options = listOf(
                            SettingsChoiceOption("80", "80%", "Compact"),
                            SettingsChoiceOption("90", "90%", "Small"),
                            SettingsChoiceOption("100", "100%", "Default"),
                            SettingsChoiceOption("110", "110%", "Large"),
                            SettingsChoiceOption("120", "120%", "Extra Large"),
                        ),
                        onSelect = { id ->
                            val pct = (id.toIntOrNull() ?: 100).coerceIn(75, 125)
                            store.update { it.copy(iconScale = pct / 100f) }
                        },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "phone_icon_spacing",
                        title = "Icon Spacing",
                        selectedId = cfg.iconSpacing.name,
                        visibleOn = phoneOnly,
                        options = PhoneIconSpacing.entries.map {
                            SettingsChoiceOption(it.name, it.label)
                        },
                        onSelect = { id ->
                            val spacing = PhoneIconSpacing.entries.firstOrNull { it.name == id } ?: return@SingleChoice
                            store.update { it.copy(iconSpacing = spacing) }
                        },
                    ),
                    SettingsEntry.Toggle(
                        id = "phone_compact_margins",
                        title = "Compact Edge Margins",
                        checked = cfg.compactMargins,
                        visibleOn = phoneOnly,
                        onCheckedChange = { v -> store.update { it.copy(compactMargins = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "phone_one_hand_reachability",
                        title = "One-Hand Pull-Down",
                        summary = "Swipe down on dock to bring top icons within thumb reach",
                        checked = cfg.oneHandReachability,
                        visibleOn = phoneOnly,
                        onCheckedChange = { v -> store.update { it.copy(oneHandReachability = v) } },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "phone_icon_shape",
                        title = "Icon Shape",
                        iconKey = "palette",
                        iconTint = SettingsTone.PURPLE,
                        selectedId = cfg.iconShape.name,
                        visibleOn = phoneOnly,
                        options = PhoneIconShape.entries.map {
                            SettingsChoiceOption(it.name, it.label)
                        },
                        onSelect = { id ->
                            val shape = PhoneIconShape.entries.firstOrNull { it.name == id } ?: return@SingleChoice
                            store.update { it.copy(iconShape = shape) }
                        },
                    ),
                    SettingsEntry.Toggle(
                        id = "phone_themed_monochrome",
                        title = "Themed Monochrome Icons",
                        summary = "Tint icons with Dynamic Color palette",
                        iconKey = "palette",
                        iconTint = SettingsTone.TEAL,
                        checked = cfg.themedIcons,
                        visibleOn = phoneOnly,
                        onCheckedChange = { v -> store.update { it.copy(themedIcons = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "phone_home_labels",
                        title = "Home App Labels",
                        summary = "Show app names underneath icons",
                        checked = cfg.showHomeLabels,
                        visibleOn = phoneOnly,
                        onCheckedChange = { v -> store.update { it.copy(showHomeLabels = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "phone_drawer_labels",
                        title = "Drawer App Labels",
                        summary = "Show app names inside the App Drawer",
                        checked = cfg.showDrawerLabels,
                        visibleOn = phoneOnly,
                        onCheckedChange = { v -> store.update { it.copy(showDrawerLabels = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "phone_notif_dots",
                        title = "Notification Dots",
                        summary = "Show live unread badges on icons",
                        checked = cfg.showNotificationDots,
                        visibleOn = phoneOnly,
                        onCheckedChange = { v -> store.update { it.copy(showNotificationDots = v) } },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "phone_dock_style",
                        title = "Dock Style",
                        selectedId = cfg.dockStyle.name,
                        visibleOn = phoneOnly,
                        options = PhoneDockStyle.entries.map { SettingsChoiceOption(it.name, it.label) },
                        onSelect = { id ->
                            val st = PhoneDockStyle.entries.firstOrNull { it.name == id } ?: return@SingleChoice
                            store.update { it.copy(dockStyle = st) }
                        },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "phone_badge_style",
                        title = "Notification Badge Style",
                        selectedId = cfg.badgeStyle.name,
                        visibleOn = phoneOnly,
                        options = PhoneBadgeStyle.entries.map { SettingsChoiceOption(it.name, it.label) },
                        onSelect = { id ->
                            val st = PhoneBadgeStyle.entries.firstOrNull { it.name == id } ?: return@SingleChoice
                            store.update { it.copy(badgeStyle = st) }
                        },
                    ),
                    SettingsEntry.Toggle(
                        id = "phone_lock_layout",
                        title = "Lock Home Layout",
                        summary = "Prevent accidental icon drags and removals",
                        checked = cfg.lockLayout,
                        visibleOn = phoneOnly,
                        onCheckedChange = { v -> store.update { it.copy(lockLayout = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "phone_hybrid_hotseat",
                        title = "Hybrid AI Hotseat Dock",
                        summary = "Fill open dock slots with smart suggestions",
                        checked = cfg.hybridHotseatEnabled,
                        visibleOn = phoneOnly,
                        onCheckedChange = { v -> store.update { it.copy(hybridHotseatEnabled = v) } },
                    ),
                ),
            ),
            SettingsCardGroup(
                id = "phone_gestures_group",
                title = "Gestures & Drawer",
                entries = listOf(
                    SettingsEntry.SingleChoice(
                        id = "phone_swipe_down",
                        title = "Swipe Down on Home",
                        selectedId = cfg.swipeDownAction.name,
                        visibleOn = phoneOnly,
                        options = PhoneSwipeDownAction.entries.map { SettingsChoiceOption(it.name, it.label) },
                        onSelect = { id ->
                            val act = PhoneSwipeDownAction.entries.firstOrNull { it.name == id } ?: return@SingleChoice
                            store.update { it.copy(swipeDownAction = act) }
                        },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "phone_double_tap",
                        title = "Double Tap on Home",
                        selectedId = cfg.doubleTapAction.name,
                        visibleOn = phoneOnly,
                        options = PhoneDoubleTapAction.entries.map { SettingsChoiceOption(it.name, it.label) },
                        onSelect = { id ->
                            val act = PhoneDoubleTapAction.entries.firstOrNull { it.name == id } ?: return@SingleChoice
                            store.update { it.copy(doubleTapAction = act) }
                        },
                    ),
                    SettingsEntry.Toggle(
                        id = "phone_swipe_icon",
                        title = "Swipe Up on Icon / Folder",
                        checked = cfg.swipeOnIconEnabled,
                        visibleOn = phoneOnly,
                        onCheckedChange = { v -> store.update { it.copy(swipeOnIconEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "phone_drawer_chips",
                        title = "Drawer Category Chips",
                        checked = cfg.drawerCategoryChips,
                        visibleOn = phoneOnly,
                        onCheckedChange = { v -> store.update { it.copy(drawerCategoryChips = v) } },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "phone_drawer_opacity",
                        title = "App Drawer Transparency",
                        summary = "Adjust frosted glass opacity for the All Apps drawer",
                        iconKey = "palette",
                        iconTint = SettingsTone.PRIMARY,
                        selectedId = ((cfg.drawerOpacity * 100).toInt()).toString(),
                        visibleOn = phoneOnly,
                        options = listOf(
                            SettingsChoiceOption("50", "50%", "Ultra-transparent glass"),
                            SettingsChoiceOption("65", "65%", "Light frost"),
                            SettingsChoiceOption("78", "78%", "Pixel frosted default"),
                            SettingsChoiceOption("88", "88%", "Rich tint"),
                            SettingsChoiceOption("100", "100%", "Solid"),
                        ),
                        onSelect = { id ->
                            val pct = (id.toIntOrNull() ?: 78).coerceIn(45, 100)
                            store.update { it.copy(drawerOpacity = pct / 100f) }
                        },
                    ),
                    SettingsEntry.Toggle(
                        id = "phone_drawer_alphabet_headers",
                        title = "A–Z Section Headers in Drawer",
                        summary = "Show letter dividers inside the app drawer grid (off by default like Pixel Launcher)",
                        checked = cfg.drawerAlphabetHeaders,
                        visibleOn = phoneOnly,
                        onCheckedChange = { v -> store.update { it.copy(drawerAlphabetHeaders = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "phone_drawer_keyboard",
                        title = "Auto-Open Keyboard in Drawer",
                        summary = "Start with keyboard & top search; hides to bottom thumb zone when dismissed",
                        checked = cfg.drawerAutoKeyboard,
                        visibleOn = phoneOnly,
                        onCheckedChange = { v -> store.update { it.copy(drawerAutoKeyboard = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "phone_live_search_google",
                        title = "Live Google Suggestions",
                        summary = "Show real-time Google autocomplete chips in Universal Search",
                        checked = cfg.liveSearchGoogle,
                        visibleOn = phoneOnly,
                        onCheckedChange = { v -> store.update { it.copy(liveSearchGoogle = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "phone_live_search_media",
                        title = "Live Jellyfin, Spotify & Music Search",
                        summary = "Search configured Jellyfin/Seerr library & jump straight to Spotify/Music",
                        checked = cfg.liveSearchMedia,
                        visibleOn = phoneOnly,
                        onCheckedChange = { v -> store.update { it.copy(liveSearchMedia = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "phone_live_search_store",
                        title = "Live Aurora / App Store Search",
                        summary = "Show installable F-Droid & Aurora/Play Store matches inside Universal Search",
                        checked = cfg.liveSearchStore,
                        visibleOn = phoneOnly,
                        onCheckedChange = { v -> store.update { it.copy(liveSearchStore = v) } },
                    ),
                ),
            ),
            SettingsCardGroup(
                id = "phone_qsb_group",
                title = "Search Bar (QSB)",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "phone_open_wallpaper_style",
                        title = "Wallpaper & style",
                        summary = "Material You colors, collections, clock style & live preview",
                        iconKey = "palette",
                        iconTint = SettingsTone.PURPLE,
                        visibleOn = phoneOnly,
                        onClick = onOpenWallpaperAndStyle,
                    ),
                    SettingsEntry.SingleChoice(
                        id = "phone_clock_style",
                        title = "Home Clock Style",
                        iconKey = "tune",
                        iconTint = SettingsTone.PRIMARY,
                        selectedId = cfg.clockStyle.name,
                        visibleOn = phoneOnly,
                        options = PhoneClockStyle.entries.map { SettingsChoiceOption(it.name, it.label) },
                        onSelect = { id ->
                            val st = PhoneClockStyle.entries.firstOrNull { it.name == id } ?: return@SingleChoice
                            store.update { it.copy(clockStyle = st) }
                        },
                    ),
                    SettingsEntry.Toggle("phone_qsb_voice", "Voice Button", checked = cfg.qsbShowVoice, visibleOn = phoneOnly) { v -> store.update { it.copy(qsbShowVoice = v) } },
                    SettingsEntry.Toggle("phone_qsb_lens", "QR / Lens Button", checked = cfg.qsbShowLensQr, visibleOn = phoneOnly) { v -> store.update { it.copy(qsbShowLensQr = v) } },
                    SettingsEntry.Toggle("phone_qsb_ai", "AI Assistant Button", checked = cfg.qsbShowAi, visibleOn = phoneOnly) { v -> store.update { it.copy(qsbShowAi = v) } },
                ),
            ),
            SettingsCardGroup(id = "phone_hidden_apps", title = "Hidden Apps", entries = hiddenEntries),
        ),
    )
}
