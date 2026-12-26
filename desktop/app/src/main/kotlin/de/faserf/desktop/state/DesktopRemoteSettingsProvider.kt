// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.remotesettings.RemoteDevicePlatform
import de.faserf.remotesettings.RemoteSettingsChoiceOption
import de.faserf.remotesettings.RemoteSettingsEntry
import de.faserf.remotesettings.RemoteSettingsEntryKind
import de.faserf.remotesettings.RemoteSettingsGroup
import de.faserf.remotesettings.RemoteSettingsMutationRequest
import de.faserf.remotesettings.RemoteSettingsMutationResponse
import de.faserf.remotesettings.RemoteSettingsPillar
import de.faserf.remotesettings.RemoteSettingsSchema
import de.faserf.remotesettings.RemoteSettingsSection
import org.json.JSONObject
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicLong

/**
 * Exports the local Windows Desktop's live 5-pillar [RemoteSettingsSchema] and applies
 * safe OS/Launcher/In-App mutations with confirmation gating for destructive power actions.
 */
class DesktopRemoteSettingsProvider(
    private val deviceId: String,
    private val deviceName: String = runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("Windows Desktop"),
    private val launcherVersion: String = "1.0.0",
    private val preferencesProvider: () -> DesktopPreferences,
    private val onUpdatePreferences: ((DesktopPreferences) -> DesktopPreferences) -> Unit,
    private val onSystemAction: (action: String, params: JSONObject) -> JSONObject = { action, params ->
        de.faserf.desktop.windows.WindowsSystemControl.executeAction(action, params)
    },
    private val onOpenMsSettings: (uri: String) -> Boolean = { uri ->
        runCatching {
            if (java.awt.Desktop.isDesktopSupported()) {
                java.awt.Desktop.getDesktop().browse(java.net.URI(uri))
                true
            } else false
        }.getOrDefault(false)
    },
    private val onCheckUpdates: () -> Unit = {},
) {
    private val revision = AtomicLong(1L)

    fun buildSchema(): RemoteSettingsSchema {
        val prefs = preferencesProvider()
        val autostart = runCatching { de.faserf.desktop.windows.WindowsAutostart.isEnabled() }.getOrDefault(false)
        return RemoteSettingsSchema(
            deviceId = deviceId,
            deviceName = deviceName,
            platform = RemoteDevicePlatform.WINDOWS_DESKTOP,
            revision = revision.get(),
            updatedAtEpochMs = System.currentTimeMillis(),
            sections = listOf(
                buildOsSection(autostart),
                buildLauncherSection(prefs),
                buildInAppSection(prefs),
                buildUpdatesSection(prefs),
                buildAboutSection(),
            ),
        )
    }

    fun applyMutation(req: RemoteSettingsMutationRequest): RemoteSettingsMutationResponse {
        val currentSchema = buildSchema()
        val entry = currentSchema.findEntry(req.entryId)
            ?: return RemoteSettingsMutationResponse(
                ok = false,
                requestId = req.requestId,
                targetDeviceId = deviceId,
                entryId = req.entryId,
                revision = revision.get(),
                error = "Unknown setting '${req.entryId}'",
            )
        if (entry.requiresGate() && !req.confirmed) {
            return RemoteSettingsMutationResponse(
                ok = false,
                requestId = req.requestId,
                targetDeviceId = deviceId,
                entryId = req.entryId,
                revision = revision.get(),
                requiresConfirmation = true,
                confirmationPrompt = "Run '${entry.title}' on $deviceName?",
            )
        }
        val err = executeMutation(req)
        if (err != null) {
            return RemoteSettingsMutationResponse(
                ok = false,
                requestId = req.requestId,
                targetDeviceId = deviceId,
                entryId = req.entryId,
                revision = revision.get(),
                error = err,
            )
        }
        val nextRev = revision.incrementAndGet()
        val updatedSchema = buildSchema().copy(revision = nextRev)
        return RemoteSettingsMutationResponse(
            ok = true,
            requestId = req.requestId,
            targetDeviceId = deviceId,
            entryId = req.entryId,
            revision = nextRev,
            updatedEntry = updatedSchema.findEntry(req.entryId),
            updatedSchema = updatedSchema,
        )
    }

    private fun executeMutation(req: RemoteSettingsMutationRequest): String? = runCatching {
        when (req.entryId) {
            "win_volume" -> {
                val res = onSystemAction("volume", JSONObject().put("level", (req.floatValue ?: 50f).toInt().coerceIn(0, 100)))
                if (!res.optBoolean("ok", true)) res.optString("error", "Failed to set volume") else null
            }
            "win_mute" -> {
                val res = onSystemAction("mute", JSONObject().put("muted", req.boolValue ?: false))
                if (!res.optBoolean("ok", true)) res.optString("error", "Failed to set mute") else null
            }
            "win_brightness" -> {
                val res = onSystemAction("brightness", JSONObject().put("level", (req.floatValue ?: 50f).toInt().coerceIn(0, 100)))
                if (!res.optBoolean("ok", true)) res.optString("error", "Failed to set brightness") else null
            }
            "win_autostart" -> {
                if (de.faserf.desktop.windows.WindowsAutostart.setEnabled(req.boolValue == true)) null
                else "Autostart update unsupported on this platform"
            }
            "win_display_off" -> {
                onSystemAction("display_off", JSONObject()); null
            }
            "win_lock" -> { onSystemAction("lock", JSONObject()); null }
            "win_sleep" -> { onSystemAction("sleep", JSONObject()); null }
            "win_shutdown" -> { onSystemAction("shutdown", JSONObject()); null }
            "win_ms_display" -> if (onOpenMsSettings("ms-settings:display")) null else "Failed to open display settings"
            "win_ms_sound" -> if (onOpenMsSettings("ms-settings:sound")) null else "Failed to open sound settings"
            "win_ms_network" -> if (onOpenMsSettings("ms-settings:network")) null else "Failed to open network settings"
            "win_ms_bluetooth" -> if (onOpenMsSettings("ms-settings:bluetooth")) null else "Failed to open bluetooth settings"
            "win_ms_update" -> if (onOpenMsSettings("ms-settings:windowsupdate")) null else "Failed to open Windows Update"
            "hide_unavailable_features" -> {
                onUpdatePreferences { it.copy(hideUnavailableFeatures = req.boolValue ?: it.hideUnavailableFeatures) }; null
            }
            "omnidesk_enabled" -> {
                onUpdatePreferences { it.copy(omnideskEnabled = req.boolValue ?: it.omnideskEnabled) }; null
            }
            "active_preset" -> {
                onUpdatePreferences { it.copy(activePreset = req.stringValue ?: it.activePreset) }; null
            }
            "language_mode" -> {
                onUpdatePreferences { it.copy(language = req.stringValue ?: it.language) }; null
            }
            "media_hub_url" -> {
                onUpdatePreferences { it.copy(mediaHubBaseUrl = req.stringValue ?: it.mediaHubBaseUrl) }; null
            }
            "seerr_url" -> {
                onUpdatePreferences { it.copy(seerrBaseUrl = req.stringValue ?: it.seerrBaseUrl) }; null
            }
            "update_channel" -> {
                val prev = de.faserf.desktop.updates.DesktopUpdateChannel.fromWire(preferencesProvider().updateChannel)
                val next = de.faserf.desktop.updates.DesktopUpdateChannel.fromWire(req.stringValue)
                val nextInterval = de.faserf.desktop.updates.DesktopUpdateLogic.effectiveIntervalForChannelChange(
                    previous = prev,
                    next = next,
                    currentIntervalHours = preferencesProvider().updateCheckIntervalHours,
                )
                onUpdatePreferences { it.copy(updateChannel = next.wire, updateCheckIntervalHours = nextInterval) }
                null
            }
            "update_check_interval_hours" -> {
                val hrs = req.stringValue?.toIntOrNull() ?: req.floatValue?.toInt() ?: 24
                val norm = if (hrs in de.faserf.desktop.updates.DesktopUpdateLogic.ALLOWED_INTERVAL_HOURS) hrs else 24
                onUpdatePreferences { it.copy(updateCheckIntervalHours = norm) }
                null
            }
            "update_auto_policy" -> {
                val pol = de.faserf.desktop.updates.DesktopAutoUpdatePolicy.fromWire(req.stringValue)
                onUpdatePreferences { it.copy(updateAutoPolicy = pol.wire) }
                null
            }
            "update_silent_install" -> {
                onUpdatePreferences { it.copy(updateSilentInstall = req.boolValue ?: it.updateSilentInstall) }
                null
            }
            "updates_check_now" -> { onCheckUpdates(); null }
            else -> "Unsupported Windows setting '${req.entryId}'"
        }
    }.getOrElse { it.message ?: "Mutation error" }

    private fun buildOsSection(autostart: Boolean): RemoteSettingsSection = RemoteSettingsSection(
        id = "os_settings",
        title = "Windows Settings",
        pillar = RemoteSettingsPillar.OS_SETTINGS,
        iconKey = "android_settings",
        iconTint = "INFO",
        order = 0,
        groups = listOf(
            RemoteSettingsGroup(
                id = "win_live_controls",
                title = "System Controls",
                entries = listOf(
                    RemoteSettingsEntry("win_volume", RemoteSettingsEntryKind.SLIDER, "Master Volume", value = 50f, min = 0f, max = 100f, steps = 20, unit = "%"),
                    RemoteSettingsEntry("win_mute", RemoteSettingsEntryKind.TOGGLE, "Mute Audio", checked = false),
                    RemoteSettingsEntry("win_brightness", RemoteSettingsEntryKind.SLIDER, "Display Brightness", value = 70f, min = 0f, max = 100f, steps = 20, unit = "%"),
                    RemoteSettingsEntry("win_autostart", RemoteSettingsEntryKind.TOGGLE, "Launch at Windows Login", checked = autostart),
                ),
            ),
            RemoteSettingsGroup(
                id = "win_power_and_pages",
                title = "Power & Windows Pages",
                entries = listOf(
                    RemoteSettingsEntry("win_display_off", RemoteSettingsEntryKind.OS_ACTION, "Turn Off Display"),
                    RemoteSettingsEntry("win_lock", RemoteSettingsEntryKind.OS_ACTION, "Lock PC", destructive = true, requiresConfirmation = true),
                    RemoteSettingsEntry("win_sleep", RemoteSettingsEntryKind.OS_ACTION, "Sleep PC", destructive = true, requiresConfirmation = true),
                    RemoteSettingsEntry("win_shutdown", RemoteSettingsEntryKind.OS_ACTION, "Shut Down PC", destructive = true, requiresConfirmation = true),
                    RemoteSettingsEntry("win_ms_display", RemoteSettingsEntryKind.OS_ACTION, "Display Settings", opensOnTargetDevice = true),
                    RemoteSettingsEntry("win_ms_sound", RemoteSettingsEntryKind.OS_ACTION, "Sound Settings", opensOnTargetDevice = true),
                    RemoteSettingsEntry("win_ms_network", RemoteSettingsEntryKind.OS_ACTION, "Network Settings", opensOnTargetDevice = true),
                    RemoteSettingsEntry("win_ms_bluetooth", RemoteSettingsEntryKind.OS_ACTION, "Bluetooth Settings", opensOnTargetDevice = true),
                    RemoteSettingsEntry("win_ms_update", RemoteSettingsEntryKind.OS_ACTION, "Windows Update", opensOnTargetDevice = true),
                ),
            ),
        ),
    )

    private fun buildLauncherSection(prefs: DesktopPreferences): RemoteSettingsSection = RemoteSettingsSection(
        id = "launcher_settings",
        title = "Launcher Settings",
        pillar = RemoteSettingsPillar.LAUNCHER_SETTINGS,
        iconKey = "launcher",
        iconTint = "PRIMARY",
        order = 1,
        groups = listOf(
            RemoteSettingsGroup(
                id = "desktop_launcher",
                title = "Layout & Behavior",
                entries = listOf(
                    RemoteSettingsEntry(
                        "active_preset", RemoteSettingsEntryKind.SINGLE_CHOICE, "Configuration Preset",
                        selectedId = prefs.activePreset,
                        options = listOf(
                            RemoteSettingsChoiceOption("minimal_standalone", "Minimal Standalone"),
                            RemoteSettingsChoiceOption("default", "Default"),
                            RemoteSettingsChoiceOption("faserf_default", "FaserF Default"),
                        ),
                    ),
                    RemoteSettingsEntry("hide_unavailable_features", RemoteSettingsEntryKind.TOGGLE, "Hide Unavailable Sidebar Items", checked = prefs.hideUnavailableFeatures),
                    RemoteSettingsEntry("omnidesk_enabled", RemoteSettingsEntryKind.TOGGLE, "Enable OmniDesk Hardware Sidecar", checked = prefs.omnideskEnabled),
                    RemoteSettingsEntry(
                        "language_mode", RemoteSettingsEntryKind.SINGLE_CHOICE, "Language",
                        selectedId = prefs.language,
                        options = listOf(
                            RemoteSettingsChoiceOption("system", "System"),
                            RemoteSettingsChoiceOption("en", "English"),
                            RemoteSettingsChoiceOption("de", "Deutsch"),
                        ),
                    ),
                ),
            ),
        ),
    )

    private fun buildInAppSection(prefs: DesktopPreferences): RemoteSettingsSection = RemoteSettingsSection(
        id = "in_app_settings",
        title = "In-App Settings",
        pillar = RemoteSettingsPillar.IN_APP_SETTINGS,
        iconKey = "apps",
        iconTint = "TEAL",
        order = 2,
        groups = listOf(
            RemoteSettingsGroup(
                id = "services",
                title = "Connected Services",
                entries = listOf(
                    RemoteSettingsEntry("media_hub_url", RemoteSettingsEntryKind.TEXT_INPUT, "Media Hub URL", textValue = prefs.mediaHubBaseUrl),
                    RemoteSettingsEntry("seerr_url", RemoteSettingsEntryKind.TEXT_INPUT, "Seerr URL", textValue = prefs.seerrBaseUrl),
                ),
            ),
        ),
    )

    private fun buildUpdatesSection(prefs: DesktopPreferences): RemoteSettingsSection = RemoteSettingsSection(
        id = "updates",
        title = "Updates",
        pillar = RemoteSettingsPillar.UPDATES,
        iconKey = "update",
        iconTint = "INFO",
        order = 3,
        groups = listOf(
            RemoteSettingsGroup(
                id = "upd",
                title = "Desktop Launcher Updater",
                entries = listOf(
                    RemoteSettingsEntry(
                        "update_channel", RemoteSettingsEntryKind.SINGLE_CHOICE, "Update Channel",
                        selectedId = prefs.updateChannel.ifBlank { "stable" },
                        options = listOf(
                            RemoteSettingsChoiceOption("stable", "Stable"),
                            RemoteSettingsChoiceOption("beta", "Beta"),
                            RemoteSettingsChoiceOption("dev", "Dev (auto 4h)"),
                        ),
                    ),
                    RemoteSettingsEntry(
                        "update_check_interval_hours", RemoteSettingsEntryKind.SINGLE_CHOICE, "Check Interval",
                        selectedId = prefs.updateCheckIntervalHours.toString(),
                        options = listOf(
                            RemoteSettingsChoiceOption("4", "Every 4 hours"),
                            RemoteSettingsChoiceOption("6", "Every 6 hours"),
                            RemoteSettingsChoiceOption("12", "Every 12 hours"),
                            RemoteSettingsChoiceOption("24", "Every 24 hours"),
                            RemoteSettingsChoiceOption("0", "Manual only"),
                        ),
                    ),
                    RemoteSettingsEntry(
                        "update_auto_policy", RemoteSettingsEntryKind.SINGLE_CHOICE, "Auto-Update Policy",
                        selectedId = prefs.updateAutoPolicy.ifBlank { "check_notify" },
                        options = listOf(
                            RemoteSettingsChoiceOption("check_notify", "Check & Notify"),
                            RemoteSettingsChoiceOption("background_download", "Background Download"),
                            RemoteSettingsChoiceOption("auto_install", "Full Auto-Update"),
                        ),
                    ),
                    RemoteSettingsEntry("update_silent_install", RemoteSettingsEntryKind.TOGGLE, "Silent Install", checked = prefs.updateSilentInstall),
                    RemoteSettingsEntry("update_feed_status", RemoteSettingsEntryKind.STATUS_PILL, "Source", statusLabel = prefs.updateFeedUrl.ifBlank { prefs.updateCustomRepo.ifBlank { "GitHub Releases" } }),
                    RemoteSettingsEntry("updates_check_now", RemoteSettingsEntryKind.ACTION, "Check for Updates Now"),
                ),
            ),
        ),
    )

    private fun buildAboutSection(): RemoteSettingsSection = RemoteSettingsSection(
        id = "about",
        title = "About",
        pillar = RemoteSettingsPillar.ABOUT,
        iconKey = "info",
        iconTint = "DEFAULT",
        order = 4,
        groups = listOf(
            RemoteSettingsGroup(
                id = "info",
                title = "System Information",
                entries = listOf(
                    RemoteSettingsEntry("about_host", RemoteSettingsEntryKind.STATUS_PILL, "Host", statusLabel = deviceName),
                    RemoteSettingsEntry("about_os", RemoteSettingsEntryKind.STATUS_PILL, "OS", statusLabel = System.getProperty("os.name").orEmpty()),
                    RemoteSettingsEntry("about_version", RemoteSettingsEntryKind.STATUS_PILL, "Launcher Version", statusLabel = launcherVersion),
                ),
            ),
        ),
    )
}
