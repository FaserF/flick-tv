// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import app.flick.tv.AliasIconManager
import app.flick.tv.BuildConfig
import app.flick.tv.updates.UpdatePhase
import app.flick.tv.updates.UpdateState
import de.faserf.common.EcosystemConfigStore
import de.faserf.settingsui.SettingsBadge
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsSchema
import de.faserf.settingsui.SettingsSection
import de.faserf.settingsui.SettingsTone
import de.faserf.virtualapps.VirtualAppRegistry

/** Section 8 (Hermes & Virtual Apps — Core-6 alias toggles + pin shortcuts) and Section 9 (Updates & About). */
internal fun buildHermesAndAboutSections(
    context: Context,
    configStore: EcosystemConfigStore,
    updateState: UpdateState = UpdateState(),
    onOpenHermes: () -> Unit,
    onOpenQrLogin: () -> Unit,
    onOpenUpdates: () -> Unit,
    onOpenDocsUrl: (String) -> Unit,
    onOpenCredits: () -> Unit,
    onMessage: (String) -> Unit,
): List<SettingsSection> {
    val cfg = configStore.current
    val bridge = AliasIconManager.shortcutBridge(context)

    val aliasEntries = VirtualAppRegistry.coreApps.map { manifest ->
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
                    VirtualAppRegistry.CORE_SETTINGS -> configStore.update { it.copy(launcherTileHidden = !enabled) }
                    VirtualAppRegistry.CORE_CINEMA -> configStore.update { it.copy(cinemaIconEnabled = enabled) }
                    VirtualAppRegistry.CORE_MUSIC -> configStore.update { it.copy(mediaHubIconEnabled = enabled) }
                    VirtualAppRegistry.CORE_VIDEO -> configStore.update { it.copy(videoIconEnabled = enabled) }
                    VirtualAppRegistry.CORE_HERMES -> configStore.update { it.copy(hermesIconEnabled = enabled) }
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
        subtitle = "AI provider, Core-6 & 13 domain virtual apps, aliases & shortcuts",
        iconKey = "hermes",
        iconTint = SettingsTone.INFO,
        order = 8,
        keywords = listOf("hermes", "ai", "gemini", "virtual", "alias", "shortcut", "pin", "pairing", "qr"),
        groups = listOf(
            SettingsCardGroup(
                id = "hermes_hub",
                title = "Assistant & Pairing",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "open_ares_companion",
                        title = "Ares (Official Hermes App)",
                        summary = if (app.flick.tv.AresCompanionBridge.isInstalled(context)) {
                            "Installed · Hermes Chat opens natively in Ares"
                        } else {
                            "Not installed · Tap to download from GitHub (MIT)"
                        },
                        iconKey = "hermes",
                        iconTint = SettingsTone.PRIMARY,
                        keywords = listOf("ares", "hermes", "companion", "chat", "official"),
                        onClick = {
                            if (!app.flick.tv.AresCompanionBridge.openQuickChatOrFallback(context)) {
                                app.flick.tv.AresCompanionBridge.openInstallPage(context)
                            }
                        },
                    ),
                    SettingsEntry.Action(
                        id = "open_hermes_hub",
                        title = "Open Hermes & Virtual Apps Hub",
                        summary = "Access all 13 interactive Hermes domain apps",
                        iconKey = "hermes",
                        iconTint = SettingsTone.INFO,
                        onClick = onOpenHermes,
                    ),
                    SettingsEntry.Action(
                        id = "open_automations_rules",
                        title = "Automations & Device Rules",
                        summary = "4-tab hub: Device Rules, Launcher, Home Assistant, Hermes & Windows",
                        iconKey = "bolt",
                        iconTint = SettingsTone.TEAL,
                        keywords = listOf("automation", "rules", "xml", "preset", "cron"),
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
                        onSelect = { v -> configStore.update { it.copy(aiAssistantProvider = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "hermes_hub_enabled",
                        title = "Hermes Super App Mode",
                        summary = "Enable unified 13-app workspace inside Hermes tab",
                        checked = cfg.hermesHubEnabled,
                        onCheckedChange = { v -> configStore.update { it.copy(hermesHubEnabled = v) } },
                    ),
                ),
            ),
            SettingsCardGroup(id = "virtual_aliases", title = "Standalone App Icons", entries = aliasEntries),
            SettingsCardGroup(id = "virtual_pins", title = "Pin to Home Screen", entries = pinEntries),
        ),
    )

    val hasUpdate = updateState.phase == UpdatePhase.Available || updateState.phase == UpdatePhase.Ready
    val updateBadge = if (hasUpdate) {
        SettingsBadge("v${updateState.release?.version ?: "New"}", SettingsTone.PRIMARY)
    } else {
        null
    }
    val aboutSection = SettingsSection(
        id = SettingsSchema.SECTION_UPDATES_ABOUT,
        title = "Updates & About",
        subtitle = if (hasUpdate) "Update v${updateState.release?.version.orEmpty()} ready · Installed v${BuildConfig.VERSION_NAME}" else "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${BuildConfig.TARGET_ABI}",
        iconKey = "info",
        iconTint = if (hasUpdate) SettingsTone.PRIMARY else SettingsTone.SUCCESS,
        badge = updateBadge,
        order = 9,
        keywords = listOf("update", "ota", "version", "about", "license", "gpl", "credits", "docs"),
        groups = listOf(
            SettingsCardGroup(
                id = "updates_meta",
                title = "Build, Updates & Credits",
                entries = listOf(
                    SettingsEntry.StatusPill(
                        id = "app_version",
                        title = "Smart Home Launcher",
                        summary = "Package ${BuildConfig.APPLICATION_ID} · GPL-3.0-only · ABI ${BuildConfig.TARGET_ABI}${if (BuildConfig.TV_ONLY) " (TV-only)" else ""}",
                        statusLabel = "v${BuildConfig.VERSION_NAME}",
                        tone = SettingsTone.SUCCESS,
                    ),
                    SettingsEntry.Action(
                        id = "check_updates",
                        title = "In-App OTA Updates",
                        summary = if (hasUpdate) "Update v${updateState.release?.version.orEmpty()} available — download & install directly" else "Check, download & install signed releases directly (${cfg.launcherRepo})",
                        iconKey = "update",
                        iconTint = SettingsTone.INFO,
                        badge = updateBadge ?: SettingsBadge("OTA", SettingsTone.INFO),
                        onClick = onOpenUpdates,
                    ),
                    SettingsEntry.Action(
                        id = "open_credits",
                        title = "Open-Source Credits & Licenses",
                        summary = "View GPL-3.0-only, libmpv, FFmpeg, shaders & font notices",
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
            ),
        ),
    )

    return listOf(hermesSection, aboutSection)
}
