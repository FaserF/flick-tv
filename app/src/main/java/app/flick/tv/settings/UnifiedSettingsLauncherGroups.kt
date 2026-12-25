// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FlickApplication
import app.flick.tv.phone.PhoneBadgeStyle
import app.flick.tv.phone.PhoneDockStyle
import app.flick.tv.phone.PhoneFolderStyle
import app.flick.tv.phone.PhoneIconShape
import app.flick.tv.phone.PhoneIconSpacing
import app.flick.tv.phone.PhoneLauncherConfig
import app.flick.tv.phone.PhoneLauncherPrefsStore
import app.flick.tv.phone.PhoneQsbAiTarget
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsFormFactor
import de.faserf.settingsui.SettingsTone

/** Shared action entry opening the Web Apps (PWA) manager. */
internal fun buildPwaManagerEntry(
    onOpenPwaManager: () -> Unit,
    visibleOn: Set<SettingsFormFactor> = SettingsEntry.ALL_FORM_FACTORS,
): SettingsEntry.Action = SettingsEntry.Action(
    id = "open_pwa_manager",
    title = "Web Apps (PWA)",
    summary = "Install any URL as a native launcher app with notifications & media controls",
    iconKey = "apps",
    iconTint = SettingsTone.TEAL,
    visibleOn = visibleOn,
    keywords = listOf("pwa", "web app", "url", "website", "shortcut", "install"),
    onClick = onOpenPwaManager,
)

/** Shared Lawnchair/Projectivy-style Default Launcher & Update Protection group (Phone & TV). */
internal fun buildDefaultLauncherGuardGroup(
    context: Context,
    visibleOn: Set<SettingsFormFactor> = SettingsEntry.ALL_FORM_FACTORS,
): SettingsCardGroup {
    val isDefault = app.flick.tv.AliasIconManager.isDefaultHomeLauncher(context)
    val a11yActive = de.faserf.hamqtt.LauncherAccessibilityService.instance != null
    val overrideEnabled = de.faserf.hamqtt.LauncherAccessibilityService.isOverrideStockLauncherEnabled(context)
    return SettingsCardGroup(
        id = "default_launcher_guard",
        title = "Default Launcher & Update Protection",
        entries = listOf(
            SettingsEntry.Action(
                id = "set_default_home_launcher",
                title = "Set as Default Home Launcher",
                summary = if (isDefault) "Active — Smart Home Launcher handles the Home button" else "Tap to make Smart Home Launcher your default Home app",
                iconKey = "home",
                iconTint = if (isDefault) SettingsTone.SUCCESS else SettingsTone.AMBER,
                visibleOn = visibleOn,
                keywords = listOf("default", "home", "launcher", "role", "projectivy", "lawnchair"),
                onClick = {
                    val intent = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        context.getSystemService(android.app.role.RoleManager::class.java)
                            ?.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME)
                    } else {
                        null
                    } ?: android.content.Intent(android.provider.Settings.ACTION_HOME_SETTINGS)
                    runCatching { context.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure {
                            runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_HOME_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }
                },
            ),
            SettingsEntry.Toggle(
                id = "override_stock_launcher",
                title = "Auto-Override Stock Launcher",
                summary = "Redirect stock Pixel / Android TV launcher back automatically after updates (use System Launcher app to bypass)",
                checked = overrideEnabled,
                visibleOn = visibleOn,
                onCheckedChange = { v -> de.faserf.hamqtt.LauncherAccessibilityService.setOverrideStockLauncherEnabled(context, v) },
            ),
            SettingsEntry.Action(
                id = "default_home_accessibility_guard",
                title = if (a11yActive) "Update Guard Service: Active" else "Enable Update Guard Service",
                summary = if (a11yActive) "Accessibility Service keeps Smart Home Launcher as Home even after updates" else "Tap to enable Accessibility Service for automatic stock launcher override",
                iconKey = "security",
                iconTint = if (a11yActive) SettingsTone.SUCCESS else SettingsTone.AMBER,
                visibleOn = visibleOn,
                keywords = listOf("accessibility", "override", "guard", "update", "home"),
                onClick = {
                    runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                },
            ),
        ),
    )
}

/** Shared action entry opening the HA Ingress & Integration App Builder on Phone & TV. */
internal fun buildHaAppBuilderEntry(
    context: Context,
    visibleOn: Set<SettingsFormFactor> = SettingsEntry.ALL_FORM_FACTORS,
): SettingsEntry.Action = SettingsEntry.Action(
    id = "open_ha_app_builder",
    title = "HA Ingress & Integration Apps",
    summary = "Auto-discover & build native apps for Finance Hub, Antigravity, Drillisch & custom Ingress add-ons",
    iconKey = "home",
    iconTint = SettingsTone.PRIMARY,
    visibleOn = visibleOn,
    keywords = listOf("ingress", "ha", "finance hub", "antigravity", "drillisch", "wikijs", "paperless", "komodo", "omniroute", "panel"),
    onClick = {
        (context.applicationContext as? FlickApplication)
            ?.ecosystem?.openOverlay(EcosystemOverlay.HaAppBuilder)
    },
)

/** Shared action entry opening the Notification Blocker overlay. */
internal fun buildNotificationBlockerEntry(
    context: Context,
    visibleOn: Set<SettingsFormFactor> = SettingsEntry.ALL_FORM_FACTORS,
): SettingsEntry.Action = SettingsEntry.Action(
    id = "open_notification_blocker",
    title = "Notification Blocker",
    summary = "Permanently hide ongoing or locked notifications with custom rules",
    iconKey = "security",
    iconTint = SettingsTone.PRIMARY,
    visibleOn = visibleOn,
    keywords = listOf("notification", "blocker", "hide", "ongoing", "mute"),
    onClick = {
        (context.applicationContext as? FlickApplication)
            ?.ecosystem?.openOverlay(EcosystemOverlay.NotificationBlocker)
    },
)

/** Shared action entry opening the Private DNS & Quick Toggles overlay. */
internal fun buildPrivateDnsEntry(
    context: Context,
    visibleOn: Set<SettingsFormFactor> = SettingsEntry.ALL_FORM_FACTORS,
): SettingsEntry.Action = SettingsEntry.Action(
    id = "open_private_dns_settings",
    title = "Private DNS & Quick Toggles",
    summary = "Configure Off/On/Auto quick tile behavior and DoT providers",
    iconKey = "security",
    iconTint = SettingsTone.TEAL,
    visibleOn = visibleOn,
    keywords = listOf("dns", "private dns", "dot", "quick tile", "adblock"),
    onClick = {
        (context.applicationContext as? FlickApplication)
            ?.ecosystem?.openOverlay(EcosystemOverlay.PrivateDns)
    },
)

internal fun buildLauncherHomeGridGroups(
    store: PhoneLauncherPrefsStore,
    cfg: PhoneLauncherConfig,
    phoneOnly: Set<SettingsFormFactor>,
    configStore: de.faserf.common.EcosystemConfigStore? = null,
): List<SettingsCardGroup> = listOf(
    SettingsCardGroup(
        id = "phone_grid_dock",
        title = "Grid & Dock",
        entries = listOf(
            SettingsEntry.Toggle(
                id = "phone_auto_dpi_grid", title = "Auto-Scale Grid to Display DPI",
                summary = "Automatically adjusts rows & columns for phones and foldables",
                checked = cfg.autoDpiGrid, visibleOn = phoneOnly,
                onCheckedChange = { v -> store.update { it.copy(autoDpiGrid = v) } },
            ),
            SettingsEntry.SingleChoice(
                id = "phone_grid_size", title = "Home Screen Grid", iconKey = "apps",
                iconTint = SettingsTone.PRIMARY, selectedId = "${cfg.gridColumns}x${cfg.gridRows}",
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
                    val p = id.split('x')
                    store.update { it.copy(autoDpiGrid = false, gridColumns = p.getOrNull(0)?.toIntOrNull() ?: 4, gridRows = p.getOrNull(1)?.toIntOrNull() ?: 5) }
                },
            ),
            SettingsEntry.SingleChoice(
                id = "phone_dock_slots", title = "Dock Slots", selectedId = cfg.dockSlots.toString(),
                visibleOn = phoneOnly, options = (4..7).map { SettingsChoiceOption(it.toString(), "$it icons") },
                onSelect = { id -> store.update { it.copy(dockSlots = id.toIntOrNull() ?: 5) } },
            ),
            SettingsEntry.SingleChoice(
                id = "phone_dock_style", title = "Dock Style", selectedId = cfg.dockStyle.name,
                visibleOn = phoneOnly, options = PhoneDockStyle.entries.map { SettingsChoiceOption(it.name, it.label) },
                onSelect = { id -> PhoneDockStyle.entries.firstOrNull { it.name == id }?.let { st -> store.update { it.copy(dockStyle = st) } } },
            ),
            SettingsEntry.Toggle(
                id = "phone_hybrid_hotseat", title = "Hybrid AI Hotseat Dock",
                summary = "Fill open dock slots with smart suggestions",
                checked = cfg.hybridHotseatEnabled, visibleOn = phoneOnly,
                onCheckedChange = { v -> store.update { it.copy(hybridHotseatEnabled = v) } },
            ),
            SettingsEntry.SingleChoice(
                id = "phone_dock_suggested_count", title = "Dock Suggested Apps",
                summary = "Reserve rightmost dock slots for AI suggestions (0–All)",
                iconKey = "tune", iconTint = SettingsTone.PRIMARY,
                selectedId = cfg.dockSuggestedCount.toString(), visibleOn = phoneOnly,
                options = listOf(
                    SettingsChoiceOption("0", "Off (0)", "Pinned dock apps only"),
                    SettingsChoiceOption("1", "1 suggestion"),
                    SettingsChoiceOption("2", "2 suggestions", "Pixel default"),
                    SettingsChoiceOption("3", "3 suggestions"),
                    SettingsChoiceOption("4", "4 suggestions"),
                    SettingsChoiceOption("-1", "All dock slots", "Fully dynamic AI dock"),
                ),
                onSelect = { id -> store.update { it.copy(dockSuggestedCount = id.toIntOrNull() ?: 2) } },
            ),
            SettingsEntry.Toggle(
                id = "phone_pixel_on_device_ai", title = "On-Device Pixel AI & Context",
                summary = "Fuse Pixel AICore, AppPredictionManager, time, audio & habits",
                checked = cfg.pixelOnDeviceAiEnabled, visibleOn = phoneOnly,
                onCheckedChange = { v -> store.update { it.copy(pixelOnDeviceAiEnabled = v) } },
            ),
            SettingsEntry.Toggle(
                id = "phone_lock_layout", title = "Lock Home Layout",
                summary = "Prevent accidental icon drags and removals",
                checked = cfg.lockLayout, visibleOn = phoneOnly,
                onCheckedChange = { v -> store.update { it.copy(lockLayout = v) } },
            ),
            SettingsEntry.Toggle(
                id = "phone_compact_margins", title = "Compact Edge Margins",
                checked = cfg.compactMargins, visibleOn = phoneOnly,
                onCheckedChange = { v -> store.update { it.copy(compactMargins = v) } },
            ),
            SettingsEntry.Toggle(
                id = "phone_one_hand_reachability", title = "One-Hand Pull-Down",
                summary = "Swipe down on dock to bring top icons within thumb reach",
                checked = cfg.oneHandReachability, visibleOn = phoneOnly,
                onCheckedChange = { v -> store.update { it.copy(oneHandReachability = v) } },
            ),
        ),
    ),
    SettingsCardGroup(
        id = "phone_folders",
        title = "Folders",
        entries = listOf(
            SettingsEntry.SingleChoice(
                id = "phone_folder_style", title = "Folder Style",
                summary = "Background surface style for expanded home folders",
                iconKey = "palette", iconTint = SettingsTone.PRIMARY,
                selectedId = cfg.folderStyle.name, visibleOn = phoneOnly,
                keywords = listOf("folder", "style", "glass", "monet", "clear"),
                options = PhoneFolderStyle.entries.map { SettingsChoiceOption(it.name, it.label) },
                onSelect = { id ->
                    PhoneFolderStyle.entries.firstOrNull { it.name == id }?.let { st ->
                        store.update { it.copy(folderStyle = st) }
                    }
                },
            ),
            SettingsEntry.SingleChoice(
                id = "phone_folder_grid", title = "Folder Grid",
                summary = "Icon columns shown inside expanded folders",
                iconKey = "apps", iconTint = SettingsTone.TEAL,
                selectedId = cfg.folderColumns.coerceIn(3, 4).toString(), visibleOn = phoneOnly,
                keywords = listOf("folder", "grid", "columns", "3x3", "4x4"),
                options = listOf(
                    SettingsChoiceOption("3", "3 × 3", "Balanced Pixel default"),
                    SettingsChoiceOption("4", "4 × 4", "Compact dense grid"),
                ),
                onSelect = { id ->
                    store.update { it.copy(folderColumns = (id.toIntOrNull() ?: 3).coerceIn(3, 4)) }
                },
            ),
            SettingsEntry.Toggle(
                id = "phone_folder_auto_close", title = "Auto-Close Folder on Launch",
                summary = "Automatically collapse the folder after tapping an app inside",
                checked = cfg.folderAutoClose, visibleOn = phoneOnly,
                keywords = listOf("folder", "auto close", "collapse", "launch"),
                onCheckedChange = { v -> store.update { it.copy(folderAutoClose = v) } },
            ),
        ),
    ),
    SettingsCardGroup(
        id = "phone_icons_labels",
        title = "Icons, Labels & Badges",
        entries = listOf(
            SettingsEntry.SingleChoice(
                id = "phone_icon_shape", title = "Icon Shape", iconKey = "palette",
                iconTint = SettingsTone.PURPLE, selectedId = cfg.iconShape.name, visibleOn = phoneOnly,
                options = PhoneIconShape.entries.map { SettingsChoiceOption(it.name, it.label) },
                onSelect = { id -> PhoneIconShape.entries.firstOrNull { it.name == id }?.let { sh -> store.update { it.copy(iconShape = sh) } } },
            ),
            SettingsEntry.SingleChoice(
                id = "phone_icon_scale", title = "Icon Scale",
                selectedId = ((cfg.iconScale * 100).toInt()).toString(), visibleOn = phoneOnly,
                options = listOf(
                    SettingsChoiceOption("80", "80%", "Compact"),
                    SettingsChoiceOption("90", "90%", "Small"),
                    SettingsChoiceOption("100", "100%", "Default"),
                    SettingsChoiceOption("110", "110%", "Large"),
                    SettingsChoiceOption("120", "120%", "Extra Large"),
                ),
                onSelect = { id -> store.update { it.copy(iconScale = (id.toIntOrNull() ?: 100).coerceIn(75, 125) / 100f) } },
            ),
            SettingsEntry.SingleChoice(
                id = "phone_icon_spacing", title = "Icon Spacing", selectedId = cfg.iconSpacing.name,
                visibleOn = phoneOnly, options = PhoneIconSpacing.entries.map { SettingsChoiceOption(it.name, it.label) },
                onSelect = { id -> PhoneIconSpacing.entries.firstOrNull { it.name == id }?.let { sp -> store.update { it.copy(iconSpacing = sp) } } },
            ),
            SettingsEntry.Toggle(
                id = "phone_themed_monochrome", title = "Themed Monochrome Icons",
                summary = "Tint icons with Dynamic Color palette", iconKey = "palette",
                iconTint = SettingsTone.TEAL, checked = cfg.themedIcons, visibleOn = phoneOnly,
                onCheckedChange = { v ->
                    store.update { it.copy(themedIcons = v) }
                    configStore?.update { it.copy(phoneThemedIcons = v) }
                },
            ),
            SettingsEntry.Toggle(
                id = "phone_live_clock_icon", title = "Live Clock Icon",
                summary = "Show moving real-time hands on the Clock app icon", iconKey = "tune",
                iconTint = SettingsTone.PRIMARY, checked = cfg.liveClockIconEnabled, visibleOn = phoneOnly,
                onCheckedChange = { v -> store.update { it.copy(liveClockIconEnabled = v) } },
            ),
            SettingsEntry.Toggle(
                id = "phone_home_labels", title = "Home App Labels",
                summary = "Show app names underneath icons",
                checked = cfg.showHomeLabels, visibleOn = phoneOnly,
                onCheckedChange = { v -> store.update { it.copy(showHomeLabels = v) } },
            ),
            SettingsEntry.Toggle(
                id = "phone_drawer_labels", title = "Drawer App Labels",
                summary = "Show app names inside the App Drawer",
                checked = cfg.showDrawerLabels, visibleOn = phoneOnly,
                onCheckedChange = { v -> store.update { it.copy(showDrawerLabels = v) } },
            ),
            SettingsEntry.Toggle(
                id = "phone_notif_dots", title = "Notification Dots",
                summary = "Show live unread badges on icons",
                checked = cfg.showNotificationDots, visibleOn = phoneOnly,
                onCheckedChange = { v -> store.update { it.copy(showNotificationDots = v) } },
            ),
            SettingsEntry.SingleChoice(
                id = "phone_badge_style", title = "Notification Badge Style",
                selectedId = cfg.badgeStyle.name, visibleOn = phoneOnly,
                options = PhoneBadgeStyle.entries.map { SettingsChoiceOption(it.name, it.label) },
                onSelect = { id -> PhoneBadgeStyle.entries.firstOrNull { it.name == id }?.let { st -> store.update { it.copy(badgeStyle = st) } } },
            ),
        ),
    ),
)

internal fun buildLauncherDrawerSearchGroups(
    store: PhoneLauncherPrefsStore,
    cfg: PhoneLauncherConfig,
    phoneOnly: Set<SettingsFormFactor>,
    onMessage: (String) -> Unit,
): List<SettingsCardGroup> {
    val hiddenEntries = if (cfg.hiddenPackages.isEmpty()) {
        listOf(
            SettingsEntry.StatusPill(
                id = "phone_hidden_empty", title = "Hidden Apps Status",
                summary = "No apps hidden from drawer", statusLabel = "0",
                tone = SettingsTone.SUCCESS, visibleOn = phoneOnly,
            ),
        )
    } else {
        cfg.hiddenPackages.sorted().map { pkg ->
            SettingsEntry.Action(
                id = "phone_unhide_$pkg",
                title = pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() },
                summary = "Tap to restore $pkg in app drawer", iconKey = "apps",
                iconTint = SettingsTone.AMBER, visibleOn = phoneOnly,
                onClick = {
                    store.update { it.copy(hiddenPackages = it.hiddenPackages - pkg) }
                    onMessage("Restored $pkg")
                },
            )
        }
    }
    return listOf(
        SettingsCardGroup(
            id = "phone_drawer_group",
            title = "App Drawer",
            entries = listOf(
                SettingsEntry.SingleChoice(
                    id = "phone_drawer_opacity", title = "App Drawer Transparency",
                    summary = "Adjust frosted glass opacity for the All Apps drawer",
                    iconKey = "palette", iconTint = SettingsTone.PRIMARY,
                    selectedId = ((cfg.drawerOpacity * 100).toInt()).toString(), visibleOn = phoneOnly,
                    options = listOf(
                        SettingsChoiceOption("50", "50%", "Ultra-transparent glass"),
                        SettingsChoiceOption("65", "65%", "Light frost"),
                        SettingsChoiceOption("78", "78%", "Pixel frosted default"),
                        SettingsChoiceOption("88", "88%", "Rich tint"),
                        SettingsChoiceOption("100", "100%", "Solid"),
                    ),
                    onSelect = { id -> store.update { it.copy(drawerOpacity = (id.toIntOrNull() ?: 78).coerceIn(45, 100) / 100f) } },
                ),
                SettingsEntry.Toggle(
                    id = "phone_drawer_chips", title = "Drawer Category Chips",
                    checked = cfg.drawerCategoryChips, visibleOn = phoneOnly,
                    onCheckedChange = { v -> store.update { it.copy(drawerCategoryChips = v) } },
                ),
                SettingsEntry.Toggle(
                    id = "phone_drawer_alphabet_headers", title = "A–Z Section Headers in Drawer",
                    summary = "Show letter dividers inside the app drawer grid (off by default like Pixel Launcher)",
                    checked = cfg.drawerAlphabetHeaders, visibleOn = phoneOnly,
                    onCheckedChange = { v -> store.update { it.copy(drawerAlphabetHeaders = v) } },
                ),
                SettingsEntry.Toggle(
                    id = "phone_drawer_keyboard", title = "Auto-Open Keyboard in Drawer",
                    summary = "Start with keyboard & top search; hides to bottom thumb zone when dismissed",
                    checked = cfg.drawerAutoKeyboard, visibleOn = phoneOnly,
                    onCheckedChange = { v -> store.update { it.copy(drawerAutoKeyboard = v) } },
                ),
                SettingsEntry.Toggle(
                    id = "phone_drawer_ai_categorization", title = "AI Drawer Categorization",
                    summary = "Automatically group apps into smart categories inside the drawer",
                    checked = cfg.drawerAiCategorization, visibleOn = phoneOnly,
                    onCheckedChange = { v -> store.update { it.copy(drawerAiCategorization = v) } },
                ),
                SettingsEntry.Toggle(
                    id = "phone_hidden_apps_auth", title = "Require Auth for Hidden Apps",
                    summary = "Protect hidden apps & Private Space with biometric/PIN unlock",
                    iconKey = "security", iconTint = SettingsTone.AMBER,
                    checked = cfg.hiddenAppsAuthRequired, visibleOn = phoneOnly,
                    onCheckedChange = { v -> store.update { it.copy(hiddenAppsAuthRequired = v) } },
                ),
            ),
        ),
        SettingsCardGroup(
            id = "phone_universal_search_group",
            title = "Universal Search & QSB",
            entries = listOf(
                SettingsEntry.Toggle(
                    id = "phone_live_search_google", title = "Live Google Suggestions",
                    summary = "Show real-time Google autocomplete chips in Universal Search",
                    checked = cfg.liveSearchGoogle, visibleOn = phoneOnly,
                    onCheckedChange = { v -> store.update { it.copy(liveSearchGoogle = v) } },
                ),
                SettingsEntry.Toggle(
                    id = "phone_live_search_media", title = "Live Jellyfin, Spotify & Music Search",
                    summary = "Search configured Jellyfin/Seerr library & jump straight to Spotify/Music",
                    checked = cfg.liveSearchMedia, visibleOn = phoneOnly,
                    onCheckedChange = { v -> store.update { it.copy(liveSearchMedia = v) } },
                ),
                SettingsEntry.Toggle(
                    id = "phone_live_search_store", title = "Live Aurora / App Store Search",
                    summary = "Show installable F-Droid & Aurora/Play Store matches inside Universal Search",
                    checked = cfg.liveSearchStore, visibleOn = phoneOnly,
                    onCheckedChange = { v -> store.update { it.copy(liveSearchStore = v) } },
                ),
                SettingsEntry.SingleChoice(
                    id = "phone_qsb_ai_target", title = "QSB AI Button Target",
                    summary = "Choose what the Search Bar AI shortcut opens",
                    iconKey = "hermes", iconTint = SettingsTone.PURPLE,
                    selectedId = cfg.qsbAiTarget.name, visibleOn = phoneOnly,
                    options = PhoneQsbAiTarget.entries.map { SettingsChoiceOption(it.name, it.label) },
                    onSelect = { id -> PhoneQsbAiTarget.entries.firstOrNull { it.name == id }?.let { t -> store.update { it.copy(qsbAiTarget = t) } } },
                ),
                SettingsEntry.Toggle("phone_qsb_voice", "Voice Button", checked = cfg.qsbShowVoice, visibleOn = phoneOnly) { v -> store.update { it.copy(qsbShowVoice = v) } },
                SettingsEntry.Toggle("phone_qsb_lens", "QR / Lens Button", checked = cfg.qsbShowLensQr, visibleOn = phoneOnly) { v -> store.update { it.copy(qsbShowLensQr = v) } },
                SettingsEntry.Toggle("phone_qsb_ai", "AI Assistant Button", checked = cfg.qsbShowAi, visibleOn = phoneOnly) { v -> store.update { it.copy(qsbShowAi = v) } },
            ),
        ),
        SettingsCardGroup(id = "phone_hidden_apps", title = "Hidden Apps", entries = hiddenEntries),
    )
}

/** SubPage listing all 18 centralized Companion Integrations with live status & 1-tap actions. */
internal fun buildCompanionIntegrationsSubPage(
    context: Context,
    visibleOn: Set<SettingsFormFactor> = SettingsEntry.ALL_FORM_FACTORS,
): SettingsEntry.SubPage {
    val resolvedList = app.flick.tv.phone.PhoneCompanionBridge.resolveAll(context)
    val installedCount = resolvedList.count { it.isInstalled }
    val grouped = resolvedList.groupBy { it.spec.category }.map { (category, items) ->
        SettingsCardGroup(
            id = "companions_${category.name.lowercase()}",
            title = category.label,
            entries = items.map { resolved ->
                val statusTag = when {
                    resolved.installedPwaId != null -> "PWA"
                    resolved.installedPackage != null -> "Installed"
                    resolved.spec.isPwa -> "Add PWA"
                    resolved.spec.installUrl != null -> "Install"
                    else -> "Not installed"
                }
                val detail = when {
                    resolved.installedPackage != null -> "${resolved.installedPackage} · $statusTag"
                    resolved.installedPwaId != null -> "Installed Web App · ${resolved.spec.quickActions.size} actions"
                    resolved.spec.isPwa -> "Tap to configure URL in Web Apps (PWA)"
                    resolved.spec.installUrl != null -> "Tap to open releases & install"
                    else -> "Not installed on this device"
                }
                SettingsEntry.Action(
                    id = "companion_item_${resolved.spec.id}",
                    title = "${resolved.spec.displayName} ($statusTag)",
                    summary = detail,
                    iconKey = "apps",
                    iconTint = if (resolved.isInstalled) SettingsTone.SUCCESS else SettingsTone.DEFAULT,
                    visibleOn = visibleOn,
                    keywords = listOf(resolved.spec.displayName.lowercase(), category.label.lowercase(), statusTag.lowercase()),
                    onClick = { app.flick.tv.phone.PhoneCompanionBridge.openCompanion(context, resolved) },
                )
            },
        )
    }
    return SettingsEntry.SubPage(
        id = "launcher_companions",
        title = "Companion Integrations",
        summary = "$installedCount of ${resolvedList.size} installed · Native & PWA deep actions",
        iconKey = "apps",
        iconTint = SettingsTone.TEAL,
        visibleOn = visibleOn,
        keywords = listOf("companion", "integrations", "ares", "telegram", "whatsapp", "youtube", "revanced", "bitwarden", "shielddns", "aegisbot", "home assistant", "mydealz", "reddit"),
        groups = grouped,
    )
}
