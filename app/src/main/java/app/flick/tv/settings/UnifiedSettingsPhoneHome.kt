// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import app.flick.tv.phone.PhoneDoubleTapAction
import app.flick.tv.phone.PhoneIconShape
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
                            SettingsChoiceOption("5x6", "5 × 6", "Maximum apps"),
                        ),
                        onSelect = { id ->
                            val parts = id.split('x')
                            val c = parts.getOrNull(0)?.toIntOrNull() ?: 4
                            val r = parts.getOrNull(1)?.toIntOrNull() ?: 5
                            store.update { it.copy(gridColumns = c, gridRows = r) }
                        },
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
                        id = "phone_notif_dots",
                        title = "Notification Dots",
                        summary = "Show live unread badges on icons",
                        checked = cfg.showNotificationDots,
                        visibleOn = phoneOnly,
                        onCheckedChange = { v -> store.update { it.copy(showNotificationDots = v) } },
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
                    SettingsEntry.Toggle(
                        id = "phone_drawer_keyboard",
                        title = "Auto-Open Keyboard in Drawer",
                        checked = cfg.drawerAutoKeyboard,
                        visibleOn = phoneOnly,
                        onCheckedChange = { v -> store.update { it.copy(drawerAutoKeyboard = v) } },
                    ),
                ),
            ),
            SettingsCardGroup(
                id = "phone_qsb_group",
                title = "Search Bar (QSB)",
                entries = listOf(
                    SettingsEntry.Toggle("phone_qsb_voice", "Voice Button", checked = cfg.qsbShowVoice, visibleOn = phoneOnly) { v -> store.update { it.copy(qsbShowVoice = v) } },
                    SettingsEntry.Toggle("phone_qsb_lens", "QR / Lens Button", checked = cfg.qsbShowLensQr, visibleOn = phoneOnly) { v -> store.update { it.copy(qsbShowLensQr = v) } },
                    SettingsEntry.Toggle("phone_qsb_ai", "AI Assistant Button", checked = cfg.qsbShowAi, visibleOn = phoneOnly) { v -> store.update { it.copy(qsbShowAi = v) } },
                ),
            ),
            SettingsCardGroup(id = "phone_hidden_apps", title = "Hidden Apps", entries = hiddenEntries),
        ),
    )
}
