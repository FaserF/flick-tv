// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import android.content.SharedPreferences
import org.json.JSONObject

/**
 * Strict opt-in launcher soundscape configuration helpers for [FaserfRuntimeConfig].
 */
object LauncherSoundscapeConfig {
    const val KEY_ENABLED = "launcher_soundscapes_enabled"
    const val KEY_PROFILE = "launcher_soundscape_profile"
    const val KEY_VOLUME_PCT = "launcher_soundscape_volume_pct"

    const val PROFILE_WARM_FELT_MARIMBA = "warm_felt_marimba"
    const val PROFILE_PENTATONIC_RAINDROP_GLASS = "pentatonic_raindrop_glass"
    const val PROFILE_VELVET_AIR_ZEN_CHIME = "velvet_air_zen_chime"

    const val DEFAULT_ENABLED = false
    const val DEFAULT_PROFILE = PROFILE_WARM_FELT_MARIMBA
    const val DEFAULT_VOLUME_PCT = 65

    val VALID_PROFILES: List<String> = listOf(
        PROFILE_WARM_FELT_MARIMBA,
        PROFILE_PENTATONIC_RAINDROP_GLASS,
        PROFILE_VELVET_AIR_ZEN_CHIME,
    )

    val SPECS: List<SettingSpec> = listOf(
        SettingSpec(
            KEY_ENABLED,
            SettingType.Bool,
            DEFAULT_ENABLED.toString(),
            description = "Enable subtle ambient launcher UI soundscapes (strict opt-in)",
            store = "ecosystem",
        ),
        SettingSpec(
            KEY_PROFILE,
            SettingType.Enum,
            DEFAULT_PROFILE,
            enumValues = VALID_PROFILES,
            description = "Ambient soundscape timbre profile",
            store = "ecosystem",
        ),
        SettingSpec(
            KEY_VOLUME_PCT,
            SettingType.Int,
            DEFAULT_VOLUME_PCT.toString(),
            0.0,
            100.0,
            description = "Ambient launcher soundscape volume percentage (0-100)",
            store = "ecosystem",
        ),
    )

    val KEYS: Set<String> = SPECS.mapTo(linkedSetOf()) { it.key }

    fun normalizeProfile(raw: String?): String =
        VALID_PROFILES.firstOrNull { it.equals(raw?.trim(), ignoreCase = true) } ?: DEFAULT_PROFILE

    fun normalizeVolumePct(raw: Int): Int = raw.coerceIn(0, 100)

    fun loadEnabled(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(KEY_ENABLED, DEFAULT_ENABLED)

    fun loadProfile(prefs: SharedPreferences): String =
        normalizeProfile(prefs.getString(KEY_PROFILE, DEFAULT_PROFILE))

    fun loadVolumePct(prefs: SharedPreferences): Int =
        normalizeVolumePct(prefs.getInt(KEY_VOLUME_PCT, DEFAULT_VOLUME_PCT))

    fun save(editor: SharedPreferences.Editor, c: FaserfRuntimeConfig): SharedPreferences.Editor = editor
        .putBoolean(KEY_ENABLED, c.launcherSoundscapesEnabled)
        .putString(KEY_PROFILE, normalizeProfile(c.launcherSoundscapeProfile))
        .putInt(KEY_VOLUME_PCT, normalizeVolumePct(c.launcherSoundscapeVolumePct))

    fun writeDelta(
        prev: FaserfRuntimeConfig,
        next: FaserfRuntimeConfig,
        b: (String, Boolean, Boolean) -> Unit,
        i: (String, Int, Int) -> Unit,
        s: (String, String, String) -> Unit,
    ) {
        b(KEY_ENABLED, prev.launcherSoundscapesEnabled, next.launcherSoundscapesEnabled)
        s(KEY_PROFILE, prev.launcherSoundscapeProfile, normalizeProfile(next.launcherSoundscapeProfile))
        i(KEY_VOLUME_PCT, prev.launcherSoundscapeVolumePct, normalizeVolumePct(next.launcherSoundscapeVolumePct))
    }

    fun getValue(c: FaserfRuntimeConfig, key: String): Any? = when (key) {
        KEY_ENABLED -> c.launcherSoundscapesEnabled
        KEY_PROFILE -> c.launcherSoundscapeProfile
        KEY_VOLUME_PCT -> c.launcherSoundscapeVolumePct
        else -> null
    }

    fun putIntoJson(c: FaserfRuntimeConfig, out: JSONObject) {
        out.put(KEY_ENABLED, c.launcherSoundscapesEnabled)
        out.put(KEY_PROFILE, normalizeProfile(c.launcherSoundscapeProfile))
        out.put(KEY_VOLUME_PCT, normalizeVolumePct(c.launcherSoundscapeVolumePct))
    }
}
