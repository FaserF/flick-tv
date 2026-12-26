// SPDX-License-Identifier: MIT
package app.flick.tv.settings

import android.content.Context
import android.content.Intent
import android.provider.Settings
import app.flick.tv.R
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLocaleManager
import de.faserf.common.TuningConfigStore
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsOsAction
import de.faserf.settingsui.SettingsSchema
import de.faserf.settingsui.SettingsSection
import de.faserf.settingsui.SettingsTone

/** Section 1 (Android OS Settings w/ TV quick chips) and Section 2 (Launcher). */
internal fun buildOsAndLauncherSections(
    context: Context,
    configStore: EcosystemConfigStore,
    tuningStore: TuningConfigStore,
    phoneCfg: app.flick.tv.phone.PhoneLauncherConfig = app.flick.tv.phone.PhoneLauncherPrefsStore.get(context).current,
    openIntent: (Intent) -> Unit,
    onOpenCoreSettings: () -> Unit,
    onOpenScreensaverSettings: () -> Unit,
    onResetDefaultLayout: () -> Unit,
    onTriggerBackup: () -> Unit,
    onTriggerRestore: () -> Unit,
    onEditRecFilterField: (RecFilterField) -> Unit = {},
    soundscapeEngine: de.faserf.settingsui.sound.LauncherSoundscapeEngine = app.flick.tv.ui.components.LauncherSoundscapeHost.engine(context),
    onOpenPwaManager: () -> Unit = {},
    liveStatus: PixelOsLiveStatus = PixelOsLiveStatus(),
    onOpenPrivateDns: () -> Unit = {
        (context.applicationContext as? app.flick.tv.FlickApplication)
            ?.ecosystem?.openOverlay(app.flick.tv.EcosystemOverlay.PrivateDns)
    },
    onOpenNotificationBlocker: () -> Unit = {
        (context.applicationContext as? app.flick.tv.FlickApplication)
            ?.ecosystem?.openOverlay(app.flick.tv.EcosystemOverlay.NotificationBlocker)
    },
    onOpenTailscale: () -> Unit = {
        (context.applicationContext as? app.flick.tv.FlickApplication)
            ?.ecosystem?.openOverlay(app.flick.tv.EcosystemOverlay.Tailscale)
    },
    onOpenDbf: () -> Unit = {
        (context.applicationContext as? app.flick.tv.FlickApplication)
            ?.ecosystem?.openOverlay(app.flick.tv.EcosystemOverlay.DbfDepartures)
    },
    onOpenIssueReporter: () -> Unit = {
        (context.applicationContext as? app.flick.tv.FlickApplication)
            ?.ecosystem?.openOverlay(app.flick.tv.EcosystemOverlay.IssueReporter)
    },
    onMessage: (String) -> Unit = {},
): List<SettingsSection> {
    val cfg = configStore.current
    val tuning = tuningStore.current
    @Suppress("UNUSED_EXPRESSION") phoneCfg

    val isTv = app.flick.tv.BuildConfig.TV_ONLY ||
        !de.faserf.common.DeviceModeHelper.isPhoneMode(context, cfg.formFactorOverride)

    val osChips = if (isTv) {
        TvOsSettingsIndex.buildTvQuickChips(
            context = context,
            openIntent = openIntent,
            onOpenScreensaverSettings = onOpenScreensaverSettings,
            onMessage = onMessage,
        )
    } else listOf(
        SettingsEntry.OsSystemEntry(
            id = "os_wifi",
            title = "Wi-Fi",
            iconKey = "wifi",
            iconTint = SettingsTone.INFO,
            osAction = SettingsOsAction.WIFI,
            keywords = listOf("network", "internet", "lan"),
            onOpen = { openIntent(Intent(Settings.ACTION_WIFI_SETTINGS)) },
        ),
        SettingsEntry.OsSystemEntry(
            id = "os_display",
            title = "Display & Sound",
            iconKey = "display",
            iconTint = SettingsTone.TEAL,
            osAction = SettingsOsAction.DISPLAY_AND_SOUND,
            keywords = listOf("hdr", "resolution", "audio", "hdmi"),
            onOpen = { openIntent(Intent(Settings.ACTION_DISPLAY_SETTINGS)) },
        ),
        SettingsEntry.OsSystemEntry(
            id = "os_bluetooth",
            title = "Connected Devices",
            iconKey = "bluetooth",
            iconTint = SettingsTone.PRIMARY,
            osAction = SettingsOsAction.BLUETOOTH_AND_REMOTES,
            keywords = listOf("bluetooth", "pairing", "controller"),
            onOpen = {
                openPixelOsAction(context, "android.settings.CONNECTED_DEVICES", openIntent, listOf(Settings.ACTION_BLUETOOTH_SETTINGS))
            },
        ),
        SettingsEntry.OsSystemEntry(
            id = "os_dream",
            title = "Screensaver",
            iconKey = "screensaver",
            iconTint = SettingsTone.PURPLE,
            osAction = SettingsOsAction.SCREENSAVER,
            keywords = listOf("dream", "ambient"),
            onOpen = onOpenScreensaverSettings,
        ),
    )

    val osDetailGroups = if (isTv) {
        TvOsSettingsIndex.buildTvOsSettingGroups(
            context = context,
            openIntent = openIntent,
            onOpenPrivateDns = onOpenPrivateDns,
            onOpenNotificationBlocker = onOpenNotificationBlocker,
            onOpenPwaManager = onOpenPwaManager,
            onOpenTailscale = onOpenTailscale,
            onOpenDbf = onOpenDbf,
            onMessage = onMessage,
        )
    } else {
        buildPixelOsSections(
            context = context,
            liveStatus = liveStatus,
            openIntent = openIntent,
            onOpenPrivateDns = onOpenPrivateDns,
            onOpenNotificationBlocker = onOpenNotificationBlocker,
            onOpenPwaManager = onOpenPwaManager,
            onOpenTailscale = onOpenTailscale,
            onOpenDbf = onOpenDbf,
            onOpenIssueReporter = onOpenIssueReporter,
            onMessage = onMessage,
        ).flatMap { it.groups }
    }

    val osSection = SettingsSection(
        id = SettingsSchema.SECTION_ANDROID_OS,
        title = "Android OS Settings",
        subtitle = "${liveStatus.networkSummary} · ${liveStatus.storageSummary} · ${liveStatus.batterySummary}",
        iconKey = "android_settings",
        iconTint = SettingsTone.INFO,
        order = 1,
        osQuickChips = osChips,
        keywords = (listOf("android", "system", "wifi", "display", "sound", "bluetooth", "apps", "tcl", "pixel") +
            PixelOsSettingsIndex.entries.flatMap { it.keywords } +
            TvOsSettingsIndex.tclAndroidTvEntries.flatMap { it.keywords } +
            TvOsSettingsIndex.tclTvEntries.flatMap { it.keywords }).distinct(),
        groups = listOf(
            SettingsCardGroup(
                id = "os_primary",
                title = "Quick System Access",
                entries = listOf(
                    SettingsEntry.OsSystemEntry(
                        id = "os_all",
                        title = if (isTv) "Open Android TV Settings" else "Open Android Settings",
                        summary = "Full device settings, accounts, storage & accessibility",
                        iconKey = "android_settings",
                        iconTint = SettingsTone.INFO,
                        onOpen = { openIntent(Intent(Settings.ACTION_SETTINGS)) },
                    ),
                    SettingsEntry.Action(
                        id = "open_issue_reporter",
                        title = "Diagnostics & Issue Reporter",
                        summary = "Opt-in crash, ANR & UI bug reporter (redacted preview & GitHub App/Relay)",
                        iconKey = "code",
                        iconTint = SettingsTone.AMBER,
                        onClick = onOpenIssueReporter,
                    ),
                ),
            ),
        ) + osDetailGroups,
    )

    val launcherSection = SettingsSection(
        id = SettingsSchema.SECTION_LAUNCHER,
        title = "Launcher",
        subtitle = "Wallpapers, themes, layout, profiles, sounds & backups",
        iconKey = "home",
        iconTint = SettingsTone.PRIMARY,
        order = 0,
        keywords = listOf("wallpaper", "seerr", "theme", "material", "layout", "profiles", "pin", "backup", "clock", "pwa", "dns", "notification"),
        groups = listOf(
            buildDefaultLauncherGuardGroup(context),
            SettingsCardGroup(
                id = "launcher_appearance",
                title = "Appearance & Layout",
                entries = listOf(
                    SettingsEntry.SingleChoice(
                        id = "launcher_language",
                        title = context.getString(R.string.settings_language_title),
                        summary = context.getString(R.string.settings_language_summary),
                        iconKey = "language",
                        iconTint = SettingsTone.PRIMARY,
                        selectedId = FaserfLocaleManager.normalizeMode(cfg.appLanguage),
                        keywords = listOf("language", "locale", "sprache", "english", "deutsch", "german", "i18n"),
                        options = listOf(
                            SettingsChoiceOption(
                                FaserfLocaleManager.MODE_SYSTEM,
                                context.getString(R.string.settings_language_system),
                                context.getString(R.string.settings_language_system_sub),
                            ),
                            SettingsChoiceOption(
                                FaserfLocaleManager.MODE_EN,
                                context.getString(R.string.settings_language_en),
                                context.getString(R.string.settings_language_en_sub),
                            ),
                            SettingsChoiceOption(
                                FaserfLocaleManager.MODE_DE,
                                context.getString(R.string.settings_language_de),
                                context.getString(R.string.settings_language_de_sub),
                            ),
                        ),
                        onSelect = { mode ->
                            configStore.update { it.copy(appLanguage = mode) }
                            FaserfLocaleManager.syncPlatformPerAppLocale(context, mode)
                        },
                    ),
                    SettingsEntry.Action(
                        id = "launcher_language_os",
                        title = context.getString(R.string.settings_language_os_title),
                        summary = context.getString(R.string.settings_language_os_summary),
                        iconKey = "language",
                        iconTint = SettingsTone.INFO,
                        keywords = listOf("language", "locale", "android", "system", "sprache"),
                        onClick = {
                            runCatching {
                                context.startActivity(FaserfLocaleManager.buildSystemAppLocaleSettingsIntent(context.packageName))
                            }
                        },
                    ),
                    SettingsEntry.Action(
                        id = "routine_studio",
                        title = context.getString(R.string.routine_studio_title),
                        summary = context.getString(R.string.routine_studio_subtitle),
                        iconKey = "automation",
                        iconTint = SettingsTone.PRIMARY,
                        keywords = listOf("automation", "routine", "automation", "permission", "shizuku", "rechte"),
                        onClick = {
                            val intent = android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse("faserf-app://routines"),
                            ).setPackage(context.packageName).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { context.startActivity(intent) }
                        },
                    ),
                    SettingsEntry.Toggle(
                        id = "apps_only",
                        title = "Apps-only Home Mode",
                        summary = "Hide recommendation rows and show your app grid only",
                        iconKey = "apps",
                        iconTint = SettingsTone.TEAL,
                        checked = cfg.appsOnlyMode,
                        onCheckedChange = { v -> configStore.update { it.copy(appsOnlyMode = v) } },
                    ),
                    SettingsEntry.Action(
                        id = "tv_home_channels_manager",
                        title = "Home Channels & Categories",
                        summary = "Personalize, reorder, hide, resize or add custom TV home rows (Projectivy style)",
                        iconKey = "tune",
                        iconTint = SettingsTone.PRIMARY,
                        visibleOn = setOf(de.faserf.settingsui.SettingsFormFactor.TV),
                        keywords = listOf("channels", "categories", "rows", "reorder", "hide", "projectivy", "custom", "layout"),
                        onClick = {
                            (context.applicationContext as? app.flick.tv.FlickApplication)
                                ?.ecosystem?.openOverlay(app.flick.tv.EcosystemOverlay.HomeChannelsManager())
                        },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "form_factor",
                        title = "Form Factor Override",
                        iconKey = "devices",
                        iconTint = SettingsTone.INFO,
                        selectedId = cfg.formFactorOverride,
                        options = listOf(
                            SettingsChoiceOption("auto", "Automatic", "Follow Android TV vs Phone hardware"),
                            SettingsChoiceOption("tv", "Android TV (10-ft)", "D-Pad focus & leanback layout"),
                            SettingsChoiceOption("phone", "Phone (M3 Expressive)", "Touch-first adaptive shell"),
                        ),
                        onSelect = { v -> configStore.update { it.copy(formFactorOverride = v) } },
                    ),
                    SettingsEntry.SliderStep(
                        id = "ui_text_scale",
                        title = "Text Scale",
                        summary = "Global font multiplier across Launcher & overlays",
                        iconKey = "text",
                        value = tuning.uiTextScale,
                        valueRange = 0.8f..1.6f,
                        steps = 7,
                        valueFormatter = { "%.1fx".format(it) },
                        onValueChange = { v -> tuningStore.update { it.copy(uiTextScale = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "ui_compact",
                        title = "Compact Spacing",
                        summary = "Tighter grid density and card margins",
                        checked = tuning.uiCompact,
                        onCheckedChange = { v -> tuningStore.update { it.copy(uiCompact = v) } },
                    ),
                ),
            ),
            app.flick.tv.ui.components.LauncherSoundscapeHost.buildSettingsGroup(configStore, soundscapeEngine),
            SettingsCardGroup(
                id = "tv_header_tabs",
                title = "TV Header Tabs",
                entries = listOf(
                    SettingsEntry.Toggle(
                        id = "tv_tab_media",
                        title = "Media Tab",
                        summary = "Movies, series, Cinema & Video hub (opt-out)",
                        checked = cfg.tvMediaTabEnabled,
                        onCheckedChange = { v -> configStore.update { it.copy(tvMediaTabEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "tv_tab_music",
                        title = "Music Tab",
                        summary = "Music hub, radio & synced lyrics (opt-out)",
                        checked = cfg.mediaHubTabEnabled,
                        onCheckedChange = { v -> configStore.update { it.copy(mediaHubTabEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "tv_tab_home",
                        title = "Home Tab",
                        summary = "Home Assistant smart home dashboard (opt-out)",
                        checked = cfg.tvHomeTabEnabled,
                        onCheckedChange = { v -> configStore.update { it.copy(tvHomeTabEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "tv_tab_hermes",
                        title = "Hermes Tab",
                        summary = "AI assistant & automations hub (opt-out)",
                        checked = cfg.tvHermesTabEnabled,
                        onCheckedChange = { v -> configStore.update { it.copy(tvHermesTabEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "tv_tab_widgets",
                        title = "Widgets Tab",
                        summary = "Universal smart cards & alerts grid (opt-out)",
                        checked = cfg.tvWidgetsTabEnabled,
                        onCheckedChange = { v -> configStore.update { it.copy(tvWidgetsTabEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "tv_tab_agents",
                        title = "Antigravity Agents Tab",
                        summary = "Opt-in agent monitoring & control center (requires Home Assistant)",
                        checked = cfg.agyPluginEnabled,
                        onCheckedChange = { v -> configStore.update { it.copy(agyPluginEnabled = v) } },
                    ),
                ),
            ),
            SettingsCardGroup(
                id = "launcher_tools",
                title = "Web Apps, Notifications & Private DNS",
                entries = listOf(
                    buildPwaManagerEntry(onOpenPwaManager),
                    buildHaAppBuilderEntry(context),
                    buildCompanionIntegrationsSubPage(context),
                    buildButtonMapperSubPage(context, onMessage),
                    buildSpotifyConnectSubPage(context, onMessage),
                    buildNotificationBlockerEntry(context),
                    buildPrivateDnsEntry(context),
                ),
            ),
            SettingsCardGroup(
                id = "launcher_data",
                title = "Core Panels & Backup",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "open_core_panels",
                        title = "Wallpaper, Seerr, Profiles, Clock & Sounds",
                        summary = "Open classic TV panels for Kids PIN, folders, themes & weather",
                        iconKey = "tune",
                        iconTint = SettingsTone.PRIMARY,
                        onClick = onOpenCoreSettings,
                    ),
                    buildRecommendationSettingsEntry(configStore, onEditRecFilterField),
                    buildEyeCareSettingsEntry(context, tuningStore, onMessage),
                    SettingsEntry.Toggle(
                        id = "auto_backup",
                        title = "Auto Backup to Media Hub",
                        summary = "Every 24h · keeps strictly 1 latest snapshot per device",
                        checked = cfg.autoBackupEnabled,
                        onCheckedChange = { v ->
                            configStore.update { it.copy(autoBackupEnabled = v) }
                            app.flick.tv.backup.AutoBackupScheduler.syncWithConfig(context)
                        },
                    ),
                    SettingsEntry.Action(
                        id = "backup_now",
                        title = "Back Up Now",
                        summary = "Export settings snapshot to Media Hub / ZIP",
                        iconKey = "backup",
                        onClick = onTriggerBackup,
                    ),
                    SettingsEntry.Action(
                        id = "restore_backup",
                        title = "Restore Backup",
                        summary = "Fetch latest snapshot from Media Hub",
                        iconKey = "restore",
                        onClick = onTriggerRestore,
                    ),
                    SettingsEntry.Action(
                        id = "reset_layout",
                        title = "Reset Default Home Layout",
                        summary = "Restore default pinned apps order",
                        iconKey = "restore",
                        destructive = true,
                        onClick = onResetDefaultLayout,
                    ),
                ),
            ),
        ),
    )

    return listOf(osSection, launcherSection)
}
