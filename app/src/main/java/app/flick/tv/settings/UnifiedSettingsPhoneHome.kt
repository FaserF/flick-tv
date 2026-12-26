// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import app.flick.tv.phone.PhoneClockStyle
import app.flick.tv.phone.PhoneDoubleTapAction
import app.flick.tv.phone.PhoneGestureSensitivity
import app.flick.tv.phone.PhoneLauncherConfig
import app.flick.tv.phone.PhoneLauncherPrefsStore
import app.flick.tv.phone.PhoneSwipeDownAction
import app.flick.tv.style.MediaAdaptiveLiveWallpaperService
import de.faserf.common.EcosystemConfigStore
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsFormFactor
import de.faserf.settingsui.SettingsSchema
import de.faserf.settingsui.SettingsSection
import de.faserf.settingsui.SettingsTone

/**
 * Unified top-level Phone **Launcher** settings section combining Home, Grid,
 * Drawer, Universal Search, At a Glance, Live Updates, Gestures, Dynamic Media,
 * Screensaver, PWA Web Apps, Notifications, Private DNS, Language & Backup.
 */
internal fun buildPhoneHomeSection(
    context: Context,
    onMessage: (String) -> Unit,
    onOpenWallpaperAndStyle: () -> Unit = {},
    configStore: EcosystemConfigStore = EcosystemConfigStore.get(context),
    onOpenScreensaverSettings: () -> Unit = {},
    onOpenPwaManager: () -> Unit = {},
    generalBackupGroups: List<SettingsCardGroup> = emptyList(),
    phoneCfg: PhoneLauncherConfig? = null,
): SettingsSection {
    val store = PhoneLauncherPrefsStore.get(context)
    val cfg = phoneCfg ?: store.current
    val phoneOnly = setOf(SettingsFormFactor.PHONE)

    val dedupedGeneralGroups = generalBackupGroups.mapNotNull { group ->
        if (group.id == "tv_header_tabs" || group.id == "launcher_tools") return@mapNotNull null
        val filtered = group.entries.filterNot { it.id == "phone_themed_icons" }
        if (filtered.isEmpty()) null else group.copy(entries = filtered)
    }

    return SettingsSection(
        id = SettingsSchema.SECTION_LAUNCHER,
        title = "Launcher",
        subtitle = "${cfg.gridColumns}×${cfg.gridRows} · ${cfg.iconShape.label} icons · Search, Live Updates & Backup",
        iconKey = "home",
        iconTint = SettingsTone.PRIMARY,
        order = 0,
        keywords = listOf(
            "launcher", "home", "grid", "icons", "themed", "monochrome", "clock",
            "gesture", "swipe", "double tap", "qsb", "drawer", "search", "hidden",
            "live updates", "at a glance", "screensaver", "media wallpaper", "pwa",
            "web apps", "notification blocker", "private dns", "language", "backup",
        ),
        groups = listOf(
            buildDefaultLauncherGuardGroup(context, phoneOnly),
            SettingsCardGroup(
                id = "launcher_personalize",
                title = "Home & Appearance",
                entries = listOf(
                    SettingsEntry.SubPage(
                        id = "sub_launcher_home_grid", title = "Home Screen & Grid",
                        summary = "${cfg.gridColumns}×${cfg.gridRows} · ${cfg.iconShape.label} · ${if (cfg.themedIcons) "Themed" else "Color"} · Live Clock",
                        iconKey = "home", iconTint = SettingsTone.PRIMARY, visibleOn = phoneOnly,
                        keywords = listOf("grid", "dock", "icon", "shape", "scale", "spacing", "themed", "live clock", "badge", "labels", "lock"),
                        groups = buildLauncherHomeGridGroups(store, cfg, phoneOnly, configStore),
                    ),
                    SettingsEntry.SubPage(
                        id = "sub_launcher_drawer_search", title = "App Drawer & Universal Search",
                        summary = "Opacity, categories, A–Z headers, QSB AI target & hidden apps",
                        iconKey = "apps", iconTint = SettingsTone.INFO, visibleOn = phoneOnly,
                        keywords = listOf("drawer", "opacity", "category", "alphabet", "keyboard", "search", "google", "media", "store", "qsb", "ai", "voice", "lens", "hidden"),
                        groups = buildLauncherDrawerSearchGroups(store, cfg, phoneOnly, onMessage),
                    ),
                    SettingsEntry.SubPage(
                        id = "sub_launcher_glance_live", title = "At a Glance & Live Updates",
                        summary = "${cfg.clockStyle.label} · SmartSpace Pro · Android 17 Live Updates",
                        iconKey = "notifications", iconTint = SettingsTone.TEAL, visibleOn = phoneOnly,
                        keywords = listOf("clock", "at a glance", "smartspace", "live updates", "android 17", "time", "date", "24h", "12h", "discover", "news"),
                        groups = buildLauncherGlanceAndLiveGroups(context, store, cfg, configStore, phoneOnly),
                    ),
                    SettingsEntry.SubPage(
                        id = "sub_launcher_gestures", title = "Gestures & Shortcuts",
                        summary = "Swipe down: ${cfg.swipeDownAction.label} (${cfg.gestureSensitivity.label}) · Double tap: ${cfg.doubleTapAction.label}",
                        iconKey = "tune", iconTint = SettingsTone.PURPLE, visibleOn = phoneOnly,
                        keywords = listOf("gesture", "swipe", "sensitivity", "double tap", "shortcut", "folder"),
                        groups = buildLauncherGesturesGroup(store, cfg, phoneOnly),
                    ),
                ),
            ),
            SettingsCardGroup(
                id = "launcher_media_apps",
                title = "Media, Web Apps & Privacy",
                entries = listOf(
                    SettingsEntry.SubPage(
                        id = "sub_launcher_dynamic_media", title = "Dynamic Media & Screensaver",
                        summary = "Media-adaptive wallpaper, lockscreen, Monet sync & auto-dim",
                        iconKey = "screensaver", iconTint = SettingsTone.PURPLE, visibleOn = phoneOnly,
                        keywords = listOf("dynamic", "media", "wallpaper", "lockscreen", "monet", "ha", "screensaver", "dim", "live wallpaper"),
                        groups = buildLauncherDynamicMediaGroups(context, configStore, onOpenScreensaverSettings, phoneOnly),
                    ),
                    buildPwaManagerEntry(onOpenPwaManager, phoneOnly),
                    buildHaAppBuilderEntry(context, phoneOnly),
                    buildCompanionIntegrationsSubPage(context, phoneOnly),
                    buildButtonMapperSubPage(context, onMessage, phoneOnly),
                    buildSpotifyConnectSubPage(context, onMessage, phoneOnly),
                    SettingsEntry.SubPage(
                        id = "sub_launcher_notif_dns", title = "Notifications & Private DNS",
                        summary = "Notification Blocker & DoT Private DNS quick toggles",
                        iconKey = "security", iconTint = SettingsTone.AMBER, visibleOn = phoneOnly,
                        keywords = listOf("notification blocker", "ongoing", "private dns", "dot", "quick tile"),
                        groups = listOf(
                            SettingsCardGroup(
                                id = "launcher_notif_dns_group", title = "Notifications & DNS",
                                entries = listOf(
                                    SettingsEntry.Action(
                                        id = "open_ai_notif_hub",
                                        title = "AI Notification Hub & Snapchat",
                                        summary = "On-device categorization, summarization & Snapchat anti-spam grouping",
                                        iconKey = "notifications",
                                        iconTint = SettingsTone.PRIMARY,
                                        visibleOn = phoneOnly,
                                        keywords = listOf("ai", "notification", "snapchat", "digest", "summarize", "grouping"),
                                        onClick = {
                                            (context.applicationContext as? app.flick.tv.FlickApplication)
                                                ?.ecosystem?.openOverlay(app.flick.tv.EcosystemOverlay.AiNotificationHub())
                                        },
                                    ),
                                    buildNotificationBlockerEntry(context, phoneOnly),
                                    buildPrivateDnsEntry(context, phoneOnly),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
            SettingsCardGroup(
                id = "launcher_general_backup_group",
                title = "General & Backup",
                entries = listOf(
                    SettingsEntry.SubPage(
                        id = "sub_launcher_general_backup", title = "General, Language & Backup",
                        summary = "Language, layout mode, text scale, reset & backups",
                        iconKey = "settings", iconTint = SettingsTone.DEFAULT, visibleOn = phoneOnly,
                        keywords = listOf("language", "locale", "apps only", "text scale", "compact", "backup", "restore", "reset", "recommendations"),
                        groups = dedupedGeneralGroups,
                    ),
                ),
            ),
        ),
    )
}

private fun buildLauncherGlanceAndLiveGroups(
    context: Context,
    store: PhoneLauncherPrefsStore,
    cfg: PhoneLauncherConfig,
    configStore: EcosystemConfigStore,
    phoneOnly: Set<SettingsFormFactor>,
): List<SettingsCardGroup> {
    val dw = configStore.current.dynamicWallpaper
    val dsStore = app.flick.tv.phone.DiscoverAndSmartSpaceStore.get(context)
    val ssCfg = dsStore.currentSmartSpace
    val discCfg = dsStore.currentDiscover
    return listOf(
        SettingsCardGroup(
            id = "phone_smartspace_style_group",
            title = "SmartSpace Pro & Discover+",
            entries = listOf(
                SettingsEntry.SingleChoice(
                    id = "smartspace_surface_style", title = "At a Glance Surface Style",
                    selectedId = ssCfg.surfaceStyle.name, visibleOn = phoneOnly,
                    options = app.flick.tv.phone.SmartSpaceSurfaceStyle.entries.map { SettingsChoiceOption(it.name, it.label(false)) },
                    onSelect = { id -> app.flick.tv.phone.SmartSpaceSurfaceStyle.entries.firstOrNull { it.name == id }?.let { st -> dsStore.updateSmartSpace { it.copy(surfaceStyle = st) } } },
                ),
                SettingsEntry.SingleChoice(
                    id = "smartspace_alignment", title = "At a Glance Alignment",
                    selectedId = ssCfg.alignment.name, visibleOn = phoneOnly,
                    options = app.flick.tv.phone.SmartSpaceAlignment.entries.map { SettingsChoiceOption(it.name, it.label(false)) },
                    onSelect = { id -> app.flick.tv.phone.SmartSpaceAlignment.entries.firstOrNull { it.name == id }?.let { al -> dsStore.updateSmartSpace { it.copy(alignment = al) } } },
                ),
                SettingsEntry.SingleChoice(
                    id = "discover_preset", title = "Discover+ Preset",
                    selectedId = discCfg.preset.name, visibleOn = phoneOnly,
                    options = app.flick.tv.phone.DiscoverPreset.entries.map { SettingsChoiceOption(it.name, it.label(false)) },
                    onSelect = { id -> app.flick.tv.phone.DiscoverPreset.entries.firstOrNull { it.name == id }?.let { p -> dsStore.applyPreset(p) } },
                ),
                SettingsEntry.SingleChoice(
                    id = "discover_density", title = "Discover+ Density",
                    selectedId = discCfg.density.name, visibleOn = phoneOnly,
                    options = app.flick.tv.phone.DiscoverDensity.entries.map { SettingsChoiceOption(it.name, it.label(false)) },
                    onSelect = { id -> app.flick.tv.phone.DiscoverDensity.entries.firstOrNull { it.name == id }?.let { d -> dsStore.updateDiscover { it.copy(density = d) } } },
                ),
                SettingsEntry.Toggle(
                    id = "home_aag_compact", title = "Calm At a Glance (Home)",
                    summary = "Show clean 2-line header on Home; extra telemetry lives in tap sheet & Discover+",
                    checked = cfg.homeAtAGlanceCompact, visibleOn = phoneOnly,
                    onCheckedChange = { v -> store.update { it.copy(homeAtAGlanceCompact = v) } },
                ),
                SettingsEntry.Toggle(
                    id = "phone_themed_drawer_icons", title = "Themed Icons in App Drawer",
                    summary = "Off by default for fast full-color scanning in Drawer",
                    checked = cfg.themedDrawerIcons, visibleOn = phoneOnly,
                    onCheckedChange = { v -> store.update { it.copy(themedDrawerIcons = v) } },
                ),
                SettingsEntry.Toggle(
                    id = "phone_dock_ai_ring", title = "AI Dock Suggestion Ring",
                    summary = "Soft tonal ring around predicted dock apps",
                    checked = cfg.dockSuggestionRingEnabled, visibleOn = phoneOnly,
                    onCheckedChange = { v -> store.update { it.copy(dockSuggestionRingEnabled = v) } },
                ),
                SettingsEntry.Toggle(
                    id = "phone_popup_bubble", title = "Show Bubble Action on Long-Press",
                    summary = "Android 17/18 floating bubble option inside app menu",
                    checked = cfg.popupShowBubbleAction, visibleOn = phoneOnly,
                    onCheckedChange = { v -> store.update { it.copy(popupShowBubbleAction = v) } },
                ),
                SettingsEntry.Toggle(
                    id = "phone_popup_diagnostics", title = "Always Show Popup Diagnostics",
                    summary = "Pin Force Stop & version info open instead of under More",
                    checked = cfg.popupShowDiagnostics, visibleOn = phoneOnly,
                    onCheckedChange = { v -> store.update { it.copy(popupShowDiagnostics = v) } },
                ),
                SettingsEntry.SingleChoice(
                    id = "phone_drawer_search_pos", title = "Drawer Search Bar Position",
                    selectedId = cfg.drawerSearchPosition.name, visibleOn = phoneOnly,
                    options = listOf(app.flick.tv.phone.PhoneSearchBarPosition.BOTTOM, app.flick.tv.phone.PhoneSearchBarPosition.TOP).map { SettingsChoiceOption(it.name, it.label) },
                    onSelect = { id -> app.flick.tv.phone.PhoneSearchBarPosition.entries.firstOrNull { it.name == id }?.let { p -> store.update { it.copy(drawerSearchPosition = p) } } },
                ),
            ),
        ),
        SettingsCardGroup(
            id = "phone_glance_clock_group",
            title = "At a Glance & Time",
            entries = listOf(
                SettingsEntry.SingleChoice(
                    id = "phone_clock_style", title = "Home Clock Style", iconKey = "tune",
                    iconTint = SettingsTone.PRIMARY, selectedId = cfg.clockStyle.name, visibleOn = phoneOnly,
                    options = PhoneClockStyle.entries.map { SettingsChoiceOption(it.name, it.label) },
                    onSelect = { id -> PhoneClockStyle.entries.firstOrNull { it.name == id }?.let { st -> store.update { it.copy(clockStyle = st) } } },
                ),
                SettingsEntry.SingleChoice(
                    id = "time_format_mode", title = "Clock Time Format",
                    selectedId = dw.timeFormatMode, visibleOn = phoneOnly,
                    options = listOf(
                        SettingsChoiceOption("24h", "24-hour (Default: 18:30)"),
                        SettingsChoiceOption("12h", "12-hour (6:30 PM)"),
                        SettingsChoiceOption("system", "Follow Android System"),
                    ),
                    onSelect = { v -> configStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(timeFormatMode = v)) } },
                ),
                SettingsEntry.SingleChoice(
                    id = "date_format_mode", title = "Date Format",
                    selectedId = dw.dateFormatMode, visibleOn = phoneOnly,
                    options = listOf(
                        SettingsChoiceOption("dd.MM.yyyy", "DD.MM.YYYY (Default)"),
                        SettingsChoiceOption("yyyy-MM-dd", "YYYY-MM-DD (ISO)"),
                        SettingsChoiceOption("MM/dd/yyyy", "MM/DD/YYYY (US)"),
                        SettingsChoiceOption("locale_long", "System Locale Long"),
                    ),
                    onSelect = { v -> configStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(dateFormatMode = v)) } },
                ),
            ),
        ),
        SettingsCardGroup(
            id = "phone_live_updates_group",
            title = "Promoted Ongoing Updates",
            entries = listOf(
                SettingsEntry.Toggle(
                    id = "phone_live_updates", title = "Android 17 Live Updates",
                    summary = "Show ongoing promoted notifications in At a Glance",
                    iconKey = "notifications", iconTint = SettingsTone.TEAL,
                    checked = cfg.liveUpdatesEnabled, visibleOn = phoneOnly,
                    onCheckedChange = { v -> store.update { it.copy(liveUpdatesEnabled = v) } },
                ),
                SettingsEntry.Toggle(
                    id = "phone_publish_live_updates", title = "Publish Hermes / HA / OTA Live Updates",
                    summary = "Emit live progress pills for Hermes tasks, Home Assistant & OTA updates",
                    iconKey = "bolt", iconTint = SettingsTone.PRIMARY,
                    checked = cfg.publishLauncherLiveUpdates, visibleOn = phoneOnly,
                    onCheckedChange = { v -> store.update { it.copy(publishLauncherLiveUpdates = v) } },
                ),
            ),
        ),
    )
}

private fun buildLauncherGesturesGroup(
    store: PhoneLauncherPrefsStore,
    cfg: PhoneLauncherConfig,
    phoneOnly: Set<SettingsFormFactor>,
): List<SettingsCardGroup> = listOf(
    SettingsCardGroup(
        id = "phone_gestures_group",
        title = "Home Gestures & Shortcuts",
        entries = listOf(
            SettingsEntry.SingleChoice(
                id = "phone_swipe_down", title = "Swipe Down on Home",
                selectedId = cfg.swipeDownAction.name, visibleOn = phoneOnly,
                options = PhoneSwipeDownAction.entries.map { SettingsChoiceOption(it.name, it.label) },
                onSelect = { id -> PhoneSwipeDownAction.entries.firstOrNull { it.name == id }?.let { a -> store.update { it.copy(swipeDownAction = a) } } },
            ),
            SettingsEntry.SingleChoice(
                id = "phone_gesture_sensitivity", title = "Gesture & Notification Sensitivity",
                selectedId = cfg.gestureSensitivity.name, visibleOn = phoneOnly,
                options = PhoneGestureSensitivity.entries.map { SettingsChoiceOption(it.name, it.label) },
                onSelect = { id -> PhoneGestureSensitivity.entries.firstOrNull { it.name == id }?.let { s -> store.update { it.copy(gestureSensitivity = s) } } },
            ),
            SettingsEntry.SingleChoice(
                id = "phone_double_tap", title = "Double Tap on Home",
                selectedId = cfg.doubleTapAction.name, visibleOn = phoneOnly,
                options = PhoneDoubleTapAction.entries.map { SettingsChoiceOption(it.name, it.label) },
                onSelect = { id -> PhoneDoubleTapAction.entries.firstOrNull { it.name == id }?.let { a -> store.update { it.copy(doubleTapAction = a) } } },
            ),
            SettingsEntry.Toggle(
                id = "phone_swipe_icon", title = "Swipe Up on Icon / Folder",
                checked = cfg.swipeOnIconEnabled, visibleOn = phoneOnly,
                onCheckedChange = { v -> store.update { it.copy(swipeOnIconEnabled = v) } },
            ),
        ),
    ),
)

private fun buildLauncherDynamicMediaGroups(
    context: Context,
    configStore: EcosystemConfigStore,
    onOpenScreensaverSettings: () -> Unit,
    phoneOnly: Set<SettingsFormFactor>,
): List<SettingsCardGroup> {
    val dw = configStore.current.dynamicWallpaper
    return listOf(
        SettingsCardGroup(
            id = "launcher_dynamic_media_group",
            title = "Dynamic Media Backdrop",
            entries = listOf(
                SettingsEntry.Toggle(
                    id = "dynamic_media_wallpaper", title = "Media-Adaptive Wallpaper",
                    summary = "Adapt backdrop to active Music, Jellyfin, YouTube, MediaSessions & HA media players",
                    checked = dw.dynamicMediaWallpaperEnabled, visibleOn = phoneOnly,
                    onCheckedChange = { v -> configStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(dynamicMediaWallpaperEnabled = v)) } },
                ),
                SettingsEntry.Toggle(
                    id = "dynamic_media_lockscreen", title = "Auto-Update Lockscreen",
                    summary = "Mirror active media artwork to the lockscreen (FLAG_LOCK)",
                    checked = dw.dynamicMediaLockscreenEnabled, visibleOn = phoneOnly,
                    onCheckedChange = { v -> configStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(dynamicMediaLockscreenEnabled = v)) } },
                ),
                SettingsEntry.Toggle(
                    id = "dynamic_media_monet_sync", title = "Sync Monet Colors",
                    summary = "Update Material You palette from playing artwork",
                    checked = dw.dynamicMediaMonetSyncEnabled, visibleOn = phoneOnly,
                    onCheckedChange = { v -> configStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(dynamicMediaMonetSyncEnabled = v)) } },
                ),
                SettingsEntry.Toggle(
                    id = "dynamic_media_ha_players", title = "Include HA Media Players",
                    summary = "Use room/remote media_player.* playback when no local media is active",
                    checked = dw.dynamicMediaIncludeHaPlayers, visibleOn = phoneOnly,
                    onCheckedChange = { v -> configStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(dynamicMediaIncludeHaPlayers = v)) } },
                ),
                SettingsEntry.Action(
                    id = "open_live_wallpaper_picker", title = "Open Live Wallpaper Picker",
                    summary = "Set the Media-Adaptive Live Wallpaper service",
                    iconKey = "screensaver", iconTint = SettingsTone.PURPLE, visibleOn = phoneOnly,
                    onClick = {
                        val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
                            putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(context, MediaAdaptiveLiveWallpaperService::class.java))
                        }
                        runCatching { context.startActivity(intent) }
                    },
                ),
            ),
        ),
        SettingsCardGroup(
            id = "launcher_screensaver_group",
            title = "Screensaver",
            entries = listOf(
                SettingsEntry.Action(
                    id = "open_screensaver_settings", title = "Screensaver Settings",
                    summary = "Configure idle ambient dream, widgets & lyrics",
                    iconKey = "screensaver", iconTint = SettingsTone.INFO, visibleOn = phoneOnly,
                    onClick = onOpenScreensaverSettings,
                ),
                SettingsEntry.Toggle(
                    id = "screensaver_auto_dim", title = "Progressive Screensaver Auto-Dimming",
                    summary = "Gradually dim screensaver down to minimum brightness to save power",
                    checked = dw.screensaverAutoDimEnabled, visibleOn = phoneOnly,
                    onCheckedChange = { v -> configStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(screensaverAutoDimEnabled = v)) } },
                ),
                SettingsEntry.SingleChoice(
                    id = "screensaver_auto_dim_start", title = "Auto-Dimming Start Delay",
                    selectedId = dw.screensaverAutoDimStartMinutes.toString(), visibleOn = phoneOnly,
                    options = listOf("5", "10", "15", "30").map { SettingsChoiceOption(it, "$it min") },
                    onSelect = { v -> v.toIntOrNull()?.let { m -> configStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(screensaverAutoDimStartMinutes = m)) } } },
                ),
                SettingsEntry.SingleChoice(
                    id = "screensaver_auto_dim_ramp", title = "Auto-Dimming Fade Duration",
                    selectedId = dw.screensaverAutoDimRampMinutes.toString(), visibleOn = phoneOnly,
                    options = listOf("10", "20", "30", "45").map { SettingsChoiceOption(it, "$it min") },
                    onSelect = { v -> v.toIntOrNull()?.let { m -> configStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(screensaverAutoDimRampMinutes = m)) } } },
                ),
                SettingsEntry.SingleChoice(
                    id = "screensaver_auto_dim_floor", title = "Minimum Screensaver Brightness",
                    selectedId = dw.screensaverAutoDimMinPercent.toString(), visibleOn = phoneOnly,
                    options = listOf("20", "30", "40", "50", "60").map { SettingsChoiceOption(it, "$it%") },
                    onSelect = { v -> v.toIntOrNull()?.let { p -> configStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(screensaverAutoDimMinPercent = p)) } } },
                ),
            ),
        ),
    )
}
