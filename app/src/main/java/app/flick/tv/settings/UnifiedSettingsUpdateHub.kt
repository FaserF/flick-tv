// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import app.flick.tv.BuildConfig
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FlickApplication
import app.flick.tv.updates.UpdatePhase
import app.flick.tv.updates.UpdateState
import de.faserf.common.EcosystemConfigStore
import de.faserf.hamqtt.HaMqttBridgeService
import de.faserf.settingsui.SettingsBadge
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsTone
import app.flick.tv.updates.LauncherAutoUpdatePolicy
import app.flick.tv.updates.LauncherNotifyMode
import app.flick.tv.updates.LauncherOtaPolicyRules
import app.flick.tv.updates.LauncherOtaScheduler
import app.flick.tv.updates.LauncherOtaSettings
import de.faserf.updater.BuiltInUpdateCatalog
import de.faserf.updater.UpdateCategoryIds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Pixel 18 M3 Expressive Unified Update Command Center embedded directly inside
 * `Settings -> Updates & About`. Unifies ALL prepared update domains:
 *  - Launcher self-update (GitHub Releases OTA)
 *  - Android OS & Security Patch OTA
 *  - Google Play System Updates (Project Mainline)
 *  - Google Play Store Client & All Play Store App Updates
 *  - Launcher & Audio Plugins (Media Hub Extensions)
 *  - Morphe Manager, MicroG RE & Morphe Server patched-app rebuilds (YT, YT Music, Reddit, SoundCloud, Photos)
 *  - Managed catalog apps (SmartTube, Eden, Antigravity)
 *  - Custom sources (GitHub, Forgejo, APKMirror, APKPure, Uptodown, F-Droid) & HA Fleet updates
 */
internal fun buildUnifiedUpdateHubGroups(
    context: Context,
    configStore: EcosystemConfigStore,
    updateState: UpdateState,
    onOpenUpdates: () -> Unit,
    onOpenDocsUrl: (String) -> Unit,
    onOpenCredits: () -> Unit,
    onMessage: (String) -> Unit,
): List<SettingsCardGroup> {
    val cfg = configStore.current
    val fleet = HaMqttBridgeService.fleetUpdaterOrNull()
    val fleetItems = fleet?.allItems?.value.orEmpty()
    val pendingFleet = fleetItems.filter { it.hasUpdate }
    val morpheRun = fleet?.morpheLastRun?.value
    val app = context.applicationContext as? FlickApplication
    val otaSettings = LauncherOtaSettings(context)
    val hasLauncherUpdate = updateState.phase == UpdatePhase.Available || updateState.phase == UpdatePhase.Ready
    val totalPending = pendingFleet.size + if (hasLauncherUpdate) 1 else 0
    val ioScope = CoroutineScope(Dispatchers.IO)

    fun launchIntent(intent: Intent, fallback: Intent? = null, label: String) {
        val ok = runCatching {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        if (!ok && fallback != null) {
            runCatching { context.startActivity(fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { onMessage("Unable to open $label") }
        } else if (!ok) {
            onMessage("Unable to open $label")
        }
    }

    val masterGroup = SettingsCardGroup(
        id = "updates_master_bar",
        title = "Update Command Center",
        entries = listOf(
            SettingsEntry.StatusPill(
                id = "updates_summary_pill",
                title = "All Update Sources",
                summary = "${BuiltInUpdateCatalog.specs.size} built-in sources · ${fleetItems.size} tracked fleet/app items",
                statusLabel = if (totalPending > 0) "$totalPending pending" else "Up to date",
                tone = if (totalPending > 0) SettingsTone.PRIMARY else SettingsTone.SUCCESS,
            ),
            SettingsEntry.Action(
                id = "updates_check_all",
                title = "Check All Updates",
                summary = "Scans Launcher OTA, Play/System status, Plugins, Morphe & Fleet",
                iconKey = "update",
                iconTint = SettingsTone.PRIMARY,
                onClick = {
                    if (fleet != null) ioScope.launch { fleet.checkAll() }
                    onMessage("Checking all update sources...")
                    onOpenUpdates()
                },
            ),
            SettingsEntry.Action(
                id = "updates_apply_all",
                title = "Update All Pending ($totalPending)",
                summary = if (totalPending > 0) "Starts all queued Launcher, App & Fleet updates" else "Nothing waiting to install",
                iconKey = "bolt",
                iconTint = if (totalPending > 0) SettingsTone.TEAL else SettingsTone.DEFAULT,
                badge = if (totalPending > 0) SettingsBadge("$totalPending", SettingsTone.PRIMARY) else null,
                onClick = {
                    if (pendingFleet.isNotEmpty() && fleet != null) {
                        ioScope.launch { pendingFleet.forEach { fleet.runUpdate(it) } }
                        onMessage("Started ${pendingFleet.size} fleet update(s)")
                    } else if (hasLauncherUpdate) {
                        onOpenUpdates()
                    } else {
                        onMessage("All tracked sources are up to date")
                    }
                },
            ),
        ),
    )

    val otaGroup = SettingsCardGroup(
        id = "updates_launcher_ota",
        title = "Launcher Core & Self-Update",
        entries = listOf(
            SettingsEntry.StatusPill(
                id = "app_version",
                title = "Smart Home Launcher",
                summary = "${BuildConfig.APPLICATION_ID} · ABI ${BuildConfig.TARGET_ABI}${if (BuildConfig.TV_ONLY) " · TV-only" else if (BuildConfig.FULL_FLEET) " · fullFleet" else ""}",
                statusLabel = "v${BuildConfig.VERSION_NAME}",
                tone = SettingsTone.SUCCESS,
            ),
            SettingsEntry.Action(
                id = "check_updates",
                title = "Launcher OTA Update",
                summary = if (hasLauncherUpdate) {
                    "v${updateState.release?.version.orEmpty()} ready — download & install signed APK"
                } else {
                    "Channel: ${otaSettings.channel.wire} · ${cfg.launcherRepo} (SHA-256 verified)"
                },
                iconKey = "update",
                iconTint = if (hasLauncherUpdate) SettingsTone.PRIMARY else SettingsTone.INFO,
                badge = if (hasLauncherUpdate) SettingsBadge("v${updateState.release?.version.orEmpty()}", SettingsTone.PRIMARY) else SettingsBadge(otaSettings.channel.wire.uppercase(), SettingsTone.INFO),
                onClick = onOpenUpdates,
            ),
            SettingsEntry.SingleChoice(
                id = "ota_channel",
                title = "Update Channel",
                selectedId = otaSettings.channel.wire,
                options = listOf(
                    SettingsChoiceOption("stable", "Stable (default)"),
                    SettingsChoiceOption("beta", "Beta / RC"),
                    SettingsChoiceOption("dev", "Dev (auto 4h checks)"),
                ),
                onSelect = { raw ->
                    val nextCh = LauncherOtaPolicyRules.normalizeChannel(raw)
                    val nextInterval = otaSettings.setChannel(nextCh)
                    configStore.update { it.copy(updateChannel = nextCh.wire) }
                    LauncherOtaScheduler.reschedule(context)
                    onMessage("Channel: ${nextCh.wire} · Checks every ${if (nextInterval == 0) "manual" else "${nextInterval}h"}")
                },
            ),
            SettingsEntry.SingleChoice(
                id = "ota_check_interval",
                title = "Check Cadence",
                selectedId = otaSettings.checkIntervalHours.toString(),
                options = listOf(
                    SettingsChoiceOption("4", "Every 4 hours"),
                    SettingsChoiceOption("6", "Every 6 hours"),
                    SettingsChoiceOption("12", "Every 12 hours"),
                    SettingsChoiceOption("24", "Every 24 hours (default)"),
                    SettingsChoiceOption("0", "Manual only"),
                ),
                onSelect = { raw ->
                    val hrs = raw.toIntOrNull() ?: 24
                    otaSettings.checkIntervalHours = hrs
                    LauncherOtaScheduler.reschedule(context)
                    onMessage(if (hrs == 0) "Automatic checks disabled" else "Checks every ${hrs}h")
                },
            ),
            SettingsEntry.SingleChoice(
                id = "ota_auto_policy",
                title = "Auto-Update Policy",
                selectedId = otaSettings.autoUpdatePolicy.wire,
                options = LauncherAutoUpdatePolicy.entries.map {
                    SettingsChoiceOption(it.wire, it.labelEn)
                },
                onSelect = { raw ->
                    otaSettings.autoUpdatePolicy = LauncherAutoUpdatePolicy.fromWire(raw)
                    onMessage("Auto-update: ${otaSettings.autoUpdatePolicy.labelEn}")
                },
            ),
            SettingsEntry.Toggle(
                id = "ota_silent_install",
                title = "Silent Install (Shizuku / Root)",
                summary = "Automatically install verified updates silently when idle",
                checked = otaSettings.silentInstallEnabled,
                onCheckedChange = { enabled -> otaSettings.silentInstallEnabled = enabled },
            ),
            SettingsEntry.SingleChoice(
                id = "ota_notify_mode",
                title = "Notification Mode",
                selectedId = otaSettings.notifyMode.wire,
                options = LauncherNotifyMode.entries.map {
                    SettingsChoiceOption(it.wire, it.labelEn)
                },
                onSelect = { raw -> otaSettings.notifyMode = LauncherNotifyMode.fromWire(raw) },
            ),
            SettingsEntry.Toggle(
                id = "ota_defer_playback",
                title = "Defer During Playback",
                summary = "Avoid alerts and restarts while media playback is active",
                checked = otaSettings.deferDuringPlayback,
                onCheckedChange = { enabled -> otaSettings.deferDuringPlayback = enabled },
            ),
            SettingsEntry.Action(
                id = "open_whats_new",
                title = "What's New (v${BuildConfig.VERSION_NAME})",
                summary = "View release date, changelog & permission delta check",
                iconKey = "notifications",
                iconTint = SettingsTone.TEAL,
                onClick = { app?.ecosystem?.openOverlay(EcosystemOverlay.AppUpdated(BuildConfig.VERSION_NAME)) },
            ),
            SettingsEntry.Action(
                id = "open_setup_wizard",
                title = "Setup Wizard & Permission Matrix",
                summary = "Review all categorized permissions, Why/How guides & 1-Tap Auto-Grant",
                iconKey = "shield",
                iconTint = SettingsTone.PRIMARY,
                onClick = { app?.ecosystem?.openOverlay(EcosystemOverlay.SetupWizard) },
            ),
        ),
    )

    val systemAndPlayGroup = SettingsCardGroup(
        id = "updates_system_play",
        title = "Android OS & Google Play",
        entries = listOf(
            SettingsEntry.Action(
                id = "upd_system_os",
                title = "Android System Update",
                summary = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · Patch ${Build.VERSION.SECURITY_PATCH}",
                iconKey = "system",
                iconTint = SettingsTone.INFO,
                onClick = {
                    launchIntent(
                        Intent("android.settings.SYSTEM_UPDATE_SETTINGS"),
                        Intent(Settings.ACTION_DEVICE_INFO_SETTINGS),
                        "Android System Update",
                    )
                },
            ),
            SettingsEntry.Action(
                id = "upd_play_system",
                title = "Google Play System Update (Mainline)",
                summary = "Project Mainline modules & security updates",
                iconKey = "security",
                iconTint = SettingsTone.TEAL,
                onClick = {
                    launchIntent(
                        Intent("android.settings.MODULE_UPDATE_SETTINGS"),
                        Intent(Settings.ACTION_SECURITY_SETTINGS),
                        "Google Play System Update",
                    )
                },
            ),
            SettingsEntry.Action(
                id = "upd_play_store_apps",
                title = "Google Play Store App Updates",
                summary = "Open Play Store · Manage apps & updates",
                iconKey = "apps",
                iconTint = SettingsTone.PRIMARY,
                onClick = {
                    launchIntent(
                        Intent(Intent.ACTION_VIEW, Uri.parse("market://myapps")),
                        context.packageManager.getLaunchIntentForPackage(BuiltInUpdateCatalog.PKG_PLAY_STORE),
                        "Google Play Store",
                    )
                },
            ),
            SettingsEntry.Action(
                id = "upd_aurora_store",
                title = "Aurora Store Updates",
                summary = "Open Aurora Store for anonymous Play app updates",
                iconKey = "apps",
                iconTint = SettingsTone.TEAL,
                onClick = {
                    val launch = context.packageManager.getLaunchIntentForPackage(BuiltInUpdateCatalog.PKG_AURORA_STORE)
                    if (launch != null) {
                        launchIntent(launch, null, "Aurora Store")
                    } else {
                        onMessage("Aurora Store is not installed on this device")
                    }
                },
            ),
        ),
    )

    val morpheAndPluginsGroup = SettingsCardGroup(
        id = "updates_morphe_plugins",
        title = "Plugins & Morphe Server",
        entries = listOf(
            SettingsEntry.Action(
                id = "upd_plugins_store",
                title = "Launcher & Audio Plugins",
                summary = "Manage & update installed ecosystem modules and extensions",
                iconKey = "apps",
                iconTint = SettingsTone.PURPLE,
                onClick = { app?.ecosystem?.openOverlay(EcosystemOverlay.StoreAndPlugins()) },
            ),
            SettingsEntry.Action(
                id = "upd_morphe_rebuild",
                title = "Morphe Server & Patched APKs",
                summary = when {
                    morpheRun != null -> "Last build: ${morpheRun.status} · YouTube, YT Music, Reddit, SoundCloud, Photos"
                    cfg.morpheConfigured -> "Configured · Tap to trigger server rebuild for all Morphe apps"
                    else -> "Tracks MicroG RE, Morphe Manager & patched app variants"
                },
                iconKey = "bolt",
                iconTint = SettingsTone.AMBER,
                badge = if (cfg.morpheConfigured) SettingsBadge("SERVER", SettingsTone.AMBER) else null,
                onClick = {
                    if (fleet != null && cfg.morpheConfigured) {
                        ioScope.launch { fleet.triggerMorpheRebuild() }
                        onMessage("Morphe Server rebuild triggered")
                    } else {
                        onOpenUpdates()
                    }
                },
            ),
        ),
    )

    val catalogEntries = BuiltInUpdateCatalog.specs
        .filter { it.categoryId in setOf(UpdateCategoryIds.APPS, UpdateCategoryIds.MORPHE) }
        .map { spec ->
            val live = fleetItems.firstOrNull { it.id == spec.id }
            val badge = when {
                live?.hasUpdate == true -> SettingsBadge("v${live.latestVersion}", SettingsTone.PRIMARY)
                live != null && live.installedVersion.isNotBlank() -> SettingsBadge("v${live.installedVersion}", SettingsTone.SUCCESS)
                else -> SettingsBadge(spec.sourceLabel, SettingsTone.DEFAULT)
            }
            SettingsEntry.Action(
                id = "upd_cat_${spec.id}",
                title = spec.title,
                summary = live?.let { "${spec.sourceLabel} · ${it.installedVersion.ifBlank { "not installed" }} -> ${it.latestVersion.ifBlank { "check" }}" }
                    ?: "${spec.sourceLabel} · ${spec.subtitle}",
                iconKey = "update",
                iconTint = if (live?.hasUpdate == true) SettingsTone.PRIMARY else SettingsTone.INFO,
                badge = badge,
                onClick = {
                    if (live != null && fleet != null && live.hasUpdate) {
                        ioScope.launch { fleet.runUpdate(live) }
                        onMessage("Updating ${spec.title}...")
                    } else {
                        onOpenUpdates()
                    }
                },
            )
        }

    val fleetHaEntries = buildList {
        pendingFleet.filter { it.categoryId == UpdateCategoryIds.HOME_ASSISTANT || it.categoryId == UpdateCategoryIds.CUSTOM }.forEach { item ->
            add(
                SettingsEntry.Action(
                    id = "upd_fleet_${item.id}",
                    title = item.title,
                    summary = "${item.deviceName} · ${item.installedVersion} -> ${item.latestVersion}",
                    iconKey = "update",
                    iconTint = SettingsTone.PRIMARY,
                    badge = SettingsBadge("v${item.latestVersion}", SettingsTone.PRIMARY),
                    onClick = {
                        if (fleet != null) ioScope.launch { fleet.runUpdate(item) }
                        onMessage("Updating ${item.title}...")
                    },
                ),
            )
        }
        if (isEmpty()) {
            add(
                SettingsEntry.Action(
                    id = "upd_custom_sources",
                    title = "Custom Sources & HA Fleet",
                    summary = "Add GitHub, Forgejo, F-Droid, APKMirror, APKPure & Uptodown sources",
                    iconKey = "docs",
                    iconTint = SettingsTone.DEFAULT,
                    onClick = onOpenUpdates,
                ),
            )
        }
    }

    val aboutGroup = SettingsCardGroup(
        id = "updates_about_meta",
        title = "About & Licenses",
        entries = listOf(
            SettingsEntry.Action(
                id = "open_credits",
                title = "Open-Source Credits & Licenses",
                summary = "View GPL-3.0-only, libmpv, FFmpeg, librespot & shader notices",
                iconKey = "docs",
                onClick = onOpenCredits,
            ),
            SettingsEntry.Action(
                id = "open_docs",
                title = "Ecosystem Documentation",
                summary = "Open repository documentation",
                iconKey = "docs",
                onClick = { onOpenDocsUrl(ProjectLinks.DOCS) },
            ),
        ),
    )

    return listOf(
        masterGroup,
        otaGroup,
        systemAndPlayGroup,
        morpheAndPluginsGroup,
        SettingsCardGroup(id = "updates_catalog_apps", title = "Managed Apps & Morphe Variants", entries = catalogEntries),
        SettingsCardGroup(id = "updates_fleet_custom", title = "HA Fleet & Custom Sources", entries = fleetHaEntries),
        aboutGroup,
    )
}
