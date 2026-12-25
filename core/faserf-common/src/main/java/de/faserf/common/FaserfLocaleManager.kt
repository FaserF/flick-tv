// SPDX-License-Identifier: MIT
package de.faserf.common

import android.app.LocaleManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.LocaleList
import android.provider.Settings
import java.util.Locale

/**
 * Unified EN (default) + DE locale resolver and live Android per-app locale sync.
 *
 * Resolution rules:
 * - `"en"` -> [Locale.ENGLISH]
 * - `"de"` -> [Locale.GERMAN]
 * - `"system"` (default) -> [Locale.GERMAN] when OS locale is German, otherwise [Locale.ENGLISH]
 */
object FaserfLocaleManager {
    const val MODE_SYSTEM = "system"
    const val MODE_EN = "en"
    const val MODE_DE = "de"
    val VALID_MODES: List<String> = listOf(MODE_SYSTEM, MODE_EN, MODE_DE)

    private const val PREFS_NAME = "faserf_locale_fast"
    private const val KEY_APP_LANGUAGE = "app_language"

    fun normalizeMode(raw: String?): String = when (raw?.trim()?.lowercase(Locale.ROOT)) {
        MODE_EN -> MODE_EN
        MODE_DE -> MODE_DE
        else -> MODE_SYSTEM
    }

    fun resolveLocale(mode: String?, systemLocale: Locale = Locale.getDefault()): Locale =
        when (normalizeMode(mode)) {
            MODE_EN -> Locale.ENGLISH
            MODE_DE -> Locale.GERMAN
            else -> if (systemLocale.language.equals("de", ignoreCase = true)) {
                Locale.GERMAN
            } else {
                Locale.ENGLISH
            }
        }

    /**
     * Reads the active app locale mode. On Android 13–17+ (API 33+), `LocaleManager.applicationLocales`
     * is the Single Source of Truth so changes made in OS Per-App Language Settings always win.
     */
    fun readPersistedMode(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val platformMode = readPlatformPerAppLocaleModeOrNull(context)
            if (platformMode != null) {
                persistFastMode(context, platformMode)
                return platformMode
            }
        }
        return runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_APP_LANGUAGE, MODE_SYSTEM)
                .let(::normalizeMode)
        }.getOrDefault(MODE_SYSTEM)
    }

    /** Returns Android 13+ System Per-App Language override (`MODE_SYSTEM` when cleared by user), or `null` if unavailable. */
    private fun readPlatformPerAppLocaleModeOrNull(context: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return runCatching {
            val lm = context.getSystemService(LocaleManager::class.java) ?: return@runCatching null
            val locales = lm.applicationLocales
            if (locales.isEmpty) MODE_SYSTEM
            else normalizeMode(locales.get(0)?.language)
        }.getOrNull()
    }

    /** Reads Android 13+ System Per-App Language override when set outside the app. */
    fun readPlatformPerAppLocaleMode(context: Context): String =
        readPlatformPerAppLocaleModeOrNull(context) ?: MODE_SYSTEM

    /** Builds the native Android 13–17+ Per-App Language settings intent for [packageName]. */
    fun buildSystemAppLocaleSettingsIntent(packageName: String): Intent {
        val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Settings.ACTION_APP_LOCALE_SETTINGS
        } else {
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS
        }
        return Intent(action, Uri.parse("package:$packageName")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Mirrors the active language choice to lightweight prefs for cold-start `attachBaseContext`. */
    fun persistFastMode(context: Context, mode: String) {
        val normalized = normalizeMode(mode)
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_APP_LANGUAGE, normalized)
                .apply()
        }
    }

    /** Returns a configuration-wrapped [Context] for instant Compose recomposition without restart. */
    fun wrapContext(base: Context, mode: String?): Context {
        val targetLocale = resolveLocale(mode)
        val config = Configuration(base.resources.configuration)
        config.setLocale(targetLocale)
        config.setLocales(LocaleList(targetLocale))
        return base.createConfigurationContext(config)
    }

    /** Syncs Android 13+ (API 33+) system Per-App Language settings and updates fast cache. */
    fun syncPlatformPerAppLocale(context: Context, mode: String) {
        val normalized = normalizeMode(mode)
        persistFastMode(context, normalized)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                val lm = context.getSystemService(LocaleManager::class.java) ?: return@runCatching
                lm.applicationLocales = when (normalized) {
                    MODE_EN -> LocaleList.forLanguageTags("en")
                    MODE_DE -> LocaleList.forLanguageTags("de")
                    else -> LocaleList.getEmptyLocaleList()
                }
            }
        }
    }
}

fun Context.withAppLocale(mode: String?): Context = FaserfLocaleManager.wrapContext(this, mode)
