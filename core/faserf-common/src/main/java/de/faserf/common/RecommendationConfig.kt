// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import android.content.SharedPreferences
import de.faserf.recommendation.DEFAULT_NOISE_GENRES
import de.faserf.recommendation.RecommendationProfileConfig
import de.faserf.recommendation.RecommendationSourceMode
import org.json.JSONObject

/**
 * Public Auto-default recommendation profile settings shared by Launcher UI,
 * [EcosystemConfigStore], [EcosystemConfigKeys], and remote MQTT sync.
 */
data class RecommendationSettings(
    val recSourceMode: String = "hybrid",
    val recSeriesRatioPct: Int = -1,
    val recAnimeRatioPct: Int = -1,
    val recExcludeWatched: Boolean = true,
    val recExcludeInProgress: Boolean = true,
    val recEarlyDropPenalty: Boolean = true,
    val recMinRating: Float = 6.8f,
    val recMinEpisodes: Int = 6,
    val recMinYear: Int = 0,
    val recMaxYear: Int = 0,
    val recExcludedTags: String = "",
    val recExcludedGenres: String = "",
    val recExcludedLanguages: String = "",
    val recManualScrollPauseSec: Int = 20,
) {
    /** Converts persisted settings into the pure-JVM `recommendation-core` profile contract. */
    fun toProfileConfig(): RecommendationProfileConfig {
        val parsedGenres = RecommendationConfig.parseCsvList(recExcludedGenres)
        val excludedGenres = when {
            recExcludedGenres.isBlank() -> DEFAULT_NOISE_GENRES
            parsedGenres.size == 1 && parsedGenres[0].equals("none", ignoreCase = true) -> emptyList()
            else -> parsedGenres
        }
        return RecommendationProfileConfig(
            seriesRatioPct = recSeriesRatioPct.coerceIn(-1, 100),
            animeRatioPct = recAnimeRatioPct.coerceIn(-1, 100),
            excludeWatched = recExcludeWatched,
            excludeInProgress = recExcludeInProgress,
            earlyDropPenalty = recEarlyDropPenalty,
            minRating = recMinRating.toDouble().coerceIn(0.0, 10.0),
            minEpisodes = recMinEpisodes.coerceIn(0, 200),
            minYear = recMinYear.coerceIn(0, 2100),
            maxYear = recMaxYear.coerceIn(0, 2100),
            excludedTags = RecommendationConfig.parseCsvList(recExcludedTags),
            excludedGenres = excludedGenres,
            excludedLanguages = RecommendationConfig.parseCsvList(recExcludedLanguages),
            manualScrollPauseSec = recManualScrollPauseSec.coerceIn(5, 120),
            sourceMode = RecommendationSourceMode.fromWire(recSourceMode),
        )
    }
}

val FaserfRuntimeConfig.recSourceMode: String get() = recommendation.recSourceMode
val FaserfRuntimeConfig.recSeriesRatioPct: Int get() = recommendation.recSeriesRatioPct
val FaserfRuntimeConfig.recAnimeRatioPct: Int get() = recommendation.recAnimeRatioPct
val FaserfRuntimeConfig.recExcludeWatched: Boolean get() = recommendation.recExcludeWatched
val FaserfRuntimeConfig.recExcludeInProgress: Boolean get() = recommendation.recExcludeInProgress
val FaserfRuntimeConfig.recEarlyDropPenalty: Boolean get() = recommendation.recEarlyDropPenalty
val FaserfRuntimeConfig.recMinRating: Float get() = recommendation.recMinRating
val FaserfRuntimeConfig.recMinEpisodes: Int get() = recommendation.recMinEpisodes
val FaserfRuntimeConfig.recMinYear: Int get() = recommendation.recMinYear
val FaserfRuntimeConfig.recMaxYear: Int get() = recommendation.recMaxYear
val FaserfRuntimeConfig.recExcludedTags: String get() = recommendation.recExcludedTags
val FaserfRuntimeConfig.recExcludedGenres: String get() = recommendation.recExcludedGenres
val FaserfRuntimeConfig.recExcludedLanguages: String get() = recommendation.recExcludedLanguages
val FaserfRuntimeConfig.recManualScrollPauseSec: Int get() = recommendation.recManualScrollPauseSec

fun FaserfRuntimeConfig.withRecommendation(
    transform: (RecommendationSettings) -> RecommendationSettings,
): FaserfRuntimeConfig = copy(recommendation = transform(recommendation))

/** Helpers for persisting, patching, validating, and syncing [RecommendationSettings]. */
object RecommendationConfig {
    val VALID_SOURCE_MODES: List<String> = RecommendationSourceMode.entries.map { it.wireValue }

    val SPECS: List<SettingSpec> = listOf(
        SettingSpec("rec_source_mode", SettingType.Enum, "hybrid", enumValues = VALID_SOURCE_MODES, description = "Recommendation source mode (hybrid, streamhub, local, seerr)", store = "ecosystem"),
        SettingSpec("rec_series_ratio_pct", SettingType.Int, "-1", -1.0, 100.0, description = "Target series percentage (-1 = Auto from watch history)", store = "ecosystem"),
        SettingSpec("rec_anime_ratio_pct", SettingType.Int, "-1", -1.0, 100.0, description = "Target anime percentage (-1 = Auto from watch history)", store = "ecosystem"),
        SettingSpec("rec_exclude_watched", SettingType.Bool, "true", description = "Hide already watched titles from recommendations", store = "ecosystem"),
        SettingSpec("rec_exclude_in_progress", SettingType.Bool, "true", description = "Hide currently in-progress titles from recommendations", store = "ecosystem"),
        SettingSpec("rec_early_drop_penalty", SettingType.Bool, "true", description = "Down-rank genres and franchises dropped early", store = "ecosystem"),
        SettingSpec("rec_min_rating", SettingType.Float, "6.8", 0.0, 10.0, description = "Minimum TMDB/community rating for recommendations", store = "ecosystem"),
        SettingSpec("rec_min_episodes", SettingType.Int, "6", 0.0, 200.0, description = "Minimum episode count for series recommendations", store = "ecosystem"),
        SettingSpec("rec_min_year", SettingType.Int, "0", 0.0, 2100.0, description = "Minimum release year (0 = no lower limit)", store = "ecosystem"),
        SettingSpec("rec_max_year", SettingType.Int, "0", 0.0, 2100.0, description = "Maximum release year (0 = no upper limit)", store = "ecosystem"),
        SettingSpec("rec_excluded_tags", SettingType.String, "", description = "Comma-separated tags to exclude from history & picks", store = "ecosystem"),
        SettingSpec("rec_excluded_genres", SettingType.String, "", description = "Comma-separated genres to exclude (blank = default noise genres, none = disable)", store = "ecosystem"),
        SettingSpec("rec_excluded_languages", SettingType.String, "", description = "Comma-separated ISO language codes to exclude", store = "ecosystem"),
        SettingSpec("rec_manual_scroll_pause_sec", SettingType.Int, "20", 5.0, 120.0, description = "Seconds to pause auto-rotation after manual wallpaper browse", store = "ecosystem"),
    )

    val KEYS: Set<String> = SPECS.mapTo(linkedSetOf()) { it.key }

    fun normalizeSourceMode(raw: String?): String =
        RecommendationSourceMode.fromWire(raw).wireValue

    fun parseCsvList(raw: String?): List<String> =
        raw.orEmpty()
            .split(',', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    fun load(prefs: SharedPreferences): RecommendationSettings = RecommendationSettings(
        recSourceMode = normalizeSourceMode(prefs.getString("rec_source_mode", "hybrid")),
        recSeriesRatioPct = prefs.getInt("rec_series_ratio_pct", -1).coerceIn(-1, 100),
        recAnimeRatioPct = prefs.getInt("rec_anime_ratio_pct", -1).coerceIn(-1, 100),
        recExcludeWatched = prefs.getBoolean("rec_exclude_watched", true),
        recExcludeInProgress = prefs.getBoolean("rec_exclude_in_progress", true),
        recEarlyDropPenalty = prefs.getBoolean("rec_early_drop_penalty", true),
        recMinRating = prefs.getFloat("rec_min_rating", 6.8f).coerceIn(0f, 10f),
        recMinEpisodes = prefs.getInt("rec_min_episodes", 6).coerceIn(0, 200),
        recMinYear = prefs.getInt("rec_min_year", 0).coerceIn(0, 2100),
        recMaxYear = prefs.getInt("rec_max_year", 0).coerceIn(0, 2100),
        recExcludedTags = prefs.getString("rec_excluded_tags", "").orEmpty(),
        recExcludedGenres = prefs.getString("rec_excluded_genres", "").orEmpty(),
        recExcludedLanguages = prefs.getString("rec_excluded_languages", "").orEmpty(),
        recManualScrollPauseSec = prefs.getInt("rec_manual_scroll_pause_sec", 20).coerceIn(5, 120),
    )

    fun save(editor: SharedPreferences.Editor, v: RecommendationSettings): SharedPreferences.Editor = editor
        .putString("rec_source_mode", normalizeSourceMode(v.recSourceMode))
        .putInt("rec_series_ratio_pct", v.recSeriesRatioPct.coerceIn(-1, 100))
        .putInt("rec_anime_ratio_pct", v.recAnimeRatioPct.coerceIn(-1, 100))
        .putBoolean("rec_exclude_watched", v.recExcludeWatched)
        .putBoolean("rec_exclude_in_progress", v.recExcludeInProgress)
        .putBoolean("rec_early_drop_penalty", v.recEarlyDropPenalty)
        .putFloat("rec_min_rating", v.recMinRating.coerceIn(0f, 10f))
        .putInt("rec_min_episodes", v.recMinEpisodes.coerceIn(0, 200))
        .putInt("rec_min_year", v.recMinYear.coerceIn(0, 2100))
        .putInt("rec_max_year", v.recMaxYear.coerceIn(0, 2100))
        .putString("rec_excluded_tags", v.recExcludedTags)
        .putString("rec_excluded_genres", v.recExcludedGenres)
        .putString("rec_excluded_languages", v.recExcludedLanguages)
        .putInt("rec_manual_scroll_pause_sec", v.recManualScrollPauseSec.coerceIn(5, 120))

    fun applyPatch(cur: RecommendationSettings, obj: JSONObject): RecommendationSettings = cur.copy(
        recSourceMode = if (obj.has("rec_source_mode")) normalizeSourceMode(obj.optString("rec_source_mode", cur.recSourceMode)) else cur.recSourceMode,
        recSeriesRatioPct = obj.optInt("rec_series_ratio_pct", cur.recSeriesRatioPct).coerceIn(-1, 100),
        recAnimeRatioPct = obj.optInt("rec_anime_ratio_pct", cur.recAnimeRatioPct).coerceIn(-1, 100),
        recExcludeWatched = obj.optBoolean("rec_exclude_watched", cur.recExcludeWatched),
        recExcludeInProgress = obj.optBoolean("rec_exclude_in_progress", cur.recExcludeInProgress),
        recEarlyDropPenalty = obj.optBoolean("rec_early_drop_penalty", cur.recEarlyDropPenalty),
        recMinRating = obj.optDouble("rec_min_rating", cur.recMinRating.toDouble()).toFloat().coerceIn(0f, 10f),
        recMinEpisodes = obj.optInt("rec_min_episodes", cur.recMinEpisodes).coerceIn(0, 200),
        recMinYear = obj.optInt("rec_min_year", cur.recMinYear).coerceIn(0, 2100),
        recMaxYear = obj.optInt("rec_max_year", cur.recMaxYear).coerceIn(0, 2100),
        recExcludedTags = obj.optString("rec_excluded_tags", cur.recExcludedTags),
        recExcludedGenres = obj.optString("rec_excluded_genres", cur.recExcludedGenres),
        recExcludedLanguages = obj.optString("rec_excluded_languages", cur.recExcludedLanguages),
        recManualScrollPauseSec = obj.optInt("rec_manual_scroll_pause_sec", cur.recManualScrollPauseSec).coerceIn(5, 120),
    )

    fun getValue(v: RecommendationSettings, key: String): Any? = when (key) {
        "rec_source_mode" -> v.recSourceMode
        "rec_series_ratio_pct" -> v.recSeriesRatioPct
        "rec_anime_ratio_pct" -> v.recAnimeRatioPct
        "rec_exclude_watched" -> v.recExcludeWatched
        "rec_exclude_in_progress" -> v.recExcludeInProgress
        "rec_early_drop_penalty" -> v.recEarlyDropPenalty
        "rec_min_rating" -> v.recMinRating
        "rec_min_episodes" -> v.recMinEpisodes
        "rec_min_year" -> v.recMinYear
        "rec_max_year" -> v.recMaxYear
        "rec_excluded_tags" -> v.recExcludedTags
        "rec_excluded_genres" -> v.recExcludedGenres
        "rec_excluded_languages" -> v.recExcludedLanguages
        "rec_manual_scroll_pause_sec" -> v.recManualScrollPauseSec
        else -> null
    }

    fun putIntoJson(v: RecommendationSettings, out: JSONObject) {
        out.put("rec_source_mode", v.recSourceMode)
        out.put("rec_series_ratio_pct", v.recSeriesRatioPct)
        out.put("rec_anime_ratio_pct", v.recAnimeRatioPct)
        out.put("rec_exclude_watched", v.recExcludeWatched)
        out.put("rec_exclude_in_progress", v.recExcludeInProgress)
        out.put("rec_early_drop_penalty", v.recEarlyDropPenalty)
        out.put("rec_min_rating", v.recMinRating.toDouble())
        out.put("rec_min_episodes", v.recMinEpisodes)
        out.put("rec_min_year", v.recMinYear)
        out.put("rec_max_year", v.recMaxYear)
        out.put("rec_excluded_tags", v.recExcludedTags)
        out.put("rec_excluded_genres", v.recExcludedGenres)
        out.put("rec_excluded_languages", v.recExcludedLanguages)
        out.put("rec_manual_scroll_pause_sec", v.recManualScrollPauseSec)
    }
}
