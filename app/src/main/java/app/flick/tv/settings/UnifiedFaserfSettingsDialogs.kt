// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.R
import de.faserf.cinemaproto.settings.CinemaSettings
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.LauncherPreset
import de.faserf.common.NewsletterPreferencesHelper
import de.faserf.recommendation.NewsletterUserPreferencesDto
import de.faserf.common.TuningConfigStore
import de.faserf.remotesettings.RemoteSettingsSessionManager
import de.faserf.videoengine.VideoSettingsConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal object UnifiedSettingsClipboardHelper {
    fun exportCinemaJson(
        context: Context,
        clipboard: ClipboardManager?,
        cinemaSettings: CinemaSettings,
        onMessage: (String) -> Unit,
    ) {
        clipboard?.setPrimaryClip(ClipData.newPlainText("CinemaSettings", cinemaSettings.exportJson()))
        onMessage(context.getString(R.string.msg_cinema_json_copied))
    }

    fun importCinemaJson(
        context: Context,
        clipboard: ClipboardManager?,
        onUpdateCinemaSettings: ((CinemaSettings) -> CinemaSettings) -> Unit,
        onMessage: (String) -> Unit,
    ) {
        val raw = clipboard?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        if (raw.isBlank()) {
            onMessage(context.getString(R.string.msg_clipboard_empty))
            return
        }
        runCatching { CinemaSettings.importJson(raw) }
            .onSuccess { imported ->
                onUpdateCinemaSettings { imported }
                onMessage(context.getString(R.string.msg_cinema_json_imported))
            }
            .onFailure { onMessage(context.getString(R.string.msg_cinema_json_invalid)) }
    }
}

@Composable
internal fun UnifiedFaserfSettingsDialogs(
    cfg: FaserfRuntimeConfig,
    isTv: Boolean,
    configStore: EcosystemConfigStore,
    tuningStore: TuningConfigStore,
    eco: FaserfEcosystemHost?,
    remoteSession: RemoteSettingsSessionManager,
    scope: CoroutineScope,
    cinemaSettings: CinemaSettings,
    onUpdateCinemaSettings: ((CinemaSettings) -> CinemaSettings) -> Unit,
    newsletterPrefs: NewsletterUserPreferencesDto,
    onNewsletterPrefsChange: (NewsletterUserPreferencesDto, String?) -> Unit,
    editingNewsletterEmail: Boolean,
    onDismissNewsletterEmail: () -> Unit,
    showCredits: Boolean,
    onDismissCredits: () -> Unit,
    showPresetPicker: Boolean,
    onDismissPresetPicker: () -> Unit,
    editingLibraryBadges: Boolean,
    onDismissLibraryBadges: () -> Unit,
    editingMpvConf: Boolean,
    onDismissMpvConf: () -> Unit,
    editingRecFilter: RecFilterField?,
    onDismissRecFilter: () -> Unit,
    editingVideoFilter: VideoFilterField?,
    onDismissVideoFilter: () -> Unit,
    editingVirtualAndroid: Boolean,
    onDismissVirtualAndroid: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val remoteState by remoteSession.state.collectAsState()
    remoteState.pendingConfirmation?.let { pending ->
        de.faserf.settingsui.RemoteConfirmationDialog(
            pending = pending,
            onConfirm = { remoteSession.confirmPendingMutation() },
            onDismiss = { remoteSession.dismissPendingConfirmation() },
        )
    }
    if (editingNewsletterEmail) {
        NewsletterEmailOverrideDialog(
            initialEmail = newsletterPrefs.emailOverride.orEmpty(),
            onSave = { email ->
                val next = newsletterPrefs.copy(emailOverride = email)
                onNewsletterPrefsChange(next, null)
                scope.launch {
                    NewsletterPreferencesHelper.updatePreferences(configStore.current, next)
                        .onSuccess { onNewsletterPrefsChange(it, "Synced with StreamHub"); onMessage("E-Mail gespeichert") }
                        .onFailure { err -> onNewsletterPrefsChange(next, "Offline"); onMessage("Newsletter sync failed: ${err.message}") }
                }
            },
            onDismiss = onDismissNewsletterEmail,
        )
    }
    if (showCredits) OpenSourceCreditsDialog(onDismiss = onDismissCredits)
    if (showPresetPicker) {
        PresetPickerConfirmDialog(
            currentPreset = LauncherPreset.fromId(cfg.activePreset),
            isTv = isTv,
            onApply = { preset, preserve ->
                applyLauncherPresetChoice(configStore, tuningStore, preset, isTv, preserve)
                onDismissPresetPicker()
                onMessage("Preset applied: ${preset.titleEn}")
            },
            onDismiss = onDismissPresetPicker,
        )
    }
    if (editingLibraryBadges) LibraryBadgeMappingDialog(
        currentSpec = cfg.jellyfinLibraryBadgeMappings,
        onDismiss = onDismissLibraryBadges,
        onSave = { s ->
            configStore.update { it.copy(jellyfinLibraryBadgeMappings = s) }
            scope.launch { eco?.unifiedContinueRepo?.refresh() }
            onDismissLibraryBadges()
            onMessage("Library badge mapping saved")
        },
    )
    if (editingMpvConf) MpvConfEditDialog(
        initialConfig = cinemaSettings.mpvCustomConfig,
        onDismiss = onDismissMpvConf,
        onSave = { s -> onUpdateCinemaSettings { it.copy(mpvCustomConfig = s) }; onDismissMpvConf() },
    )
    editingRecFilter?.let { field ->
        val r = cfg.recommendation
        val init = when (field) {
            RecFilterField.EXCLUDED_TAGS -> r.recExcludedTags
            RecFilterField.EXCLUDED_GENRES -> r.recExcludedGenres
            RecFilterField.EXCLUDED_LANGUAGES -> r.recExcludedLanguages
        }
        RecommendationFilterEditDialog(field, init, { v ->
            configStore.update { c ->
                c.copy(
                    recommendation = when (field) {
                        RecFilterField.EXCLUDED_TAGS -> c.recommendation.copy(recExcludedTags = v)
                        RecFilterField.EXCLUDED_GENRES -> c.recommendation.copy(recExcludedGenres = v)
                        RecFilterField.EXCLUDED_LANGUAGES -> c.recommendation.copy(recExcludedLanguages = v)
                    },
                )
            }
        }, onDismissRecFilter)
    }
    editingVideoFilter?.let { field ->
        val cv = VideoSettingsConfig.fromJson(cfg.videoSettingsJson)
        val init = when (field) {
            VideoFilterField.KEYWORDS -> cv.keywordFilters.joinToString(", ")
            VideoFilterField.CHANNELS -> cv.channelFilters.joinToString(", ")
            VideoFilterField.AUDIO_LANGUAGE -> cv.preferredAudioLanguage
        }
        VideoFilterEditDialog(field, init, { raw ->
            val lv = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            configStore.update { c ->
                val p = VideoSettingsConfig.fromJson(c.videoSettingsJson)
                c.copy(
                    videoSettingsJson = when (field) {
                        VideoFilterField.KEYWORDS -> p.copy(keywordFilters = lv)
                        VideoFilterField.CHANNELS -> p.copy(channelFilters = lv)
                        VideoFilterField.AUDIO_LANGUAGE -> p.copy(preferredAudioLanguage = raw.trim())
                    }.toJson(),
                )
            }
        }, onDismissVideoFilter)
    }
    if (editingVirtualAndroid) VirtualAndroidSettingsDialog(
        configStore = configStore,
        onDismiss = onDismissVirtualAndroid,
        onMessage = onMessage,
    )
}
