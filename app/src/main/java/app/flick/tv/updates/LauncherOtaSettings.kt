// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import android.content.Context
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdatePreferencesStore

enum class LauncherAutoUpdatePolicy(val wire: String, val labelEn: String, val labelDe: String) {
    CHECK_NOTIFY("check_notify", "Check & Notify", "Prüfen & Benachrichtigen"),
    BACKGROUND_DOWNLOAD("background_download", "Background Download", "Im Hintergrund laden"),
    AUTO_INSTALL("auto_install", "Full Auto-Update", "Autom. installieren (Silent)");

    companion object {
        fun fromWire(value: String?): LauncherAutoUpdatePolicy =
            entries.firstOrNull { it.wire.equals(value?.trim(), ignoreCase = true) } ?: CHECK_NOTIFY
    }
}

enum class LauncherNotifyMode(val wire: String, val labelEn: String, val labelDe: String) {
    OS_AND_BADGE("os_and_badge", "OS & Badge", "OS & Badge"),
    IN_APP_ONLY("in_app_only", "In-App Only", "Nur In-App"),
    SILENT("silent", "Silent", "Lautlos");

    companion object {
        fun fromWire(value: String?): LauncherNotifyMode =
            entries.firstOrNull { it.wire.equals(value?.trim(), ignoreCase = true) } ?: OS_AND_BADGE
    }
}

/**
 * Pure helper functions for Launcher OTA channel and interval semantics so unit tests can
 * verify defaults (`stable` / `24h`) and smart `dev` auto-4h cadence without Robolectric.
 */
object LauncherOtaPolicyRules {
    const val DEFAULT_CHANNEL = "stable"
    const val DEFAULT_INTERVAL_HOURS = 24
    const val DEV_DEFAULT_INTERVAL_HOURS = 4
    val ALLOWED_INTERVAL_HOURS: List<Int> = listOf(0, 4, 6, 12, 24)

    fun normalizeChannel(raw: String?): UpdateChannel = when (raw?.trim()?.lowercase()) {
        "beta", "rc", "prerelease" -> UpdateChannel.BETA
        "dev", "nightly", "alpha" -> UpdateChannel.DEV
        else -> UpdateChannel.STABLE
    }

    fun normalizeIntervalHours(hours: Int): Int =
        if (hours in ALLOWED_INTERVAL_HOURS) hours else DEFAULT_INTERVAL_HOURS

    /** Switching into `dev` automatically promotes the check interval to `4h` unless overridden explicitly. */
    fun effectiveIntervalForChannelChange(
        previous: UpdateChannel,
        next: UpdateChannel,
        currentIntervalHours: Int,
        explicitIntervalHours: Int? = null,
    ): Int {
        if (explicitIntervalHours != null) return normalizeIntervalHours(explicitIntervalHours)
        if (next == UpdateChannel.DEV && previous != UpdateChannel.DEV) return DEV_DEFAULT_INTERVAL_HOURS
        return normalizeIntervalHours(currentIntervalHours)
    }

    fun isSnoozed(snoozedUntilMs: Long, nowMs: Long): Boolean =
        snoozedUntilMs > 0L && nowMs < snoozedUntilMs

    fun shouldSkipVersion(candidate: String, ignoredVersion: String?, snoozedUntilMs: Long, nowMs: Long): Boolean {
        val clean = candidate.trim().removePrefix("v")
        if (ignoredVersion != null && ignoredVersion.trim().removePrefix("v").equals(clean, ignoreCase = true)) {
            return true
        }
        return isSnoozed(snoozedUntilMs, nowMs)
    }
}

/**
 * Local SharedPreferences store complementing `repo-template`'s [UpdatePreferencesStore]
 * for 3-channel selection (`stable`/`beta`/`dev`), `4h` dev cadence, 3-tier auto-update,
 * silent install toggle, notification mode, playback deferral, and snooze state.
 */
class LauncherOtaSettings(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val basePrefs by lazy { UpdatePreferencesStore(app) }

    var channel: UpdateChannel
        get() = LauncherOtaPolicyRules.normalizeChannel(
            prefs.getString(KEY_CHANNEL, if (basePrefs.includePrerelease) "dev" else LauncherOtaPolicyRules.DEFAULT_CHANNEL),
        )
        set(value) {
            setChannel(value)
        }

    var checkIntervalHours: Int
        get() = LauncherOtaPolicyRules.normalizeIntervalHours(
            prefs.getInt(KEY_INTERVAL_HOURS, LauncherOtaPolicyRules.DEFAULT_INTERVAL_HOURS),
        )
        set(value) {
            prefs.edit().putInt(KEY_INTERVAL_HOURS, LauncherOtaPolicyRules.normalizeIntervalHours(value)).apply()
        }

    var autoUpdatePolicy: LauncherAutoUpdatePolicy
        get() = LauncherAutoUpdatePolicy.fromWire(prefs.getString(KEY_AUTO_POLICY, LauncherAutoUpdatePolicy.CHECK_NOTIFY.wire))
        set(value) {
            prefs.edit().putString(KEY_AUTO_POLICY, value.wire).apply()
        }

    var silentInstallEnabled: Boolean
        get() = prefs.getBoolean(KEY_SILENT_INSTALL, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SILENT_INSTALL, value).apply()
        }

    var notifyMode: LauncherNotifyMode
        get() = LauncherNotifyMode.fromWire(prefs.getString(KEY_NOTIFY_MODE, LauncherNotifyMode.OS_AND_BADGE.wire))
        set(value) {
            prefs.edit().putString(KEY_NOTIFY_MODE, value.wire).apply()
        }

    var deferDuringPlayback: Boolean
        get() = prefs.getBoolean(KEY_DEFER_PLAYBACK, true)
        set(value) {
            prefs.edit().putBoolean(KEY_DEFER_PLAYBACK, value).apply()
        }

    var snoozedUntilEpochMs: Long
        get() = prefs.getLong(KEY_SNOOZED_UNTIL, 0L)
        set(value) {
            prefs.edit().putLong(KEY_SNOOZED_UNTIL, value).apply()
        }

    var lastLaunchedVersion: String
        get() = prefs.getString(KEY_LAST_LAUNCHED_VERSION, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_LAST_LAUNCHED_VERSION, value.trim()).apply()
        }

    /**
     * Persists [newChannel] and returns the effective check interval in hours.
     * Automatically sets interval to `4h` when entering `dev` from another channel.
     */
    fun setChannel(newChannel: UpdateChannel, explicitIntervalHours: Int? = null): Int {
        val prev = LauncherOtaPolicyRules.normalizeChannel(
            prefs.getString(KEY_CHANNEL, LauncherOtaPolicyRules.DEFAULT_CHANNEL),
        )
        val nextInterval = LauncherOtaPolicyRules.effectiveIntervalForChannelChange(
            previous = prev,
            next = newChannel,
            currentIntervalHours = checkIntervalHours,
            explicitIntervalHours = explicitIntervalHours,
        )
        prefs.edit()
            .putString(KEY_CHANNEL, newChannel.wire)
            .putInt(KEY_INTERVAL_HOURS, nextInterval)
            .apply()
        basePrefs.includePrerelease = (newChannel != UpdateChannel.STABLE)
        return nextInterval
    }

    fun isSnoozed(nowMs: Long = System.currentTimeMillis()): Boolean =
        LauncherOtaPolicyRules.isSnoozed(snoozedUntilEpochMs, nowMs)

    fun snoozeForHours(hours: Int = 24, nowMs: Long = System.currentTimeMillis()) {
        snoozedUntilEpochMs = nowMs + hours.coerceAtLeast(1) * 3_600_000L
    }

    fun clearSnooze() {
        snoozedUntilEpochMs = 0L
    }

    fun shouldSkipVersion(version: String, nowMs: Long = System.currentTimeMillis()): Boolean =
        LauncherOtaPolicyRules.shouldSkipVersion(version, basePrefs.ignoredVersion, snoozedUntilEpochMs, nowMs)

    fun consumeVersionUpgrade(currentVersion: String): Boolean {
        val prev = lastLaunchedVersion
        val clean = currentVersion.trim()
        if (clean.isBlank()) return false
        lastLaunchedVersion = clean
        return prev.isNotBlank() && prev != clean
    }

    companion object {
        const val PREFS_NAME = "launcher_ota_settings"
        private const val KEY_CHANNEL = "channel"
        private const val KEY_INTERVAL_HOURS = "check_interval_hours"
        private const val KEY_AUTO_POLICY = "auto_update_policy"
        private const val KEY_SILENT_INSTALL = "silent_install"
        private const val KEY_NOTIFY_MODE = "notify_mode"
        private const val KEY_DEFER_PLAYBACK = "defer_during_playback"
        private const val KEY_SNOOZED_UNTIL = "snoozed_until_ms"
        private const val KEY_LAST_LAUNCHED_VERSION = "last_launched_version"
    }
}
