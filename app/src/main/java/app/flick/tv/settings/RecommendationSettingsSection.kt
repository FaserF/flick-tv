// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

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
import androidx.compose.ui.unit.dp
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.RecommendationSettings
import de.faserf.common.withRecommendation
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsTone

/** Identifies which comma-separated recommendation exclusion list is being edited. */
internal enum class RecFilterField(
    val title: String,
    val hint: String,
) {
    EXCLUDED_TAGS("Excluded Tags", "Comma-separated tags (e.g. kids,archived)"),
    EXCLUDED_GENRES("Excluded Genres", "Blank = default noise genres, 'none' = disable filter"),
    EXCLUDED_LANGUAGES("Excluded Languages", "Comma-separated ISO codes (e.g. ko,hi)"),
}

/**
 * Builds the public Auto-default Recommendations sub-page entries exposed under Launcher settings.
 */
internal fun buildRecommendationSettingsEntry(
    configStore: EcosystemConfigStore,
    onEditFilterField: (RecFilterField) -> Unit,
): SettingsEntry.SubPage {
    val rec = configStore.current.recommendation
    val seriesLabel = if (rec.recSeriesRatioPct < 0) "Auto (history)" else "${rec.recSeriesRatioPct}% series"
    val animeLabel = if (rec.recAnimeRatioPct < 0) "Auto (history)" else "${rec.recAnimeRatioPct}% anime"

    return SettingsEntry.SubPage(
        id = "sub_recommendations",
        title = "Recommendations & Hero Wallpapers",
        summary = "${rec.recSourceMode.uppercase()} · $seriesLabel · $animeLabel",
        iconKey = "auto_awesome",
        iconTint = SettingsTone.PRIMARY,
        keywords = listOf("recommendations", "streamhub", "seerr", "jellyfin", "ratio", "anime", "series", "tags", "wallpaper"),
        groups = listOf(
            SettingsCardGroup(
                id = "rec_source_group",
                title = "Source & Ratios",
                entries = listOf(
                    SettingsEntry.SingleChoice(
                        id = "rec_source_mode",
                        title = "Recommendation Source",
                        summary = "Try StreamHub first in Hybrid mode, falling back to local scoring",
                        iconKey = "cloud",
                        iconTint = SettingsTone.INFO,
                        selectedId = rec.recSourceMode,
                        options = listOf(
                            SettingsChoiceOption("hybrid", "Hybrid (Recommended)", "StreamHub first, local watch-history fallback"),
                            SettingsChoiceOption("streamhub", "StreamHub Only", "Use Jellyfin StreamHub recommendation API"),
                            SettingsChoiceOption("local", "Local On-Device", "Score Jellyfin history & Seerr locally"),
                            SettingsChoiceOption("seerr", "Seerr Discovery", "Use Seerr trending with local filters"),
                        ),
                        onSelect = { mode -> configStore.update { it.withRecommendation { r -> r.copy(recSourceMode = mode) } } },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "rec_series_ratio",
                        title = "Series vs Movies Mix",
                        summary = "Auto follows your watch history (50% fallback when empty)",
                        iconKey = "tv",
                        selectedId = rec.recSeriesRatioPct.toString(),
                        options = ratioOptions(isAnime = false),
                        onSelect = { raw ->
                            val pct = raw.toIntOrNull() ?: -1
                            configStore.update { it.withRecommendation { r -> r.copy(recSeriesRatioPct = pct) } }
                        },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "rec_anime_ratio",
                        title = "Anime Mix",
                        summary = "Auto adapts to how much anime you watch",
                        iconKey = "sparkles",
                        selectedId = rec.recAnimeRatioPct.toString(),
                        options = ratioOptions(isAnime = true),
                        onSelect = { raw ->
                            val pct = raw.toIntOrNull() ?: -1
                            configStore.update { it.withRecommendation { r -> r.copy(recAnimeRatioPct = pct) } }
                        },
                    ),
                    SettingsEntry.SliderStep(
                        id = "rec_manual_scroll_pause",
                        title = "Manual Browse Pause",
                        summary = "Seconds to pause auto-rotation after Left/Right scrolling",
                        iconKey = "timer",
                        value = rec.recManualScrollPauseSec.toFloat(),
                        valueRange = 5f..60f,
                        steps = 10,
                        valueFormatter = { "${it.toInt()}s" },
                        onValueChange = { v ->
                            configStore.update { it.withRecommendation { r -> r.copy(recManualScrollPauseSec = v.toInt()) } }
                        },
                    ),
                ),
            ),
            SettingsCardGroup(
                id = "rec_history_group",
                title = "History & Quality Filters",
                entries = listOf(
                    SettingsEntry.Toggle(
                        id = "rec_exclude_watched",
                        title = "Exclude Watched Titles",
                        summary = "Hide movies and series you already finished",
                        checked = rec.recExcludeWatched,
                        onCheckedChange = { v -> configStore.update { it.withRecommendation { r -> r.copy(recExcludeWatched = v) } } },
                    ),
                    SettingsEntry.Toggle(
                        id = "rec_exclude_in_progress",
                        title = "Exclude In-Progress Titles",
                        summary = "Keep active shows in Continue Watching only",
                        checked = rec.recExcludeInProgress,
                        onCheckedChange = { v -> configStore.update { it.withRecommendation { r -> r.copy(recExcludeInProgress = v) } } },
                    ),
                    SettingsEntry.Toggle(
                        id = "rec_early_drop_penalty",
                        title = "Early-Drop Penalty",
                        summary = "Down-rank genres and franchises dropped after 1-2 episodes",
                        checked = rec.recEarlyDropPenalty,
                        onCheckedChange = { v -> configStore.update { it.withRecommendation { r -> r.copy(recEarlyDropPenalty = v) } } },
                    ),
                    SettingsEntry.SliderStep(
                        id = "rec_min_rating",
                        title = "Minimum Rating",
                        summary = "Lower bound for TMDB/community rating",
                        value = rec.recMinRating,
                        valueRange = 0f..9.5f,
                        steps = 18,
                        valueFormatter = { if (it <= 0.1f) "Off" else "%.1f".format(it) },
                        onValueChange = { v ->
                            val rounded = kotlin.math.round(v * 2f) / 2f
                            configStore.update { it.withRecommendation { r -> r.copy(recMinRating = rounded) } }
                        },
                    ),
                    SettingsEntry.SliderStep(
                        id = "rec_min_episodes",
                        title = "Minimum Series Episodes",
                        summary = "Filter out very short mini-series when episode count is known",
                        value = rec.recMinEpisodes.toFloat(),
                        valueRange = 0f..24f,
                        steps = 11,
                        valueFormatter = { if (it < 1f) "Any" else "${it.toInt()} ep." },
                        onValueChange = { v ->
                            configStore.update { it.withRecommendation { r -> r.copy(recMinEpisodes = v.toInt()) } }
                        },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "rec_min_year",
                        title = "Minimum Release Year",
                        selectedId = rec.recMinYear.toString(),
                        options = minYearOptions(),
                        onSelect = { raw ->
                            val y = raw.toIntOrNull() ?: 0
                            configStore.update { it.withRecommendation { r -> r.copy(recMinYear = y) } }
                        },
                    ),
                    SettingsEntry.SingleChoice(
                        id = "rec_max_year",
                        title = "Maximum Release Year",
                        selectedId = rec.recMaxYear.toString(),
                        options = maxYearOptions(),
                        onSelect = { raw ->
                            val y = raw.toIntOrNull() ?: 0
                            configStore.update { it.withRecommendation { r -> r.copy(recMaxYear = y) } }
                        },
                    ),
                ),
            ),
            SettingsCardGroup(
                id = "rec_exclusions_group",
                title = "Exclusion Lists",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "rec_excluded_tags",
                        title = "Excluded Tags",
                        summary = rec.recExcludedTags.ifBlank { "None" },
                        iconKey = "filter",
                        onClick = { onEditFilterField(RecFilterField.EXCLUDED_TAGS) },
                    ),
                    SettingsEntry.Action(
                        id = "rec_excluded_genres",
                        title = "Excluded Genres",
                        summary = rec.recExcludedGenres.ifBlank { "Default noise genres" },
                        iconKey = "filter",
                        onClick = { onEditFilterField(RecFilterField.EXCLUDED_GENRES) },
                    ),
                    SettingsEntry.Action(
                        id = "rec_excluded_languages",
                        title = "Excluded Languages",
                        summary = rec.recExcludedLanguages.ifBlank { "None" },
                        iconKey = "language",
                        onClick = { onEditFilterField(RecFilterField.EXCLUDED_LANGUAGES) },
                    ),
                    SettingsEntry.Action(
                        id = "rec_reset_defaults",
                        title = "Reset Recommendations to Auto",
                        summary = "Restore generic Auto ratios and default filters",
                        iconKey = "restore",
                        destructive = true,
                        onClick = { configStore.update { it.copy(recommendation = RecommendationSettings()) } },
                    ),
                ),
            ),
        ),
    )
}

@Composable
internal fun RecommendationFilterEditDialog(
    field: RecFilterField,
    initialValue: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(field, initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(field.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(field.hint)
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(draft.trim()); onDismiss() }) { Text(androidx.compose.ui.res.stringResource(android.R.string.ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(androidx.compose.ui.res.stringResource(android.R.string.cancel)) }
        },
    )
}

private fun ratioOptions(isAnime: Boolean): List<SettingsChoiceOption> {
    val label = if (isAnime) "anime" else "series"
    val steps = listOf(-1, 0, 20, 40, 50, 60, 80, 100)
    return steps.map { pct ->
        if (pct < 0) {
            SettingsChoiceOption("-1", "Auto", "Infer $label ratio from watch history")
        } else {
            SettingsChoiceOption(pct.toString(), "$pct%", "Target $pct% $label in selections")
        }
    }
}

private fun minYearOptions(): List<SettingsChoiceOption> = listOf(
    SettingsChoiceOption("0", "No limit", "Include classics from any year"),
    SettingsChoiceOption("1990", "1990+", null),
    SettingsChoiceOption("2000", "2000+", null),
    SettingsChoiceOption("2010", "2010+", null),
    SettingsChoiceOption("2015", "2015+", null),
    SettingsChoiceOption("2020", "2020+", null),
)

private fun maxYearOptions(): List<SettingsChoiceOption> = listOf(
    SettingsChoiceOption("0", "No limit", "Include current and upcoming releases"),
    SettingsChoiceOption("2020", "Up to 2020", null),
    SettingsChoiceOption("2023", "Up to 2023", null),
    SettingsChoiceOption("2025", "Up to 2025", null),
    SettingsChoiceOption("2026", "Up to 2026", null),
)
