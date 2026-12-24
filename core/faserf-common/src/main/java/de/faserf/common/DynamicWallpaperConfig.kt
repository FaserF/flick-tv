// SPDX-License-Identifier: MIT
package de.faserf.common

import android.content.SharedPreferences
import de.faserf.wallpaperstyle.MediaWallpaperPolicyConfig
import de.faserf.wallpaperstyle.ScreensaverDimmingConfig
import org.json.JSONObject

/**
 * Opt-out settings for media-adaptive screensaver & smartphone lockscreen wallpapers
 * and progressive power-saving screensaver dimming.
 */
data class DynamicWallpaperSettings(
    val dynamicMediaWallpaperEnabled: Boolean = true,
    val dynamicMediaLockscreenEnabled: Boolean = true,
    val dynamicMediaMonetSyncEnabled: Boolean = true,
    val dynamicMediaIncludeHaPlayers: Boolean = true,
    val dynamicMediaExcludedPackages: String = MediaWallpaperPolicyConfig.DEFAULT_EXCLUDED_CSV,
    val screensaverAutoDimEnabled: Boolean = true,
    val screensaverAutoDimStartMinutes: Int = 10,
    val screensaverAutoDimRampMinutes: Int = 20,
    val screensaverAutoDimMinPercent: Int = 30,
    val timeFormatMode: String = "24h",
    val dateFormatMode: String = "dd.MM.yyyy",
) {
    fun toPolicyConfig(): MediaWallpaperPolicyConfig = MediaWallpaperPolicyConfig(
        enabled = dynamicMediaWallpaperEnabled,
        includeHaRemote = dynamicMediaIncludeHaPlayers,
        excludedPackages = MediaWallpaperPolicyConfig.parseExcludedPackages(dynamicMediaExcludedPackages),
    )

    fun toDimmingConfig(): ScreensaverDimmingConfig = ScreensaverDimmingConfig(
        enabled = screensaverAutoDimEnabled,
        startAfterMinutes = screensaverAutoDimStartMinutes.coerceIn(0, 120),
        rampDurationMinutes = screensaverAutoDimRampMinutes.coerceIn(1, 120),
        minBrightnessPercent = screensaverAutoDimMinPercent.coerceIn(10, 80),
    )
}

val FaserfRuntimeConfig.dynamicMediaWallpaperEnabled: Boolean get() = dynamicWallpaper.dynamicMediaWallpaperEnabled
val FaserfRuntimeConfig.dynamicMediaLockscreenEnabled: Boolean get() = dynamicWallpaper.dynamicMediaLockscreenEnabled
val FaserfRuntimeConfig.dynamicMediaMonetSyncEnabled: Boolean get() = dynamicWallpaper.dynamicMediaMonetSyncEnabled
val FaserfRuntimeConfig.dynamicMediaIncludeHaPlayers: Boolean get() = dynamicWallpaper.dynamicMediaIncludeHaPlayers
val FaserfRuntimeConfig.dynamicMediaExcludedPackages: String get() = dynamicWallpaper.dynamicMediaExcludedPackages
val FaserfRuntimeConfig.screensaverAutoDimEnabled: Boolean get() = dynamicWallpaper.screensaverAutoDimEnabled
val FaserfRuntimeConfig.screensaverAutoDimStartMinutes: Int get() = dynamicWallpaper.screensaverAutoDimStartMinutes
val FaserfRuntimeConfig.screensaverAutoDimRampMinutes: Int get() = dynamicWallpaper.screensaverAutoDimRampMinutes
val FaserfRuntimeConfig.screensaverAutoDimMinPercent: Int get() = dynamicWallpaper.screensaverAutoDimMinPercent
val FaserfRuntimeConfig.timeFormatMode: String get() = dynamicWallpaper.timeFormatMode
val FaserfRuntimeConfig.dateFormatMode: String get() = dynamicWallpaper.dateFormatMode

fun FaserfRuntimeConfig.withDynamicWallpaper(
    transform: (DynamicWallpaperSettings) -> DynamicWallpaperSettings,
): FaserfRuntimeConfig = copy(dynamicWallpaper = transform(dynamicWallpaper))

/** Helpers for persisting, patching, validating, and syncing [DynamicWallpaperSettings]. */
object DynamicWallpaperConfig {
    val VALID_TIME_FORMATS: List<String> = listOf("24h", "12h", "system")
    val VALID_DATE_FORMATS: List<String> = listOf("dd.MM.yyyy", "yyyy-MM-dd", "MM/dd/yyyy", "locale_long")

    fun normalizeTimeFormat(raw: String?): String =
        raw?.trim()?.lowercase()?.takeIf { it in VALID_TIME_FORMATS } ?: "24h"

    fun normalizeDateFormat(raw: String?): String =
        raw?.trim()?.takeIf { it in VALID_DATE_FORMATS } ?: "dd.MM.yyyy"

    val SPECS: List<SettingSpec> = listOf(
        SettingSpec("dynamic_media_wallpaper_enabled", SettingType.Bool, "true", description = "Adapt screensaver wallpaper to active media artwork/fanart (opt-out)", store = "ecosystem"),
        SettingSpec("dynamic_media_lockscreen_enabled", SettingType.Bool, "true", description = "Adapt phone lockscreen wallpaper to active media via FLAG_LOCK (opt-out)", store = "ecosystem"),
        SettingSpec("dynamic_media_monet_sync_enabled", SettingType.Bool, "true", description = "Sync phone Material You accent seed with active media cover (opt-out)", store = "ecosystem"),
        SettingSpec("dynamic_media_include_ha_players", SettingType.Bool, "true", description = "Include Home Assistant media_player.* entities as fallback source", store = "ecosystem"),
        SettingSpec("dynamic_media_excluded_packages", SettingType.String, MediaWallpaperPolicyConfig.DEFAULT_EXCLUDED_CSV, description = "Comma-separated package names excluded from dynamic media wallpaper", store = "ecosystem"),
        SettingSpec("screensaver_auto_dim_enabled", SettingType.Bool, "true", description = "Progressively dim screensaver to save power (opt-out)", store = "ecosystem"),
        SettingSpec("screensaver_auto_dim_start_minutes", SettingType.Int, "10", 0.0, 120.0, description = "Minutes before progressive screensaver dimming starts", store = "ecosystem"),
        SettingSpec("screensaver_auto_dim_ramp_minutes", SettingType.Int, "20", 1.0, 120.0, description = "Duration in minutes to fade down to minimum brightness", store = "ecosystem"),
        SettingSpec("screensaver_auto_dim_min_percent", SettingType.Int, "30", 10.0, 80.0, description = "Minimum screensaver brightness floor in percent", store = "ecosystem"),
        SettingSpec("time_format_mode", SettingType.Enum, "24h", enumValues = VALID_TIME_FORMATS, description = "Clock format across screensaver & launcher (24h, 12h, system)", store = "ecosystem"),
        SettingSpec("date_format_mode", SettingType.Enum, "dd.MM.yyyy", enumValues = VALID_DATE_FORMATS, description = "Date format across screensaver & launcher", store = "ecosystem"),
    )

    val KEYS: Set<String> = SPECS.mapTo(linkedSetOf()) { it.key }

    fun load(prefs: SharedPreferences): DynamicWallpaperSettings = DynamicWallpaperSettings(
        dynamicMediaWallpaperEnabled = prefs.getBoolean("dynamic_media_wallpaper_enabled", true),
        dynamicMediaLockscreenEnabled = prefs.getBoolean("dynamic_media_lockscreen_enabled", true),
        dynamicMediaMonetSyncEnabled = prefs.getBoolean("dynamic_media_monet_sync_enabled", true),
        dynamicMediaIncludeHaPlayers = prefs.getBoolean("dynamic_media_include_ha_players", true),
        dynamicMediaExcludedPackages = prefs.getString("dynamic_media_excluded_packages", MediaWallpaperPolicyConfig.DEFAULT_EXCLUDED_CSV)
            .orEmpty()
            .ifBlank { MediaWallpaperPolicyConfig.DEFAULT_EXCLUDED_CSV },
        screensaverAutoDimEnabled = prefs.getBoolean("screensaver_auto_dim_enabled", true),
        screensaverAutoDimStartMinutes = prefs.getInt("screensaver_auto_dim_start_minutes", 10).coerceIn(0, 120),
        screensaverAutoDimRampMinutes = prefs.getInt("screensaver_auto_dim_ramp_minutes", 20).coerceIn(1, 120),
        screensaverAutoDimMinPercent = prefs.getInt("screensaver_auto_dim_min_percent", 30).coerceIn(10, 80),
        timeFormatMode = normalizeTimeFormat(prefs.getString("time_format_mode", "24h")),
        dateFormatMode = normalizeDateFormat(prefs.getString("date_format_mode", "dd.MM.yyyy")),
    )

    fun save(editor: SharedPreferences.Editor, v: DynamicWallpaperSettings): SharedPreferences.Editor = editor
        .putBoolean("dynamic_media_wallpaper_enabled", v.dynamicMediaWallpaperEnabled)
        .putBoolean("dynamic_media_lockscreen_enabled", v.dynamicMediaLockscreenEnabled)
        .putBoolean("dynamic_media_monet_sync_enabled", v.dynamicMediaMonetSyncEnabled)
        .putBoolean("dynamic_media_include_ha_players", v.dynamicMediaIncludeHaPlayers)
        .putString("dynamic_media_excluded_packages", v.dynamicMediaExcludedPackages)
        .putBoolean("screensaver_auto_dim_enabled", v.screensaverAutoDimEnabled)
        .putInt("screensaver_auto_dim_start_minutes", v.screensaverAutoDimStartMinutes.coerceIn(0, 120))
        .putInt("screensaver_auto_dim_ramp_minutes", v.screensaverAutoDimRampMinutes.coerceIn(1, 120))
        .putInt("screensaver_auto_dim_min_percent", v.screensaverAutoDimMinPercent.coerceIn(10, 80))
        .putString("time_format_mode", normalizeTimeFormat(v.timeFormatMode))
        .putString("date_format_mode", normalizeDateFormat(v.dateFormatMode))

    fun applyPatch(cur: DynamicWallpaperSettings, obj: JSONObject): DynamicWallpaperSettings = cur.copy(
        dynamicMediaWallpaperEnabled = obj.optBoolean("dynamic_media_wallpaper_enabled", cur.dynamicMediaWallpaperEnabled),
        dynamicMediaLockscreenEnabled = obj.optBoolean("dynamic_media_lockscreen_enabled", cur.dynamicMediaLockscreenEnabled),
        dynamicMediaMonetSyncEnabled = obj.optBoolean("dynamic_media_monet_sync_enabled", cur.dynamicMediaMonetSyncEnabled),
        dynamicMediaIncludeHaPlayers = obj.optBoolean("dynamic_media_include_ha_players", cur.dynamicMediaIncludeHaPlayers),
        dynamicMediaExcludedPackages = obj.optString("dynamic_media_excluded_packages", cur.dynamicMediaExcludedPackages),
        screensaverAutoDimEnabled = obj.optBoolean("screensaver_auto_dim_enabled", cur.screensaverAutoDimEnabled),
        screensaverAutoDimStartMinutes = obj.optInt("screensaver_auto_dim_start_minutes", cur.screensaverAutoDimStartMinutes).coerceIn(0, 120),
        screensaverAutoDimRampMinutes = obj.optInt("screensaver_auto_dim_ramp_minutes", cur.screensaverAutoDimRampMinutes).coerceIn(1, 120),
        screensaverAutoDimMinPercent = obj.optInt("screensaver_auto_dim_min_percent", cur.screensaverAutoDimMinPercent).coerceIn(10, 80),
        timeFormatMode = if (obj.has("time_format_mode")) normalizeTimeFormat(obj.optString("time_format_mode", cur.timeFormatMode)) else cur.timeFormatMode,
        dateFormatMode = if (obj.has("date_format_mode")) normalizeDateFormat(obj.optString("date_format_mode", cur.dateFormatMode)) else cur.dateFormatMode,
    )

    fun writeDelta(prev: DynamicWallpaperSettings, next: DynamicWallpaperSettings, b: (String, Boolean, Boolean) -> Unit, i: (String, Int, Int) -> Unit, s: (String, String, String) -> Unit) {
        b("dynamic_media_wallpaper_enabled", prev.dynamicMediaWallpaperEnabled, next.dynamicMediaWallpaperEnabled)
        b("dynamic_media_lockscreen_enabled", prev.dynamicMediaLockscreenEnabled, next.dynamicMediaLockscreenEnabled)
        b("dynamic_media_monet_sync_enabled", prev.dynamicMediaMonetSyncEnabled, next.dynamicMediaMonetSyncEnabled)
        b("dynamic_media_include_ha_players", prev.dynamicMediaIncludeHaPlayers, next.dynamicMediaIncludeHaPlayers)
        s("dynamic_media_excluded_packages", prev.dynamicMediaExcludedPackages, next.dynamicMediaExcludedPackages)
        b("screensaver_auto_dim_enabled", prev.screensaverAutoDimEnabled, next.screensaverAutoDimEnabled)
        i("screensaver_auto_dim_start_minutes", prev.screensaverAutoDimStartMinutes, next.screensaverAutoDimStartMinutes.coerceIn(0, 120))
        i("screensaver_auto_dim_ramp_minutes", prev.screensaverAutoDimRampMinutes, next.screensaverAutoDimRampMinutes.coerceIn(1, 120))
        i("screensaver_auto_dim_min_percent", prev.screensaverAutoDimMinPercent, next.screensaverAutoDimMinPercent.coerceIn(10, 80))
        s("time_format_mode", prev.timeFormatMode, normalizeTimeFormat(next.timeFormatMode))
        s("date_format_mode", prev.dateFormatMode, normalizeDateFormat(next.dateFormatMode))
    }

    fun getValue(v: DynamicWallpaperSettings, key: String): Any? = when (key) {
        "dynamic_media_wallpaper_enabled" -> v.dynamicMediaWallpaperEnabled
        "dynamic_media_lockscreen_enabled" -> v.dynamicMediaLockscreenEnabled
        "dynamic_media_monet_sync_enabled" -> v.dynamicMediaMonetSyncEnabled
        "dynamic_media_include_ha_players" -> v.dynamicMediaIncludeHaPlayers
        "dynamic_media_excluded_packages" -> v.dynamicMediaExcludedPackages
        "screensaver_auto_dim_enabled" -> v.screensaverAutoDimEnabled
        "screensaver_auto_dim_start_minutes" -> v.screensaverAutoDimStartMinutes
        "screensaver_auto_dim_ramp_minutes" -> v.screensaverAutoDimRampMinutes
        "screensaver_auto_dim_min_percent" -> v.screensaverAutoDimMinPercent
        "time_format_mode" -> v.timeFormatMode
        "date_format_mode" -> v.dateFormatMode
        else -> null
    }

    fun putIntoJson(v: DynamicWallpaperSettings, out: JSONObject) {
        out.put("dynamic_media_wallpaper_enabled", v.dynamicMediaWallpaperEnabled)
        out.put("dynamic_media_lockscreen_enabled", v.dynamicMediaLockscreenEnabled)
        out.put("dynamic_media_monet_sync_enabled", v.dynamicMediaMonetSyncEnabled)
        out.put("dynamic_media_include_ha_players", v.dynamicMediaIncludeHaPlayers)
        out.put("screensaver_auto_dim_enabled", v.screensaverAutoDimEnabled)
        out.put("screensaver_auto_dim_start_minutes", v.screensaverAutoDimStartMinutes)
        out.put("screensaver_auto_dim_ramp_minutes", v.screensaverAutoDimRampMinutes)
        out.put("screensaver_auto_dim_min_percent", v.screensaverAutoDimMinPercent)
        out.put("time_format_mode", v.timeFormatMode)
        out.put("date_format_mode", v.dateFormatMode)
    }
}
