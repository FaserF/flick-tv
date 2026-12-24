// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import de.faserf.common.EcosystemConfigStore
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsSection
import de.faserf.settingsui.SettingsTone
import de.faserf.videobridge.VideoBackendTier
import de.faserf.videobridge.VideoBridgeIntentBuilder
import de.faserf.videobridge.VideoBridgeResolver
import de.faserf.videoengine.VideoBackendMode
import de.faserf.videoengine.VideoPlayerEngineMode
import de.faserf.videoengine.VideoSettingsConfig
import kotlinx.coroutines.CoroutineScope

/** Native Video Engine settings, SponsorBlock (9 categories), YouTube OAuth sync & external bridge fallback. */
internal fun buildVideoBackendSection(
    context: Context,
    configStore: EcosystemConfigStore,
    coroutineScope: CoroutineScope,
    onOpenVideo: () -> Unit,
    onEditVideoFilter: (VideoFilterField) -> Unit,
    onMessage: (String) -> Unit,
): SettingsSection {
    val cfg = configStore.current
    val video = VideoSettingsConfig.fromJson(cfg.videoSettingsJson)
    val updateVideo: ((VideoSettingsConfig) -> VideoSettingsConfig) -> Unit = { transform ->
        configStore.update { cur ->
            val updated = transform(VideoSettingsConfig.fromJson(cur.videoSettingsJson))
            cur.copy(videoSettingsJson = updated.toJson())
        }
    }

    val activeBackend = VideoBridgeResolver.resolveActiveBackend(context, cfg.videoBackendPreference)
    val installed = VideoBridgeResolver.discoverInstalledBackends(context)
    val activeLabel = activeBackend?.displayLabel ?: "None Installed"
    val setupTitle = if (activeBackend != null) {
        "Open ${activeBackend.displayLabel} Setup & Sign-In"
    } else {
        "No Video Backend Installed"
    }
    val modeLabel = when (video.backendMode) {
        VideoBackendMode.NATIVE_AUTO -> "Native Auto"
        VideoBackendMode.NATIVE_ONLY -> "Native Only"
        VideoBackendMode.SERVER_ONLY -> "Server Only"
        VideoBackendMode.EXTERNAL_BRIDGE -> "External Bridge"
    }

    val coreGroup = SettingsCardGroup(
        id = "video_engine_core",
        title = "Video Backend & Engine",
        entries = listOf(
            SettingsEntry.Action(
                id = "video_open_hub",
                title = "Open Video Hub",
                summary = "Browse feeds, subscriptions, search & watch natively",
                iconKey = "video",
                iconTint = SettingsTone.AMBER,
                onClick = onOpenVideo,
            ),
            SettingsEntry.SingleChoice(
                id = "video_backend_mode",
                title = "Video Backend Mode",
                selectedId = video.backendMode.key,
                options = listOf(
                    SettingsChoiceOption(VideoBackendMode.NATIVE_AUTO.key, "Native Auto (recommended, sidecar fallback)"),
                    SettingsChoiceOption(VideoBackendMode.NATIVE_ONLY.key, "Native Only (on-device InnerTube)"),
                    SettingsChoiceOption(VideoBackendMode.SERVER_ONLY.key, "Server Only (Media Hub extractor)"),
                    SettingsChoiceOption(VideoBackendMode.EXTERNAL_BRIDGE.key, "External Bridge (SmartTube / YouTube app)"),
                ),
                onSelect = { raw -> updateVideo { it.copy(backendMode = VideoBackendMode.fromKey(raw)) } },
            ),
            SettingsEntry.SingleChoice(
                id = "video_player_engine",
                title = "Player Engine",
                selectedId = video.playerEngine.key,
                options = listOf(
                    SettingsChoiceOption(VideoPlayerEngineMode.MEDIA3.key, "Media3 ExoPlayer (recommended)"),
                    SettingsChoiceOption(VideoPlayerEngineMode.LIBMPV.key, "libmpv"),
                ),
                onSelect = { raw -> updateVideo { it.copy(playerEngine = VideoPlayerEngineMode.fromKey(raw)) } },
            ),
        ),
    )

    val externalBridgeGroup = SettingsCardGroup(
        id = "video_backend_controls",
        title = "External YouTube Fallback & Bridge",
        entries = listOf(
            SettingsEntry.SingleChoice(
                id = "video_backend_priority",
                title = "Preferred External YouTube / Trailer App",
                selectedId = cfg.videoBackendPreference,
                options = listOf(
                    SettingsChoiceOption("auto", "Auto: SmartTube > Morphe YT > ReVanced YT > Official YT"),
                    SettingsChoiceOption(VideoBackendTier.SMARTTUBE.name, "SmartTube (Tier 1)"),
                    SettingsChoiceOption(VideoBackendTier.MORPHE_YOUTUBE.name, "Morphe YouTube (Tier 2)"),
                    SettingsChoiceOption(VideoBackendTier.REVANCED_YOUTUBE.name, "ReVanced YouTube (Tier 3)"),
                    SettingsChoiceOption(VideoBackendTier.OFFICIAL_YOUTUBE.name, "Official YouTube (Tier 4)"),
                ),
                onSelect = { v -> configStore.update { it.copy(videoBackendPreference = v) } },
            ),
            SettingsEntry.Action(
                id = "video_backend_setup",
                title = setupTitle,
                summary = activeBackend?.packageName ?: "Install SmartTube, Morphe YT, ReVanced YT, or YouTube",
                iconKey = "settings",
                onClick = {
                    if (activeBackend == null) {
                        onMessage("Install a supported YouTube client first")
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
            SettingsEntry.StatusPill(
                id = "video_detected_list",
                title = "Detected YouTube Apps",
                summary = installed.joinToString(" · ") { it.displayLabel }.ifBlank { "None" },
                statusLabel = "${installed.size} found",
                tone = if (installed.isNotEmpty()) SettingsTone.SUCCESS else SettingsTone.AMBER,
            ),
        ),
    )

    val groups = buildList {
        add(coreGroup)
        addAll(buildVideoQualityAndAudioGroups(video, updateVideo, onEditVideoFilter))
        add(buildSponsorBlockGroup(video, updateVideo))
        addAll(
            buildEnhancementsAndAccountGroups(
                context = context,
                configStore = configStore,
                video = video,
                coroutineScope = coroutineScope,
                updateVideo = updateVideo,
                onOpenVideo = onOpenVideo,
                onEditVideoFilter = onEditVideoFilter,
                onMessage = onMessage,
            ),
        )
        add(externalBridgeGroup)
    }

    return SettingsSection(
        id = "section_video_bridge",
        title = "Video & YouTube Engine",
        subtitle = "$modeLabel · External fallback: $activeLabel (${installed.size} detected)",
        iconKey = "video",
        iconTint = SettingsTone.AMBER,
        order = 5,
        keywords = listOf("video", "youtube", "sponsorblock", "dearrow", "ryd", "smarttube", "morphe", "revanced", "trailer", "backend", "oauth"),
        groups = groups,
    )
}

internal enum class VideoFilterField(val titleRes: Int, val hintRes: Int) {
    KEYWORDS(R.string.video_filter_keywords_title, R.string.video_filter_keywords_hint),
    CHANNELS(R.string.video_filter_channels_title, R.string.video_filter_channels_hint),
    AUDIO_LANGUAGE(R.string.video_filter_audio_lang_title, R.string.video_filter_audio_lang_hint),
}

@Composable
internal fun VideoFilterEditDialog(
    field: VideoFilterField,
    initialValue: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(field, initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(field.titleRes)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(field.hintRes))
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(draft.trim()); onDismiss() }) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}
