// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import app.flick.tv.BuildConfig
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.TuningConfigStore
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
import java.util.concurrent.atomic.AtomicLong

/**
 * Exports the local Android device's live 5-pillar [RemoteSettingsSchema] and applies
 * safe OS/Launcher/In-App mutations with confirmation gating for destructive actions.
 */
class AndroidRemoteSettingsProvider(
    private val context: Context,
    private val configStore: EcosystemConfigStore,
    private val tuningStore: TuningConfigStore? = null,
    private val isTv: Boolean = false,
    private val onCheckUpdates: () -> Unit = {},
) {
    private val revision = AtomicLong(1L)

    fun currentPlatform(): RemoteDevicePlatform =
        if (isTv) RemoteDevicePlatform.ANDROID_TV else RemoteDevicePlatform.ANDROID_PHONE

    fun buildSchema(): RemoteSettingsSchema {
        val cfg = configStore.current
        val deviceName = resolveDeviceName(cfg)
        return RemoteSettingsSchema(
            deviceId = cfg.deviceId.ifBlank { Build.MODEL.orEmpty().ifBlank { "android" } },
            deviceName = deviceName,
            platform = currentPlatform(),
            revision = revision.get(),
            updatedAtEpochMs = System.currentTimeMillis(),
            sections = listOf(
                buildOsSection(),
                buildLauncherSection(cfg),
                buildInAppSection(cfg),
                buildUpdatesSection(cfg),
                buildAboutSection(cfg, deviceName),
            ),
        )
    }

    fun applyMutation(req: RemoteSettingsMutationRequest): RemoteSettingsMutationResponse {
        val currentSchema = buildSchema()
        val entry = currentSchema.findEntry(req.entryId)
            ?: return RemoteSettingsMutationResponse(
                ok = false,
                requestId = req.requestId,
                targetDeviceId = currentSchema.deviceId,
                entryId = req.entryId,
                revision = revision.get(),
                error = "Unknown setting '${req.entryId}'",
            )
        if (entry.requiresGate() && !req.confirmed) {
            return RemoteSettingsMutationResponse(
                ok = false,
                requestId = req.requestId,
                targetDeviceId = currentSchema.deviceId,
                entryId = req.entryId,
                revision = revision.get(),
                requiresConfirmation = true,
                confirmationPrompt = "Run '${entry.title}' on ${currentSchema.deviceName}?",
            )
        }
        val err = executeMutation(req)
        if (err != null) {
            return RemoteSettingsMutationResponse(
                ok = false,
                requestId = req.requestId,
                targetDeviceId = currentSchema.deviceId,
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
            targetDeviceId = updatedSchema.deviceId,
            entryId = req.entryId,
            revision = nextRev,
            updatedEntry = updatedSchema.findEntry(req.entryId),
            updatedSchema = updatedSchema,
        )
    }

    private fun executeMutation(req: RemoteSettingsMutationRequest): String? = try {
        when (req.entryId) {
            "os_media_volume" -> {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    ?: return "AudioManager unavailable"
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val pct = (req.floatValue ?: 50f).coerceIn(0f, 100f)
                val target = kotlin.math.round((pct / 100f) * max).toInt()
                am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                null
            }
            "os_mute" -> {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    ?: return "AudioManager unavailable"
                val mute = req.boolValue ?: false
                am.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE,
                    0,
                )
                null
            }
            "os_brightness" -> {
                if (!Settings.System.canWrite(context)) return "WRITE_SETTINGS permission required on target device"
                val pct = (req.floatValue ?: 50f).coerceIn(1f, 100f)
                val raw = kotlin.math.round((pct / 100f) * 255f).toInt().coerceIn(1, 255)
                Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, raw)
                null
            }
            "os_dnd" -> {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    ?: return "NotificationManager unavailable"
                if (!nm.isNotificationPolicyAccessGranted) return "DND access permission required on target device"
                nm.setInterruptionFilter(
                    if (req.boolValue == true) NotificationManager.INTERRUPTION_FILTER_NONE
                    else NotificationManager.INTERRUPTION_FILTER_ALL,
                )
                null
            }
            "os_auto_rotate" -> {
                if (!Settings.System.canWrite(context)) return "WRITE_SETTINGS permission required on target device"
                Settings.System.putInt(
                    context.contentResolver,
                    Settings.System.ACCELEROMETER_ROTATION,
                    if (req.boolValue == true) 1 else 0,
                )
                null
            }
            "os_screen_timeout" -> {
                if (!Settings.System.canWrite(context)) return "WRITE_SETTINGS permission required on target device"
                val ms = req.stringValue?.toIntOrNull() ?: return "Invalid timeout value"
                Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, ms)
                null
            }
            "os_open_settings" -> launchOsIntent(Settings.ACTION_SETTINGS)
            "os_open_wifi" -> launchOsIntent(Settings.ACTION_WIFI_SETTINGS)
            "os_open_bluetooth" -> launchOsIntent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "os_open_display" -> launchOsIntent(Settings.ACTION_DISPLAY_SETTINGS)
            "os_open_apps" -> launchOsIntent(Settings.ACTION_APPLICATION_SETTINGS)
            "os_reboot" -> {
                Runtime.getRuntime().exec(arrayOf("su", "-c", "reboot"))
                null
            }
            "dynamic_color_enabled" -> { configStore.update { it.copy(dynamicColorEnabled = req.boolValue ?: it.dynamicColorEnabled) }; null }
            "apps_only_mode" -> { configStore.update { it.copy(appsOnlyMode = req.boolValue ?: it.appsOnlyMode) }; null }
            "launcher_soundscapes_enabled" -> { configStore.update { it.copy(launcherSoundscapesEnabled = req.boolValue ?: it.launcherSoundscapesEnabled) }; null }
            "launcher_soundscape_volume_pct" -> { configStore.update { it.copy(launcherSoundscapeVolumePct = (req.floatValue ?: 50f).toInt().coerceIn(0, 100)) }; null }
            "media_hub_native_enabled" -> { configStore.update { it.copy(mediaHubNativeEnabled = req.boolValue ?: it.mediaHubNativeEnabled) }; null }
            "sponsorblock_enabled" -> { configStore.update { it.copy(sponsorBlockEnabled = req.boolValue ?: it.sponsorBlockEnabled) }; null }
            "gapless_preload" -> { configStore.update { it.copy(gaplessPreload = req.boolValue ?: it.gaplessPreload) }; null }
            "normalize_volume" -> { configStore.update { it.copy(normalizeVolume = req.boolValue ?: it.normalizeVolume) }; null }
            "streaming_hub_enabled" -> { configStore.update { it.copy(streamingHubEnabled = req.boolValue ?: it.streamingHubEnabled) }; null }
            "messaging_hub_enabled" -> { configStore.update { it.copy(messagingHubEnabled = req.boolValue ?: it.messagingHubEnabled) }; null }
            "messaging_tv_privacy_mode" -> { configStore.update { it.copy(messagingTvPrivacyMode = req.boolValue ?: it.messagingTvPrivacyMode) }; null }
            "app_store_enabled" -> { configStore.update { it.copy(appStoreEnabled = req.boolValue ?: it.appStoreEnabled) }; null }
            "google_home_enabled" -> { configStore.update { it.copy(googleHomeEnabled = req.boolValue ?: it.googleHomeEnabled) }; null }
            "hermes_hub_enabled" -> { configStore.update { it.copy(hermesHubEnabled = req.boolValue ?: it.hermesHubEnabled) }; null }
            "plugin_auto_sync_enabled" -> { configStore.update { it.copy(pluginAutoSyncEnabled = req.boolValue ?: it.pluginAutoSyncEnabled) }; null }
            "update_wifi_only" -> { configStore.update { it.copy(updateWifiOnly = req.boolValue ?: it.updateWifiOnly) }; null }
            "update_channel" -> {
                val ota = app.flick.tv.updates.LauncherOtaSettings(context)
                val ch = app.flick.tv.updates.LauncherOtaPolicyRules.normalizeChannel(req.stringValue)
                ota.setChannel(ch)
                configStore.update { it.copy(updateChannel = ch.wire) }
                app.flick.tv.updates.LauncherOtaScheduler.reschedule(context)
                null
            }
            "update_check_interval_hours" -> {
                val ota = app.flick.tv.updates.LauncherOtaSettings(context)
                val hours = req.stringValue?.toIntOrNull() ?: req.floatValue?.toInt() ?: ota.checkIntervalHours
                ota.checkIntervalHours = hours
                app.flick.tv.updates.LauncherOtaScheduler.reschedule(context)
                null
            }
            "update_auto_policy" -> {
                val ota = app.flick.tv.updates.LauncherOtaSettings(context)
                ota.autoUpdatePolicy = app.flick.tv.updates.LauncherAutoUpdatePolicy.fromWire(req.stringValue)
                null
            }
            "update_silent_install" -> {
                val ota = app.flick.tv.updates.LauncherOtaSettings(context)
                ota.silentInstallEnabled = req.boolValue ?: ota.silentInstallEnabled
                null
            }
            "updates_check_now" -> { onCheckUpdates(); null }
            "ambilight_room_profile" -> {
                val store = tuningStore ?: return "TuningStore unavailable"
                store.update { it.copy(ambilightRoomProfile = req.stringValue ?: it.ambilightRoomProfile) }
                null
            }
            else -> "Unsupported setting '${req.entryId}'"
        }
    } catch (sec: SecurityException) {
        "Permission required on target device: ${sec.message}"
    } catch (err: Exception) {
        err.message ?: "Failed to apply setting"
    }

    private fun launchOsIntent(action: String): String? = runCatching {
        context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.exceptionOrNull()?.message

    private fun buildOsSection(): RemoteSettingsSection {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val maxVol = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
        val curVolPct = ((am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 7) * 100f) / maxVol
        val muted = runCatching { am?.isStreamMute(AudioManager.STREAM_MUSIC) == true }.getOrDefault(false)
        val brightnessPct = runCatching {
            (Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) * 100f) / 255f
        }.getOrDefault(50f)
        val autoRotate = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION) == 1
        }.getOrDefault(false)
        val dnd = runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE
        }.getOrDefault(false)
        val timeoutMs = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT)
        }.getOrDefault(60_000)

        return RemoteSettingsSection(
            id = "os_settings",
            title = if (isTv) "Android TV Settings" else "Android Settings",
            pillar = RemoteSettingsPillar.OS_SETTINGS,
            iconKey = "android_settings",
            iconTint = "INFO",
            order = 0,
            groups = listOf(
                RemoteSettingsGroup(
                    id = "os_controls",
                    title = "Live System Controls",
                    entries = listOf(
                        RemoteSettingsEntry("os_media_volume", RemoteSettingsEntryKind.SLIDER, "Media Volume", value = curVolPct, min = 0f, max = 100f, steps = 20, unit = "%", iconKey = "volume"),
                        RemoteSettingsEntry("os_mute", RemoteSettingsEntryKind.TOGGLE, "Mute Audio", checked = muted, iconKey = "volume"),
                        RemoteSettingsEntry("os_brightness", RemoteSettingsEntryKind.SLIDER, "Screen Brightness", value = brightnessPct, min = 1f, max = 100f, steps = 20, unit = "%", iconKey = "brightness"),
                        RemoteSettingsEntry("os_dnd", RemoteSettingsEntryKind.TOGGLE, "Do Not Disturb", checked = dnd, iconKey = "shield"),
                        RemoteSettingsEntry("os_auto_rotate", RemoteSettingsEntryKind.TOGGLE, "Auto-Rotate", checked = autoRotate, iconKey = "display"),
                        RemoteSettingsEntry(
                            "os_screen_timeout", RemoteSettingsEntryKind.SINGLE_CHOICE, "Screen Timeout",
                            selectedId = timeoutMs.toString(),
                            options = listOf(
                                RemoteSettingsChoiceOption("30000", "30 seconds"),
                                RemoteSettingsChoiceOption("60000", "1 minute"),
                                RemoteSettingsChoiceOption("300000", "5 minutes"),
                                RemoteSettingsChoiceOption("1800000", "30 minutes"),
                            ),
                        ),
                    ),
                ),
                RemoteSettingsGroup(
                    id = "os_deep_links",
                    title = "System Pages & Power",
                    entries = listOf(
                        RemoteSettingsEntry("os_open_wifi", RemoteSettingsEntryKind.OS_ACTION, "Wi-Fi", opensOnTargetDevice = true, iconKey = "wifi"),
                        RemoteSettingsEntry("os_open_bluetooth", RemoteSettingsEntryKind.OS_ACTION, "Bluetooth", opensOnTargetDevice = true, iconKey = "bluetooth"),
                        RemoteSettingsEntry("os_open_display", RemoteSettingsEntryKind.OS_ACTION, "Display", opensOnTargetDevice = true, iconKey = "display"),
                        RemoteSettingsEntry("os_open_apps", RemoteSettingsEntryKind.OS_ACTION, "Apps", opensOnTargetDevice = true, iconKey = "apps"),
                        RemoteSettingsEntry("os_open_settings", RemoteSettingsEntryKind.OS_ACTION, "Android System Settings", opensOnTargetDevice = true, iconKey = "android_settings"),
                        RemoteSettingsEntry("os_reboot", RemoteSettingsEntryKind.OS_ACTION, "Reboot Device", destructive = true, requiresConfirmation = true, iconKey = "power"),
                    ),
                ),
            ),
        )
    }

    private fun buildLauncherSection(cfg: FaserfRuntimeConfig): RemoteSettingsSection = RemoteSettingsSection(
        id = "launcher_settings",
        title = "Launcher Settings",
        pillar = RemoteSettingsPillar.LAUNCHER_SETTINGS,
        iconKey = "launcher",
        iconTint = "PRIMARY",
        order = 1,
        groups = listOf(
            RemoteSettingsGroup(
                id = "launcher_core",
                title = "Appearance & Behavior",
                entries = listOf(
                    RemoteSettingsEntry("dynamic_color_enabled", RemoteSettingsEntryKind.TOGGLE, "Material You Dynamic Color", checked = cfg.dynamicColorEnabled, iconKey = "palette"),
                    RemoteSettingsEntry("apps_only_mode", RemoteSettingsEntryKind.TOGGLE, "Apps-Only Mode", checked = cfg.appsOnlyMode, iconKey = "apps"),
                    RemoteSettingsEntry("launcher_soundscapes_enabled", RemoteSettingsEntryKind.TOGGLE, "Launcher Soundscapes", checked = cfg.launcherSoundscapesEnabled, iconKey = "music"),
                    RemoteSettingsEntry("launcher_soundscape_volume_pct", RemoteSettingsEntryKind.SLIDER, "Soundscape Volume", value = cfg.launcherSoundscapeVolumePct.toFloat(), min = 0f, max = 100f, unit = "%"),
                    RemoteSettingsEntry(
                        "ambilight_room_profile", RemoteSettingsEntryKind.SINGLE_CHOICE, "Ambilight Profile",
                        selectedId = tuningStore?.current?.ambilightRoomProfile ?: "default",
                        options = listOf(
                            RemoteSettingsChoiceOption("default", "Default"),
                            RemoteSettingsChoiceOption("cinema", "Cinema"),
                            RemoteSettingsChoiceOption("relaxed", "Relaxed"),
                        ),
                    ),
                ),
            ),
        ),
    )

    private fun buildInAppSection(cfg: FaserfRuntimeConfig): RemoteSettingsSection = RemoteSettingsSection(
        id = "in_app_settings",
        title = "In-App Settings",
        pillar = RemoteSettingsPillar.IN_APP_SETTINGS,
        iconKey = "apps",
        iconTint = "TEAL",
        order = 2,
        groups = listOf(
            RemoteSettingsGroup(
                id = "modules",
                title = "Media, Smart Home & Modules",
                entries = listOf(
                    RemoteSettingsEntry("media_hub_native_enabled", RemoteSettingsEntryKind.TOGGLE, "Media Hub Native", checked = cfg.mediaHubNativeEnabled),
                    RemoteSettingsEntry("sponsorblock_enabled", RemoteSettingsEntryKind.TOGGLE, "SponsorBlock", checked = cfg.sponsorBlockEnabled),
                    RemoteSettingsEntry("gapless_preload", RemoteSettingsEntryKind.TOGGLE, "Gapless Playback Preload", checked = cfg.gaplessPreload),
                    RemoteSettingsEntry("normalize_volume", RemoteSettingsEntryKind.TOGGLE, "Normalize Volume", checked = cfg.normalizeVolume),
                    RemoteSettingsEntry("streaming_hub_enabled", RemoteSettingsEntryKind.TOGGLE, "Streaming Hub", checked = cfg.streamingHubEnabled),
                    RemoteSettingsEntry("messaging_hub_enabled", RemoteSettingsEntryKind.TOGGLE, "Messaging Hub", checked = cfg.messagingHubEnabled),
                    RemoteSettingsEntry("messaging_tv_privacy_mode", RemoteSettingsEntryKind.TOGGLE, "TV Chat Privacy Mode", checked = cfg.messagingTvPrivacyMode),
                    RemoteSettingsEntry("app_store_enabled", RemoteSettingsEntryKind.TOGGLE, "App Store", checked = cfg.appStoreEnabled),
                    RemoteSettingsEntry("google_home_enabled", RemoteSettingsEntryKind.TOGGLE, "Google Home", checked = cfg.googleHomeEnabled),
                    RemoteSettingsEntry("hermes_hub_enabled", RemoteSettingsEntryKind.TOGGLE, "Hermes Hub", checked = cfg.hermesHubEnabled),
                    RemoteSettingsEntry("plugin_auto_sync_enabled", RemoteSettingsEntryKind.TOGGLE, "Plugin Auto-Sync", checked = cfg.pluginAutoSyncEnabled),
                ),
            ),
        ),
    )

    private fun buildUpdatesSection(cfg: FaserfRuntimeConfig): RemoteSettingsSection {
        val ota = app.flick.tv.updates.LauncherOtaSettings(context)
        return RemoteSettingsSection(
            id = "updates",
            title = "Updates",
            pillar = RemoteSettingsPillar.UPDATES,
            iconKey = "update",
            iconTint = "INFO",
            order = 3,
            groups = listOf(
                RemoteSettingsGroup(
                    id = "upd",
                    title = "Update Preferences",
                    entries = listOf(
                        RemoteSettingsEntry(
                            "update_channel", RemoteSettingsEntryKind.SINGLE_CHOICE, "Update Channel",
                            selectedId = ota.channel.wire,
                            options = listOf(
                                RemoteSettingsChoiceOption("stable", "Stable"),
                                RemoteSettingsChoiceOption("beta", "Beta"),
                                RemoteSettingsChoiceOption("dev", "Dev (auto 4h)"),
                            ),
                        ),
                        RemoteSettingsEntry(
                            "update_check_interval_hours", RemoteSettingsEntryKind.SINGLE_CHOICE, "Check Interval",
                            selectedId = ota.checkIntervalHours.toString(),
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
                            selectedId = ota.autoUpdatePolicy.wire,
                            options = listOf(
                                RemoteSettingsChoiceOption("check_notify", "Check & Notify"),
                                RemoteSettingsChoiceOption("background_download", "Background Download"),
                                RemoteSettingsChoiceOption("auto_install", "Full Auto-Update"),
                            ),
                        ),
                        RemoteSettingsEntry("update_silent_install", RemoteSettingsEntryKind.TOGGLE, "Silent Install (Shizuku/Root)", checked = ota.silentInstallEnabled),
                        RemoteSettingsEntry("update_wifi_only", RemoteSettingsEntryKind.TOGGLE, "Wi-Fi Only Downloads", checked = cfg.updateWifiOnly),
                        RemoteSettingsEntry("updates_check_now", RemoteSettingsEntryKind.ACTION, "Check for Updates Now", iconKey = "update"),
                    ),
                ),
            ),
        )
    }

    private fun buildAboutSection(cfg: FaserfRuntimeConfig, deviceName: String): RemoteSettingsSection = RemoteSettingsSection(
        id = "about",
        title = "About",
        pillar = RemoteSettingsPillar.ABOUT,
        iconKey = "info",
        iconTint = "DEFAULT",
        order = 4,
        groups = listOf(
            RemoteSettingsGroup(
                id = "info",
                title = "Device Information",
                entries = listOf(
                    RemoteSettingsEntry("about_device", RemoteSettingsEntryKind.STATUS_PILL, "Device", statusLabel = deviceName),
                    RemoteSettingsEntry("about_os", RemoteSettingsEntryKind.STATUS_PILL, "Android Version", statusLabel = Build.VERSION.RELEASE ?: "unknown"),
                    RemoteSettingsEntry("about_launcher", RemoteSettingsEntryKind.STATUS_PILL, "Launcher Version", statusLabel = BuildConfig.VERSION_NAME),
                    RemoteSettingsEntry("about_ha", RemoteSettingsEntryKind.STATUS_PILL, "Home Assistant", statusLabel = if (cfg.haConfigured) "Connected" else "Not configured"),
                ),
            ),
        ),
    )

    private fun resolveDeviceName(cfg: FaserfRuntimeConfig): String =
        if (!isTv && cfg.deviceName.equals("Android TV", ignoreCase = true)) {
            Build.MODEL.orEmpty().ifBlank { "Android Phone" }
        } else {
            cfg.deviceName.ifBlank { Build.MODEL.orEmpty().ifBlank { "Android Device" } }
        }
}
