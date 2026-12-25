// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import android.content.SharedPreferences
import org.json.JSONObject

/**
 * Modular Jellyfin-Web-style navigation & home shelf flags persisted alongside
 * [FaserfRuntimeConfig] to keep `EcosystemConfig.kt` compact and maintainable.
 */
data class ModularMediaNavConfig(
    val moviesTabEnabled: Boolean = true,
    val seriesTabEnabled: Boolean = true,
    val collectionsTabEnabled: Boolean = true,
    val seerrTabEnabled: Boolean = true,
    val liveTvTabEnabled: Boolean = true,
    val continueDirectResumeEnabled: Boolean = true,
    val homeMusicRowEnabled: Boolean = true,
    val homeJellyfinSectionsEnabled: Boolean = true,
    val pinMediaTabsToTvHome: Boolean = false,
) {
    companion object {
        fun load(prefs: SharedPreferences): ModularMediaNavConfig = ModularMediaNavConfig(
            moviesTabEnabled = prefs.getBoolean("tv_movies_tab_enabled", true),
            seriesTabEnabled = prefs.getBoolean("tv_series_tab_enabled", true),
            collectionsTabEnabled = prefs.getBoolean("tv_collections_tab_enabled", true),
            seerrTabEnabled = prefs.getBoolean("tv_seerr_tab_enabled", true),
            liveTvTabEnabled = prefs.getBoolean("tv_livetv_tab_enabled", true),
            continueDirectResumeEnabled = prefs.getBoolean("continue_direct_resume_enabled", true),
            homeMusicRowEnabled = prefs.getBoolean("home_music_row_enabled", true),
            homeJellyfinSectionsEnabled = prefs.getBoolean("home_jellyfin_sections_enabled", true),
            pinMediaTabsToTvHome = prefs.getBoolean("pin_media_tabs_to_tv_home", false),
        )

        fun save(editor: SharedPreferences.Editor, cfg: ModularMediaNavConfig): SharedPreferences.Editor =
            editor
                .putBoolean("tv_movies_tab_enabled", cfg.moviesTabEnabled)
                .putBoolean("tv_series_tab_enabled", cfg.seriesTabEnabled)
                .putBoolean("tv_collections_tab_enabled", cfg.collectionsTabEnabled)
                .putBoolean("tv_seerr_tab_enabled", cfg.seerrTabEnabled)
                .putBoolean("tv_livetv_tab_enabled", cfg.liveTvTabEnabled)
                .putBoolean("continue_direct_resume_enabled", cfg.continueDirectResumeEnabled)
                .putBoolean("home_music_row_enabled", cfg.homeMusicRowEnabled)
                .putBoolean("home_jellyfin_sections_enabled", cfg.homeJellyfinSectionsEnabled)
                .putBoolean("pin_media_tabs_to_tv_home", cfg.pinMediaTabsToTvHome)

        fun applyPatch(cur: ModularMediaNavConfig, obj: JSONObject): ModularMediaNavConfig = cur.copy(
            moviesTabEnabled = obj.optBoolean("tv_movies_tab_enabled", cur.moviesTabEnabled),
            seriesTabEnabled = obj.optBoolean("tv_series_tab_enabled", cur.seriesTabEnabled),
            collectionsTabEnabled = obj.optBoolean("tv_collections_tab_enabled", cur.collectionsTabEnabled),
            seerrTabEnabled = obj.optBoolean("tv_seerr_tab_enabled", cur.seerrTabEnabled),
            liveTvTabEnabled = obj.optBoolean("tv_livetv_tab_enabled", cur.liveTvTabEnabled),
            continueDirectResumeEnabled = obj.optBoolean("continue_direct_resume_enabled", cur.continueDirectResumeEnabled),
            homeMusicRowEnabled = obj.optBoolean("home_music_row_enabled", cur.homeMusicRowEnabled),
            homeJellyfinSectionsEnabled = obj.optBoolean("home_jellyfin_sections_enabled", cur.homeJellyfinSectionsEnabled),
            pinMediaTabsToTvHome = obj.optBoolean("pin_media_tabs_to_tv_home", cur.pinMediaTabsToTvHome),
        )

        fun getValue(cur: ModularMediaNavConfig, key: String): Any? = when (key) {
            "tv_movies_tab_enabled" -> cur.moviesTabEnabled
            "tv_series_tab_enabled" -> cur.seriesTabEnabled
            "tv_collections_tab_enabled" -> cur.collectionsTabEnabled
            "tv_seerr_tab_enabled" -> cur.seerrTabEnabled
            "tv_livetv_tab_enabled" -> cur.liveTvTabEnabled
            "continue_direct_resume_enabled" -> cur.continueDirectResumeEnabled
            "home_music_row_enabled" -> cur.homeMusicRowEnabled
            "home_jellyfin_sections_enabled" -> cur.homeJellyfinSectionsEnabled
            "pin_media_tabs_to_tv_home" -> cur.pinMediaTabsToTvHome
            else -> null
        }

        val SPECS: List<SettingSpec> = listOf(
            SettingSpec("tv_movies_tab_enabled", SettingType.Bool, "true", description = "Show Movies tab in top nav", store = "ecosystem"),
            SettingSpec("tv_series_tab_enabled", SettingType.Bool, "true", description = "Show Series tab in top nav", store = "ecosystem"),
            SettingSpec("tv_collections_tab_enabled", SettingType.Bool, "true", description = "Show Collections tab in top nav", store = "ecosystem"),
            SettingSpec("tv_seerr_tab_enabled", SettingType.Bool, "true", description = "Show Seerr Hub tab in top nav", store = "ecosystem"),
            SettingSpec("tv_livetv_tab_enabled", SettingType.Bool, "true", description = "Show Live TV tab in top nav", store = "ecosystem"),
            SettingSpec("continue_direct_resume_enabled", SettingType.Bool, "true", description = "1-click resume Continue items directly in Cinema player", store = "ecosystem"),
            SettingSpec("home_music_row_enabled", SettingType.Bool, "true", description = "Show Music Continue & Mixes shelf on Start", store = "ecosystem"),
            SettingSpec("home_jellyfin_sections_enabled", SettingType.Bool, "true", description = "Show Jellyfin HomeScreenSections shelves on Start", store = "ecosystem"),
            SettingSpec("pin_media_tabs_to_tv_home", SettingType.Bool, "false", description = "Pin individual Media sub-tabs directly onto the TV Home header", store = "ecosystem"),
        )
    }
}

/** Convenience accessor for pinning individual Media sub-tabs on the Android TV Home header. */
val FaserfRuntimeConfig.pinMediaTabsToTvHome: Boolean
    get() = modularNav.pinMediaTabsToTvHome
