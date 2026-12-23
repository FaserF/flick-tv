// SPDX-License-Identifier: MIT
package app.flick.tv.settings

import android.content.Context
import app.flick.tv.AliasIconManager
import app.flick.tv.BuildConfig
import de.faserf.common.EcosystemConfigStore
import de.faserf.settingsui.SettingsBadge
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsSchema
import de.faserf.settingsui.SettingsSection
import de.faserf.settingsui.SettingsTone
import de.faserf.virtualapps.VirtualAppRegistry

/** Section 5 (Hermes & Virtual Apps — alias toggles + pin shortcuts) and Section 6 (Updates & About). */
internal fun buildHermesAndAboutSections(
    context: Context,
    mutator: SettingsMutator,
    onOpenHermes: () -> Unit,
    onOpenQrLogin: () -> Unit,
    onOpenUpdates: () -> Unit,
    onOpenDocsUrl: (String) -> Unit,
    onMessage: (String) -> Unit,
): List<SettingsSection> {
    val cfg = mutator.cfg
    val bridge = AliasIconManager.shortcutBridge(context)

    val aliasEntries = VirtualAppRegistry.coreApps.map { manifest ->
        val resManifest = AliasIconManager.manifestWithResources(manifest)
        val currentlyEnabled = AliasIconManager.isAliasEnabled(context, manifest.id, true)
        SettingsEntry.Toggle(
            id = "alias_${manifest.id}",
            title = "Standalone Icon: ${manifest.title}",
            summary = "Show or hide separate launcher icon alias (${manifest.id})",
            iconKey = manifest.iconKey,
            iconTint = SettingsTone.INFO,
            checked = currentlyEnabled,
            keywords = listOf("alias", "icon", "shortcut", manifest.id),
            onCheckedChange = { enabled ->
                AliasIconManager.setAliasEnabled(context, manifest.id, enabled)
                when (manifest.id) {
                    VirtualAppRegistry.CORE_SETTINGS -> mutator.updateLocalOnly { it.copy(launcherTileHidden = !enabled) }
                    VirtualAppRegistry.CORE_MEDIA_HUB -> mutator.updateLocalOnly { it.copy(mediaHubIconEnabled = enabled) }
                    VirtualAppRegistry.CORE_HERMES -> mutator.updateLocalOnly { it.copy(hermesIconEnabled = enabled) }
                }
                onMessage("${manifest.title} standalone icon ${if (enabled) "enabled" else "hidden"}")
            },
        )
    }

    val pinEntries = VirtualAppRegistry.coreApps.map { manifest ->
        val resManifest = AliasIconManager.manifestWithResources(manifest)
        SettingsEntry.Action(
            id = "pin_${manifest.id}",
            title = "Pin Shortcut: ${manifest.title}",
            summary = "Add ${manifest.deepLinkUri} shortcut to your active launcher",
            iconKey = "pin",
            iconTint = SettingsTone.TEAL,
            onClick = {
                val ok = bridge.requestPinShortcut(resManifest)
                onMessage(
                    if (ok) "Pinned shortcut requested for ${manifest.title}"
                    else "Pin shortcuts not supported by current launcher",
                )
            },
        )
    }

    val hermesSection = SettingsSection(
        id = SettingsSchema.SECTION_HERMES_VIRTUAL_APPS,
        title = "Hermes & Virtual Apps",
        subtitle = "AI provider, 13 virtual apps, standalone icons & shortcuts",
        iconKey = "hermes",
        iconTint = SettingsTone.INFO,
        order = 4,
        available = cfg.hermesConfigured || cfg.hermesHubEnabled,
        unavailableReason = if (!cfg.hermesConfigured && !cfg.hermesHubEnabled) "Not configured" else null,
        keywords = listOf("hermes", "ai", "gemini", "virtual", "alias", "shortcut", "pin", "pairing", "qr"),
        groups = listOf(
            SettingsCardGroup(
                id = "hermes_hub",
                title = "Assistant & Pairing",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "open_hermes_hub",
                        title = "Open Hermes & Virtual Apps Hub",
                        summary = "Access all 13 interactive Hermes domain apps",
                        iconKey = "hermes",
                        iconTint = SettingsTone.INFO,
                        onClick = onOpenHermes,
                    ),
                    SettingsEntry.Action(
                        id = "open_automations_tasker",
                        title = "Automations & Tasker Rules",
                        summary = "4-tab hub: Device/Tasker, Launcher, Home Assistant, Hermes & Windows",
                        iconKey = "bolt",
                        iconTint = SettingsTone.TEAL,
                        keywords = listOf("tasker", "tailscale", "preset", "automation", "cron"),
                        onClick = { onOpenDocsUrl("faserf-app://automations") },
                    ),
                    SettingsEntry.Action(
                        id = "open_permissions_access",
                        title = "Permissions & System Access",
                        summary = "Accessibility, Notifications, Battery, Overlay, Location & TV Auto-Grant",
                        iconKey = "shield",
                        iconTint = SettingsTone.AMBER,
                        keywords = listOf("permission", "accessibility", "battery", "adb", "overlay"),
                        onClick = { onOpenDocsUrl("faserf-app://automations") },
                    ),
                    SettingsEntry.Action(
                        id = "open_qr_login",
                        title = "Pair Hub / QR Sign-In",
                        summary = if (cfg.hermesConfigured) "Connected to Hermes Hub" else "Scan QR code or configure endpoint",
                        iconKey = "qr",
                        onClick = onOpenQrLogin,
                    ),
                    SettingsEntry.SingleChoice(
                        id = "ai_provider",
                        title = "Default AI Assistant",
                        selectedId = cfg.aiAssistantProvider,
                        options = listOf(
                            SettingsChoiceOption("hermes", "Hermes Agent", "Local fleet & smart home agent"),
                            SettingsChoiceOption("gemini", "Google Gemini", "Official Gemini app when installed"),
                        ),
                        onSelect = { v -> mutator.patch("ai_assistant_provider", v) { it.copy(aiAssistantProvider = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "hermes_hub_enabled",
                        title = "Hermes Super App Mode",
                        summary = "Enable unified 13-app workspace inside Hermes tab",
                        checked = cfg.hermesHubEnabled,
                        onCheckedChange = { v -> mutator.patch("hermes_hub_enabled", v) { it.copy(hermesHubEnabled = v) } },
                    ),
                ),
            ),
            SettingsCardGroup(id = "virtual_aliases", title = "Standalone App Icons", entries = aliasEntries),
            SettingsCardGroup(id = "virtual_pins", title = "Pin to Home Screen", entries = pinEntries),
        ),
    )

    val aboutSection = SettingsSection(
        id = SettingsSchema.SECTION_UPDATES_ABOUT,
        title = "Updates & About",
        subtitle = "Fleet Update Center · Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        iconKey = "info",
        iconTint = SettingsTone.SUCCESS,
        order = 5,
        keywords = listOf("update", "morphe", "apkmirror", "github", "forgejo", "version", "about", "license", "docs"),
        groups = listOf(
            SettingsCardGroup(
                id = "updates_meta",
                title = "Fleet Update Center & Policy",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "open_fleet_updates",
                        title = "Open Fleet Update Center",
                        summary = "All Android, OS, Play, Morphe, custom GitHub/Store & HA updates",
                        iconKey = "update",
                        iconTint = SettingsTone.INFO,
                        badge = SettingsBadge("Fleet", SettingsTone.INFO),
                        onClick = onOpenUpdates,
                    ),
                    SettingsEntry.SingleChoice(
                        id = "update_channel",
                        title = "Update Channel",
                        selectedId = cfg.updateChannel,
                        options = listOf(
                            SettingsChoiceOption("stable", "Stable"),
                            SettingsChoiceOption("beta", "Beta"),
                            SettingsChoiceOption("dev", "Dev / Nightly"),
                        ),
                        onSelect = { v -> mutator.patch("update_channel", v) { it.copy(updateChannel = v) } },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "update_policy",
                        title = "Auto-Update Policy",
                        selectedId = cfg.updatePolicy,
                        options = listOf(
                            SettingsChoiceOption("auto_install", "Auto Download & Install"),
                            SettingsChoiceOption("download", "Download Only"),
                            SettingsChoiceOption("check_only", "Check Only"),
                            SettingsChoiceOption("off", "Manual Only"),
                        ),
                        onSelect = { v -> mutator.patch("update_policy", v) { it.copy(updatePolicy = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "update_wifi_only",
                        title = "Wi-Fi Only Downloads",
                        checked = cfg.updateWifiOnly,
                        onCheckedChange = { v -> mutator.patch("update_wifi_only", v) { it.copy(updateWifiOnly = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "update_shizuku",
                        title = "Use Shizuku Silent Installer",
                        summary = "Fallback when Loopback ADB is unavailable",
                        checked = cfg.updateShizukuEnabled,
                        onCheckedChange = { v -> mutator.patch("update_shizuku_enabled", v) { it.copy(updateShizukuEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "update_root",
                        title = "Use Root (su) Silent Installer",
                        summary = "Optional root session installer for split APKs",
                        checked = cfg.updateRootEnabled,
                        onCheckedChange = { v -> mutator.patch("update_root_enabled", v) { it.copy(updateRootEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "update_ha_fleet",
                        title = "Include Home Assistant Fleet Updates",
                        summary = "Show HA Core, Add-ons, Komodo & Firmware update.* entities",
                        checked = cfg.updateIncludeHaFleet,
                        available = cfg.haConfigured,
                        unavailableReason = if (!cfg.haConfigured) "Home Assistant not configured" else null,
                        onCheckedChange = { v -> mutator.patch("update_include_ha_fleet", v) { it.copy(updateIncludeHaFleet = v) } },
                    ),
                    SettingsEntry.StatusPill(
                        id = "morphe_portal_status",
                        title = "Morphe Auto Update Portal",
                        summary = if (cfg.morpheConfigured) cfg.morphePortalUrl else "Set morphe_portal_url via QR / config patch",
                        statusLabel = if (cfg.morpheConfigured) "Configured" else "Not configured",
                        tone = if (cfg.morpheConfigured) SettingsTone.SUCCESS else SettingsTone.DEFAULT,
                        available = cfg.morpheConfigured,
                        unavailableReason = if (!cfg.morpheConfigured) "Not configured" else null,
                        onClick = onOpenQrLogin,
                    ),
                    SettingsEntry.StatusPill(
                        id = "app_version",
                        title = "Smart Home Launcher",
                        summary = "Package ${BuildConfig.APPLICATION_ID} · MIT License",
                        statusLabel = "v${BuildConfig.VERSION_NAME}",
                        tone = SettingsTone.SUCCESS,
                    ),
                    SettingsEntry.Action(
                        id = "open_docs",
                        title = "Ecosystem Documentation",
                        summary = "Open Smart Home Launcher README & guides",
                        iconKey = "docs",
                        onClick = { onOpenDocsUrl("https://github.com/FaserF/smarthome-launcher#readme") },
                    ),
                ),
            ),
        ),
    )

    return listOf(hermesSection, aboutSection)
}
