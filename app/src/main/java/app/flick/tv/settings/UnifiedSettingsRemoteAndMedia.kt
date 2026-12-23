// SPDX-License-Identifier: MIT
package app.flick.tv.settings

import de.faserf.common.EcosystemConfigStore
import de.faserf.common.TuningConfigStore
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsSchema
import de.faserf.settingsui.SettingsSection
import de.faserf.settingsui.SettingsTone

/** Section 3 (Remote Control / Tellyscope) and Section 4 (Media Hub / Revera). */
internal fun buildRemoteAndMediaSections(
    mutator: SettingsMutator,
    tuningStore: TuningConfigStore,
    ambilightStatusText: String,
    onOpenRemote: () -> Unit,
    onOpenMediaHub: () -> Unit,
    onAmbilightCalibrate: () -> Unit,
    onAmbilightRestore: () -> Unit,
): List<SettingsSection> {
    val cfg = mutator.cfg
    val tuning = tuningStore.current

    val remoteSection = SettingsSection(
        id = SettingsSchema.SECTION_TV_REMOTE,
        title = "Remote Control (Tellyscope)",
        subtitle = "Companion server, loopback ADB, haptics & Ambilight",
        iconKey = "tv_remote",
        iconTint = SettingsTone.TEAL,
        order = 2,
        keywords = listOf("remote", "tellyscope", "adb", "debloat", "haptics", "ambilight", "wol"),
        groups = listOf(
            SettingsCardGroup(
                id = "remote_controls",
                title = "Companion & ADB",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "open_tellyscope",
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
                        onCheckedChange = { v -> mutator.patch("local_adb_enabled", v) { it.copy(localAdbEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "remote_haptics",
                        title = "Haptic Feedback on Remote Keys",
                        summary = "Vibrate on D-Pad, touchpad & volume taps",
                        checked = cfg.phoneRemoteHaptics,
                        onCheckedChange = { v -> mutator.patch("phone_remote_haptics", v) { it.copy(phoneRemoteHaptics = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "forward_notifications",
                        title = "Forward Phone Notifications to TV",
                        summary = "Display selected alerts softly over playback",
                        checked = cfg.forwardPhoneNotificationsToTv,
                        onCheckedChange = { v -> mutator.patch("forward_phone_notifications", v) { it.copy(forwardPhoneNotificationsToTv = v) } },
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
                        available = cfg.haConfigured,
                        unavailableReason = if (!cfg.haConfigured) "Home Assistant not configured" else null,
                        onCheckedChange = { v -> tuningStore.update { it.copy(ambilightEnabled = v) } },
                    ),
                    SettingsEntry.Action(
                        id = "ambilight_calibrate",
                        title = "Calibrate Ambilight Zones",
                        summary = "Sample screen edge mapping against Home Assistant lights",
                        available = cfg.haConfigured,
                        unavailableReason = if (!cfg.haConfigured) "Home Assistant not configured" else null,
                        onClick = onAmbilightCalibrate,
                    ),
                    SettingsEntry.Action(
                        id = "ambilight_restore",
                        title = "Restore Lights & Pause",
                        summary = "Return strip lights to pre-capture state",
                        available = cfg.haConfigured,
                        unavailableReason = if (!cfg.haConfigured) "Home Assistant not configured" else null,
                        onClick = onAmbilightRestore,
                    ),
                ),
            ),
        ),
    )

    val mediaSection = SettingsSection(
        id = SettingsSchema.SECTION_MEDIA_HUB,
        title = "Media Hub (Revera)",
        subtitle = "Native player, video engine, crossfade, SponsorBlock & lyrics",
        iconKey = "media_hub",
        iconTint = SettingsTone.PURPLE,
        order = 3,
        available = cfg.mediaHubNativeEnabled || cfg.mediaHubConfigured,
        unavailableReason = if (!cfg.mediaHubNativeEnabled && !cfg.mediaHubConfigured) "Not configured" else null,
        keywords = listOf("media", "revera", "music", "jellyfin", "seerr", "crossfade", "sponsorblock", "lyrics"),
        groups = listOf(
            SettingsCardGroup(
                id = "media_core",
                title = "Playback & Integration",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "open_media_hub",
                        title = "Open Media Hub",
                        summary = "Movies, shows, music library, radio & requests",
                        iconKey = "media_hub",
                        iconTint = SettingsTone.PURPLE,
                        onClick = onOpenMediaHub,
                    ),
                    SettingsEntry.Toggle(
                        id = "media_native",
                        title = "Native Media Hub Engine",
                        summary = "Use built-in Media3 player & audio queue",
                        checked = cfg.mediaHubNativeEnabled,
                        onCheckedChange = { v -> mutator.patch("media_hub_native_enabled", v) { it.copy(mediaHubNativeEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "media_tab",
                        title = "Show Music Tab on TV Home",
                        checked = cfg.mediaHubTabEnabled,
                        onCheckedChange = { v -> mutator.patch("media_hub_tab_enabled", v) { it.copy(mediaHubTabEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "media_miniplayer",
                        title = "Floating Mini Player",
                        checked = cfg.mediaHubMiniPlayerEnabled,
                        onCheckedChange = { v -> mutator.patch("media_hub_mini_player_enabled", v) { it.copy(mediaHubMiniPlayerEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "media_lyrics",
                        title = "Screensaver Synced Lyrics",
                        checked = cfg.mediaHubScreensaverLyricsEnabled,
                        onCheckedChange = { v -> mutator.patch("media_hub_screensaver_lyrics_enabled", v) { it.copy(mediaHubScreensaverLyricsEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "media_cover_ambi",
                        title = "Cover-Art Ambilight",
                        checked = cfg.mediaHubCoverAmbilightEnabled,
                        onCheckedChange = { v -> mutator.patch("media_hub_cover_ambilight_enabled", v) { it.copy(mediaHubCoverAmbilightEnabled = v) } },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "video_player_mode",
                        title = "Video Player Mode",
                        selectedId = cfg.mediaHubVideoPlayerMode,
                        options = listOf(
                            SettingsChoiceOption("auto", "Automatic"),
                            SettingsChoiceOption("native_media3", "Built-in Media3"),
                            SettingsChoiceOption("jellyfin_client", "External Jellyfin Client"),
                        ),
                        onSelect = { v -> mutator.patch("media_hub_video_player_mode", v) { it.copy(mediaHubVideoPlayerMode = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "sponsorblock",
                        title = "SponsorBlock Auto-Skip",
                        checked = cfg.sponsorBlockEnabled,
                        onCheckedChange = { v -> mutator.patch("sponsorblock_enabled", v) { it.copy(sponsorBlockEnabled = v) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "gapless_preload",
                        title = "Gapless Preload & Normalization",
                        checked = cfg.gaplessPreload,
                        onCheckedChange = { v ->
                            if (mutator.isRemote) {
                                mutator.patch("gapless_preload", v) { it }
                                mutator.patch("normalize_volume", v) { it }
                            } else {
                                mutator.patch("gapless_preload", v) { it.copy(gaplessPreload = v, normalizeVolume = v) }
                            }
                        },
                    ),
                    SettingsEntry.SliderStep(
                        id = "crossfade_s",
                        title = "Audio Crossfade",
                        summary = "Smooth blend duration between tracks",
                        value = cfg.crossfadeSeconds.toFloat(),
                        valueRange = 0f..12f,
                        steps = 11,
                        valueFormatter = { "${it.toInt()}s" },
                        onValueChange = { v -> mutator.patch("crossfade_s", v.toInt()) { it.copy(crossfadeSeconds = v.toInt()) } },
                    ),
                    SettingsEntry.Toggle(
                        id = "dj_mix_enabled",
                        title = "AI DJ Mix Transitions",
                        checked = cfg.djMixEnabled,
                        available = cfg.mediaHubConfigured,
                        unavailableReason = if (!cfg.mediaHubConfigured) "Media Hub not configured" else null,
                        onCheckedChange = { v -> mutator.patch("dj_mix_enabled", v) { it.copy(djMixEnabled = v) } },
                    ),
                ),
            ),
        ),
    )

    return listOf(remoteSection, mediaSection)
}
