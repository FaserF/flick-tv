// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import app.flick.tv.FlickApplication
import de.faserf.common.TuningConfigStore
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.eyecare.EyeCareSettingsCallbacks
import de.faserf.settingsui.eyecare.EyeCareSettingsSectionBuilder
import de.faserf.settingsui.eyecare.EyeCareSettingsUiState
import java.util.Locale

/** Bridges declarative `:settings-ui` Eye-Care subpage into `smarthome-launcher`. */
internal fun buildEyeCareSettingsEntry(
    context: Context,
    tuningStore: TuningConfigStore,
    onMessage: (String) -> Unit,
): SettingsEntry.SubPage {
    val eco = (context.applicationContext as? FlickApplication)?.ecosystem
    val coordinator = eco?.eyeCare
    val tuning = tuningStore.current
    val target = coordinator?.targetState?.value
    val isDe = (context.resources.configuration.locales.get(0) ?: Locale.ENGLISH).language.equals("de", ignoreCase = true)
    val summary = when {
        target?.cinemaPaused == true -> if (isDe) "2h Kino-Pause aktiv" else "2h cinema pause active"
        tuning.eyeCareEnabled && target?.active == true -> "${target.kelvin}K · ${(target.extraDimFraction * 100).toInt()}% Dim"
        tuning.eyeCareEnabled -> if (isDe) "Aktiv (tagsüber neutral)" else "Active (neutral in daytime)"
        else -> if (isDe) "Aus (Opt-In)" else "Off (opt-in)"
    }
    return EyeCareSettingsSectionBuilder.buildSubPage(
        state = EyeCareSettingsUiState(
            enabled = tuning.eyeCareEnabled,
            profile = tuning.eyeCareProfile,
            cinemaPaused = target?.cinemaPaused == true,
            breakRemindersEnabled = tuning.eyeCareBreakReminders,
            dot202020Enabled = tuning.eyeCare202020Dot,
            windDownEnabled = tuning.eyeCareWindDown,
            readingComfortEnabled = tuning.eyeCareReadingComfort,
            autoBiasLightEnabled = tuning.eyeCareAutoBiasLight,
            pgVectorEnrichmentEnabled = tuning.pgvectorEnrichmentEnabled,
            activeDriverSummary = summary,
            activeSnoozes = coordinator?.formattedSnoozes().orEmpty(),
            german = isDe,
        ),
        callbacks = EyeCareSettingsCallbacks(
            onEnabledChange = { v -> tuningStore.setByKey("eye_care_enabled", v.toString()) },
            onProfileSelect = { id -> tuningStore.setByKey("eye_care_profile", id) },
            onToggleCinemaPause2h = {
                val paused = coordinator?.toggleCinemaPause2h() == true
                onMessage(
                    if (paused) (if (isDe) "2h Kino-Pause aktiviert" else "2h cinema pause enabled")
                    else (if (isDe) "Kino-Pause beendet" else "Cinema pause ended"),
                )
            },
            onBreakRemindersChange = { v -> tuningStore.setByKey("eye_care_break_reminders", v.toString()) },
            onDot202020Change = { v -> tuningStore.setByKey("eye_care_202020_dot", v.toString()) },
            onWindDownChange = { v -> tuningStore.setByKey("eye_care_wind_down", v.toString()) },
            onReadingComfortChange = { v -> tuningStore.setByKey("eye_care_reading_comfort", v.toString()) },
            onAutoBiasLightChange = { v -> tuningStore.setByKey("eye_care_auto_bias_light", v.toString()) },
            onPgVectorEnrichmentChange = { v -> tuningStore.setByKey("pgvector_enrichment_enabled", v.toString()) },
            onClearSnooze = { topic -> coordinator?.clearSnooze(topic) },
            onClearAllSnoozes = { coordinator?.clearAllSnoozes() },
        ),
    )
}
