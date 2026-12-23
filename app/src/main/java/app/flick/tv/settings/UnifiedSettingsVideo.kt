// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import de.faserf.common.EcosystemConfigStore
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsSection
import de.faserf.settingsui.SettingsTone
import de.faserf.videobridge.VideoBackendTier
import de.faserf.videobridge.VideoBridgeIntentBuilder
import de.faserf.videobridge.VideoBridgeResolver

/** 4-tier Video backend priority settings, managed-icon suppression, and Setup & Sign-In launcher. */
internal fun buildVideoBackendSection(
    context: Context,
    configStore: EcosystemConfigStore,
    onOpenVideo: () -> Unit,
    onMessage: (String) -> Unit,
): SettingsSection {
    val cfg = configStore.current
    val activeBackend = VideoBridgeResolver.resolveActiveBackend(context, cfg.videoBackendPreference)
    val installed = VideoBridgeResolver.discoverInstalledBackends(context)
    val activeLabel = activeBackend?.displayLabel ?: "None Installed"
    val setupTitle = if (activeBackend != null) {
        "Open ${activeBackend.displayLabel} Setup & Sign-In"
    } else {
        "No Video Backend Installed"
    }

    val tierOptions = listOf(
        SettingsChoiceOption("auto", "Auto: SmartTube > Morphe YT > ReVanced YT > Official YT"),
        SettingsChoiceOption(VideoBackendTier.SMARTTUBE.name, "SmartTube (Tier 1)"),
        SettingsChoiceOption(VideoBackendTier.MORPHE_YOUTUBE.name, "Morphe YouTube (Tier 2)"),
        SettingsChoiceOption(VideoBackendTier.REVANCED_YOUTUBE.name, "ReVanced YouTube (Tier 3)"),
        SettingsChoiceOption(VideoBackendTier.OFFICIAL_YOUTUBE.name, "Official YouTube (Tier 4)"),
    )

    return SettingsSection(
        id = "section_video_bridge",
        title = "Video Bridge",
        subtitle = "Active backend: $activeLabel (${installed.size} detected)",
        iconKey = "video",
        iconTint = SettingsTone.AMBER,
        order = 5,
        keywords = listOf("video", "youtube", "smarttube", "morphe", "revanced", "backend", "hide", "icons"),
        groups = listOf(
            SettingsCardGroup(
                id = "video_backend_controls",
                title = "4-Tier Priority & Sign-In",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "open_video_hub",
                        title = "Open Video Hub",
                        summary = "Subscriptions, recommendations, history & instant search",
                        iconKey = "video",
                        iconTint = SettingsTone.AMBER,
                        onClick = onOpenVideo,
                    ),
                    SettingsEntry.SingleChoice(
                        id = "video_backend_priority",
                        title = "Backend Priority",
                        selectedId = cfg.videoBackendPreference,
                        options = tierOptions,
                        onSelect = { v -> configStore.update { it.copy(videoBackendPreference = v) } },
                    ),
                    SettingsEntry.Action(
                        id = "video_backend_setup",
                        title = setupTitle,
                        summary = activeBackend?.packageName ?: "Install SmartTube, Morphe YT, ReVanced YT, or YouTube",
                        iconKey = "settings",
                        onClick = {
                            if (activeBackend == null) {
                                onMessage("Install a supported video backend first")
                            } else {
                                val intent = VideoBridgeIntentBuilder.buildSetupLaunchIntent(context, activeBackend)
                                if (intent != null && runCatching { context.startActivity(intent) }.isSuccess) {
                                    onMessage("Opened ${activeBackend.displayLabel}")
                                } else {
                                    onMessage("Unable to open ${activeBackend.displayLabel}")
                                }
                            }
                        },
                    ),
                    SettingsEntry.Toggle(
                        id = "hide_managed_icons",
                        title = "Auto-Hide Managed Media Icons",
                        summary = "Hide raw YouTube, SmartTube, Spotify & YT Music icons from the grid",
                        checked = cfg.hideManagedMediaIcons,
                        onCheckedChange = { v -> configStore.update { it.copy(hideManagedMediaIcons = v) } },
                    ),
                    SettingsEntry.StatusPill(
                        id = "video_detected_list",
                        title = "Detected Backends",
                        summary = installed.joinToString(" · ") { it.displayLabel }.ifBlank { "None" },
                        statusLabel = "${installed.size} found",
                        tone = if (installed.isNotEmpty()) SettingsTone.SUCCESS else SettingsTone.AMBER,
                    ),
                ),
            ),
        ),
    )
}
