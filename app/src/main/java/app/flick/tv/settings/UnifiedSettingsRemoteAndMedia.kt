// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import de.faserf.common.EcosystemConfigStore
import de.faserf.common.TuningConfigStore
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsSchema
import de.faserf.settingsui.SettingsSection
import de.faserf.settingsui.SettingsTone

/** Section 3 (Remote Control) and Section 4 (Native Music Hub). */
internal fun buildRemoteAndMediaSections(
    context: android.content.Context,
    configStore: EcosystemConfigStore,
    tuningStore: TuningConfigStore,
    ambilightStatusText: String,
    onOpenRemote: () -> Unit,
    onOpenMediaHub: () -> Unit,
    onAmbilightCalibrate: () -> Unit,
    onAmbilightRestore: () -> Unit,
): List<SettingsSection> {
    val cfg = configStore.current
    val tuning = tuningStore.current

    val remoteSection = SettingsSection(
        id = SettingsSchema.SECTION_TV_REMOTE,
        title = "Remote Control",
        subtitle = "Companion server, loopback ADB, haptics & Ambilight",
        iconKey = "tv_remote",
        iconTint = SettingsTone.TEAL,
        order = 2,
        keywords = listOf("remote", "adb", "debloat", "haptics", "ambilight", "wol"),
        groups = listOf(
            SettingsCardGroup(
                id = "remote_controls",
                title = "Companion & ADB",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "open_tv_remote",
                        title = "Open Remote Control Suite",
                        summary = "D-Pad, Touchpad, Apps, APK Installer, Files, Debloat & Shell",
                        iconKey = "tv_remote",
                        iconTint = SettingsTone.TEAL,
                        onClick = onOpenRemote,
                    ),
                    SettingsEntry.Toggle(
                        id = "local_adb_enabled",
                        title = "Local Loopback ADB (127.0.0.1:5555)",
                        summary = "Required for self-management, debloat & silent APK updates",
                        checked = cfg.localAdbEnabled,
                        onCheckedChange = { v -> configStore.update { it.copy(localAdbEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "remote_haptics",
                        title = "Haptic Feedback on Remote Keys",
                        summary = "Vibrate on D-Pad, touchpad & volume taps",
                        checked = cfg.phoneRemoteHaptics,
                        onCheckedChange = { v -> configStore.update { it.copy(phoneRemoteHaptics = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "forward_notifications",
                        title = "Forward Phone Notifications to TV",
                        summary = "Display selected alerts softly over playback",
                        checked = cfg.forwardPhoneNotificationsToTv,
                        onCheckedChange = { v -> configStore.update { it.copy(forwardPhoneNotificationsToTv = v) } },
                    ),
                ),
            ),
            SettingsCardGroup(
                id = "ambilight_group",
                title = "Ambilight",
                entries = listOf(
                    SettingsEntry.Toggle(
                        id = "ambilight_enabled",
                        title = "Screen-to-HA Ambilight",
                        summary = ambilightStatusText,
                        iconKey = "palette",
                        iconTint = SettingsTone.AMBER,
                        checked = tuning.ambilightEnabled,
                        onCheckedChange = { v -> tuningStore.update { it.copy(ambilightEnabled = v) } },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "ambilight_room_profile",
                        title = "Spatial Room Preset",
                        selectedId = tuning.ambilightRoomProfile,
                        options = listOf(
                            SettingsChoiceOption("living_room", "Living Room (TV + LED + Dining + Floor Lamp)"),
                            SettingsChoiceOption("bedroom", "Bedroom (Floor Lamp + Nightstand)"),
                            SettingsChoiceOption("custom", "Custom Lamp Layout"),
                        ),
                        onSelect = { v ->
                            tuningStore.update {
                                it.copy(
                                    ambilightRoomProfile = v,
                                    ambilightAdaptiveLightingSwitch = de.faserf.ambilight.RoomPresets.defaultAdaptiveLightingSwitch(v),
                                )
                            }
                        },
                    ),
                    SettingsEntry.Toggle(
                        id = "ambilight_dynamic_brightness",
                        title = "Dynamic Scene Brightness",
                        summary = "Scale each lamp between its Min & Max brightness from zone luminance",
                        checked = tuning.ambilightDynamicBrightness,
                        onCheckedChange = { v -> tuningStore.update { it.copy(ambilightDynamicBrightness = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "ambilight_auto_on_dark",
                        title = "Auto-On Room Lamps When Dark",
                        summary = "Turn on configured lamps at min brightness when starting Ambilight at night",
                        checked = tuning.ambilightAutoTurnOnDark,
                        onCheckedChange = { v -> tuningStore.update { it.copy(ambilightAutoTurnOnDark = v) } },
                    ),
                    SettingsEntry.Action(
                        id = "ambilight_calibrate",
                        title = "Calibrate Ambilight Zones",
                        summary = "Flash each configured room lamp sequentially to verify placement",
                        onClick = onAmbilightCalibrate,
                    ),
                    SettingsEntry.Action(
                        id = "ambilight_restore",
                        title = "Restore Lights & Pause",
                        summary = "Return strip lights to pre-capture state",
                        onClick = onAmbilightRestore,
                    ),
                ),
            ),
        ),
    )

    val mediaSection = SettingsSection(
        id = SettingsSchema.SECTION_MEDIA_HUB,
        title = "Music Hub",
        subtitle = "Native multi-provider audio (Spotify, YT Music, SoundCloud, Jellyfin/Emby, Radio)",
        iconKey = "music",
        iconTint = SettingsTone.PURPLE,
        order = 7,
        keywords = listOf("media", "music", "spotify", "youtube", "soundcloud", "jellyfin", "emby", "crossfade", "sponsorblock", "lyrics"),
        groups = listOf(
            SettingsCardGroup(
                id = "media_core",
                title = "Playback & Integration",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "open_media_hub",
                        title = "Open Music Hub",
                        summary = "All providers, instant mix, queue, cast & synced lyrics",
                        iconKey = "music",
                        iconTint = SettingsTone.PURPLE,
                        onClick = onOpenMediaHub,
                    ),
                    SettingsEntry.Toggle(
                        id = "media_native",
                        title = "Native Media Engine",
                        summary = "Use built-in Media3 dual-deck gapless audio queue",
                        checked = cfg.mediaHubNativeEnabled,
                        onCheckedChange = { v -> configStore.update { it.copy(mediaHubNativeEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "media_tab",
                        title = "Show Music Tab on TV Home",
                        checked = cfg.mediaHubTabEnabled,
                        onCheckedChange = { v -> configStore.update { it.copy(mediaHubTabEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "media_miniplayer",
                        title = "Floating Mini Player",
                        checked = cfg.mediaHubMiniPlayerEnabled,
                        onCheckedChange = { v -> configStore.update { it.copy(mediaHubMiniPlayerEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "media_lyrics",
                        title = "Screensaver Synced Lyrics",
                        checked = cfg.mediaHubScreensaverLyricsEnabled,
                        onCheckedChange = { v -> configStore.update { it.copy(mediaHubScreensaverLyricsEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "media_cover_ambi",
                        title = "Cover-Art Ambilight",
                        checked = cfg.mediaHubCoverAmbilightEnabled,
                        onCheckedChange = { v -> configStore.update { it.copy(mediaHubCoverAmbilightEnabled = v) } },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "video_player_mode",
                        title = "Cinema Routing Preference",
                        selectedId = cfg.mediaHubVideoPlayerMode,
                        options = listOf(
                            SettingsChoiceOption("auto", "Automatic (Native mpv)"),
                            SettingsChoiceOption("native_media3", "Built-in Media3"),
                            SettingsChoiceOption("jellyfin_client", "External Client Override"),
                        ),
                        onSelect = { v -> configStore.update { it.copy(mediaHubVideoPlayerMode = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "sponsorblock",
                        title = "SponsorBlock Auto-Skip",
                        checked = cfg.sponsorBlockEnabled,
                        onCheckedChange = { v -> configStore.update { it.copy(sponsorBlockEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "gapless_preload",
                        title = "Gapless Preload & Normalization",
                        checked = cfg.gaplessPreload,
                        onCheckedChange = { v -> configStore.update { it.copy(gaplessPreload = v, normalizeVolume = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "dynamic_media_wallpaper",
                        title = "Dynamic Media Wallpaper (Screensaver & Lockscreen)",
                        summary = "Adapt backdrop to active Music, Jellyfin, YouTube, MediaSessions & HA media players",
                        checked = cfg.dynamicWallpaper.dynamicMediaWallpaperEnabled,
                        onCheckedChange = { v -> configStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(dynamicMediaWallpaperEnabled = v)) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "dynamic_media_ha_players",
                        title = "Include Home Assistant Media Players",
                        summary = "Use room/remote media_player.* playback when no local media is active",
                        checked = cfg.dynamicWallpaper.dynamicMediaIncludeHaPlayers,
                        onCheckedChange = { v -> configStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(dynamicMediaIncludeHaPlayers = v)) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "screensaver_auto_dim",
                        title = "Progressive Screensaver Auto-Dimming",
                        summary = "Gradually dim screensaver down to minimum brightness to save power (opt-out)",
                        checked = cfg.dynamicWallpaper.screensaverAutoDimEnabled,
                        onCheckedChange = { v -> configStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(screensaverAutoDimEnabled = v)) } },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "screensaver_auto_dim_start",
                        title = "Auto-Dimming Start Delay",
                        selectedId = cfg.dynamicWallpaper.screensaverAutoDimStartMinutes.toString(),
                        options = listOf("5", "10", "15", "30").map { SettingsChoiceOption(it, "$it min") },
                        onSelect = { v -> v.toIntOrNull()?.let { min -> configStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(screensaverAutoDimStartMinutes = min)) } } },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "screensaver_auto_dim_ramp",
                        title = "Auto-Dimming Fade Duration",
                        selectedId = cfg.dynamicWallpaper.screensaverAutoDimRampMinutes.toString(),
                        options = listOf("10", "20", "30", "45").map { SettingsChoiceOption(it, "$it min") },
                        onSelect = { v -> v.toIntOrNull()?.let { min -> configStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(screensaverAutoDimRampMinutes = min)) } } },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "screensaver_auto_dim_floor",
                        title = "Minimum Screensaver Brightness",
                        selectedId = cfg.dynamicWallpaper.screensaverAutoDimMinPercent.toString(),
                        options = listOf("20", "30", "40", "50", "60").map { SettingsChoiceOption(it, "$it%") },
                        onSelect = { v -> v.toIntOrNull()?.let { pct -> configStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(screensaverAutoDimMinPercent = pct)) } } },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "screensaver_layout_mode",
                        title = "Screensaver Layout Mode",
                        summary = "Unified keeps one calm M3 Expressive layout across all states",
                        selectedId = context.getSharedPreferences("faserf_tv_dream_prefs", android.content.Context.MODE_PRIVATE).getString("screensaver_layout_mode", "unified") ?: "unified",
                        options = listOf(SettingsChoiceOption("unified", "Unified (Recommended)"), SettingsChoiceOption("auto_scenarios", "Legacy Auto-Scenarios")),
                        onSelect = { v -> context.getSharedPreferences("faserf_tv_dream_prefs", android.content.Context.MODE_PRIVATE).edit().putString("screensaver_layout_mode", v).apply() },
                    ),
                    SettingsEntry.Toggle(
                        id = "screensaver_show_calendar",
                        title = "Screensaver: Calendar Widget",
                        checked = context.getSharedPreferences("faserf_tv_dream_prefs", android.content.Context.MODE_PRIVATE).getBoolean("screensaver_show_calendar", true),
                        onCheckedChange = { v -> context.getSharedPreferences("faserf_tv_dream_prefs", android.content.Context.MODE_PRIVATE).edit().putBoolean("screensaver_show_calendar", v).apply() },
                    ),
                    SettingsEntry.Toggle(
                        id = "screensaver_show_all_day",
                        title = "Screensaver: All-Day Events",
                        checked = context.getSharedPreferences("faserf_tv_dream_prefs", android.content.Context.MODE_PRIVATE).getBoolean("screensaver_show_all_day", true),
                        onCheckedChange = { v -> context.getSharedPreferences("faserf_tv_dream_prefs", android.content.Context.MODE_PRIVATE).edit().putBoolean("screensaver_show_all_day", v).apply() },
                    ),
                    SettingsEntry.Toggle(
                        id = "screensaver_show_timers",
                        title = "Screensaver: Timers & Appliances",
                        checked = context.getSharedPreferences("faserf_tv_dream_prefs", android.content.Context.MODE_PRIVATE).getBoolean("screensaver_show_timers", true),
                        onCheckedChange = { v -> context.getSharedPreferences("faserf_tv_dream_prefs", android.content.Context.MODE_PRIVATE).edit().putBoolean("screensaver_show_timers", v).apply() },
                    ),
                    SettingsEntry.Toggle(
                        id = "screensaver_show_alerts",
                        title = "Screensaver: Actionable Safety Alerts",
                        summary = "Smoke, gas, leak, open doors/windows & unlocked locks (no noisy diagnostic alerts)",
                        checked = context.getSharedPreferences("faserf_tv_dream_prefs", android.content.Context.MODE_PRIVATE).getBoolean("screensaver_show_smarthome_alerts", true),
                        onCheckedChange = { v -> context.getSharedPreferences("faserf_tv_dream_prefs", android.content.Context.MODE_PRIVATE).edit().putBoolean("screensaver_show_smarthome_alerts", v).apply() },
                    ),
                    SettingsEntry.Toggle(
                        id = "screensaver_show_news",
                        title = "Screensaver: News Headlines (Opt-in)",
                        checked = context.getSharedPreferences("faserf_tv_dream_prefs", android.content.Context.MODE_PRIVATE).getBoolean("screensaver_show_news", false),
                        onCheckedChange = { v -> context.getSharedPreferences("faserf_tv_dream_prefs", android.content.Context.MODE_PRIVATE).edit().putBoolean("screensaver_show_news", v).apply() },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "time_format_mode",
                        title = "Clock Time Format (Screensaver & App)",
                        selectedId = cfg.dynamicWallpaper.timeFormatMode,
                        options = listOf(
                            SettingsChoiceOption("24h", "24-hour (Default: 18:30)"),
                            SettingsChoiceOption("12h", "12-hour (6:30 PM)"),
                            SettingsChoiceOption("system", "Follow Android System"),
                        ),
                        onSelect = { v -> configStore.update { it.copy(dynamicWallpaper = it.dynamicWallpaper.copy(timeFormatMode = v)) } },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "date_format_mode",
                        title = "Date Format (Screensaver & App)",
                        selectedId = cfg.dynamicWallpaper.dateFormatMode,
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
        ),
    )

    return listOf(remoteSection, mediaSection)
}
