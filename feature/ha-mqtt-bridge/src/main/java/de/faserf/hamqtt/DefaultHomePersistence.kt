// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import de.faserf.common.FaserfLogger

/**
 * Persists and self-heals the default HOME launcher role on Android TV / Google TV.
 *
 * Some OEM / Google TV firmware clears the preferred HOME activity on reboot or after
 * `PACKAGE_CHANGED` broadcasts triggered by toggling `<activity-alias>` components.
 * This helper tracks user intent, builds official `cmd role` / `cmd package` restore
 * commands, and applies them best-effort via [PrivilegeCommandExecutor] on boot,
 * package update, setup completion, and cold start.
 */
object DefaultHomePersistence {
    private const val TAG = "DefaultHomePersistence"
    private const val PREFS_NAME = "faserf_default_home_prefs"
    private const val KEY_CONFIGURED = "default_home_configured"
    private const val KEY_LAST_RESTORE_MS = "default_home_last_restore_ms"
    const val DEFAULT_HOME_ACTIVITY = "app.flick.tv.MainActivity"
    const val AUTO_RESTORE_COOLDOWN_MS = 60_000L

    fun resolveDefaultHomeCommands(
        packageName: String,
        homeActivityClass: String = DEFAULT_HOME_ACTIVITY,
    ): List<String> {
        val pkg = packageName.trim()
        val cls = homeActivityClass.trim().ifBlank { DEFAULT_HOME_ACTIVITY }
        if (pkg.isBlank()) return emptyList()
        return listOf(
            "cmd role add-role-holder --user 0 android.app.role.HOME $pkg",
            "cmd package set-home-activity --user 0 $pkg/$cls",
        )
    }

    fun shouldAttemptAutoRestore(
        isTv: Boolean,
        wasConfigured: Boolean,
        currentlyDefault: Boolean,
        nowMs: Long,
        lastAttemptMs: Long,
        cooldownMs: Long = AUTO_RESTORE_COOLDOWN_MS,
    ): Boolean {
        if (!isTv || !wasConfigured || currentlyDefault) return false
        if (lastAttemptMs > 0L && nowMs - lastAttemptMs < cooldownMs) return false
        return true
    }

    fun isConfigured(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CONFIGURED, false)

    fun markConfigured(context: Context, configured: Boolean) {
        prefs(context).edit().putBoolean(KEY_CONFIGURED, configured).apply()
    }

    fun isHomeRoleOrDefaultHeld(context: Context): Boolean {
        val pkg = context.packageName
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val held = runCatching {
                val rm = context.getSystemService(Context.ROLE_SERVICE) as? RoleManager
                rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME) && rm.isRoleHeld(RoleManager.ROLE_HOME)
            }.getOrDefault(false)
            if (held) return true
        }
        return runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolved = context.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            resolved?.activityInfo?.packageName == pkg
        }.getOrDefault(false)
    }

    suspend fun attemptPrivilegedRestore(
        context: Context,
        adbClient: LocalAdbShellClient? = null,
        adbHost: String = "127.0.0.1",
        adbPort: Int = 5555,
        ignoreCooldown: Boolean = false,
    ): Boolean {
        val appCtx = context.applicationContext
        val now = System.currentTimeMillis()
        val last = prefs(appCtx).getLong(KEY_LAST_RESTORE_MS, 0L)
        if (!ignoreCooldown && last > 0L && now - last < AUTO_RESTORE_COOLDOWN_MS) {
            return false
        }
        prefs(appCtx).edit().putLong(KEY_LAST_RESTORE_MS, now).apply()

        val commands = resolveDefaultHomeCommands(appCtx.packageName)
        var anySucceeded = false
        for (cmd in commands) {
            val res = runCatching {
                PrivilegeCommandExecutor.execute(
                    context = appCtx,
                    command = cmd,
                    preferredMode = PrivilegeMode.AUTO,
                    adbClient = adbClient,
                    adbHost = adbHost.ifBlank { "127.0.0.1" },
                    adbPort = adbPort.takeIf { it > 0 } ?: 5555,
                )
            }.onFailure { err ->
                FaserfLogger.w(TAG, "Default home restore command failed ($cmd): ${err.message}", err)
            }.getOrNull()
            if (res?.succeeded == true) {
                anySucceeded = true
            }
        }
        if (anySucceeded || isHomeRoleOrDefaultHeld(appCtx)) {
            markConfigured(appCtx, true)
            return true
        }
        return false
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
