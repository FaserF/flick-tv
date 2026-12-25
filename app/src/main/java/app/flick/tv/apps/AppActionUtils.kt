// SPDX-License-Identifier: MIT
package app.flick.tv.apps

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import app.flick.tv.phone.PhoneRecentAppsTracker
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.PrivilegeCommandExecutor
import de.faserf.hamqtt.PrivilegeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class RunningDetectionSource {
    EXACT_PRIVILEGED,
    HEURISTIC,
    NONE,
}

data class AppRunningState(
    val isRunning: Boolean,
    val source: RunningDetectionSource,
    val isStoppedFlag: Boolean = false,
)

data class AppMetadataSummary(
    val versionName: String?,
    val installerPackage: String?,
    val isVirtualOrPwa: Boolean,
)

enum class StoreTarget {
    PLAY_STORE,
    AURORA,
    F_DROID_WEB,
    PLAY_WEB,
}

sealed interface ForceStopOutcome {
    data class StoppedSilently(val usedMode: PrivilegeMode) : ForceStopOutcome
    data object OpenedAppInfoFallback : ForceStopOutcome
    data object Skipped : ForceStopOutcome
}

/**
 * Shared smart app-management utilities for Mobile and TV long-press menus:
 * hybrid background-running detection, safe privileged Force Stop with App Info fallback,
 * smart Store resolution (Play Store -> Aurora -> Web / F-Droid), and version metadata.
 */
object AppActionUtils {
    private const val TAG = "AppActionUtils"
    private const val PLAY_STORE_PKG = "com.android.vending"
    private const val AURORA_STORE_PKG = "com.aurora.store"
    private const val DEFAULT_RECENCY_WINDOW_MS = 30L * 60L * 1000L
    private const val PRIV_CHECK_TIMEOUT_MS = 2_000L
    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9._]+$")

    /** Strict allowlist validation before passing any package name to shell commands. */
    fun isValidPackageName(packageName: String): Boolean =
        packageName.isNotBlank() && packageName.length <= 255 && PACKAGE_NAME_REGEX.matches(packageName)

    /** Virtual apps, PWAs, and the launcher itself should never show Force Stop / Store actions. */
    fun isExcludedFromSystemActions(packageName: String, selfPackageName: String): Boolean {
        val pkg = packageName.trim()
        if (pkg.isBlank()) return true
        if (pkg == selfPackageName) return true
        return pkg.startsWith("virtual.") ||
            pkg.startsWith("de.faserf.virtual.") ||
            pkg.startsWith("pwa.")
    }

    /** Formats a raw `versionName` into a subtle `"vX.Y.Z"` badge label, or `null` when blank. */
    fun formatVersionLabel(versionName: String?): String? {
        val clean = versionName?.trim().orEmpty()
        if (clean.isEmpty()) return null
        val normalized = if (clean.startsWith("v", ignoreCase = true)) clean.substring(1) else clean
        return if (normalized.isBlank()) null else "v$normalized"
    }

    /**
     * Pure heuristic evaluation for whether an app is likely running in the background
     * when privileged process inspection is unavailable.
     */
    fun evaluateHeuristicRunning(
        isStoppedFlag: Boolean,
        isInRecentApps: Boolean,
        lastUsedMsAgo: Long?,
        hasActiveNotification: Boolean,
        recencyWindowMs: Long = DEFAULT_RECENCY_WINDOW_MS,
    ): AppRunningState {
        if (isStoppedFlag) {
            return AppRunningState(isRunning = false, source = RunningDetectionSource.NONE, isStoppedFlag = true)
        }
        val recentlyUsed = lastUsedMsAgo != null && lastUsedMsAgo in 0L..recencyWindowMs
        return if (isInRecentApps || recentlyUsed || hasActiveNotification) {
            AppRunningState(isRunning = true, source = RunningDetectionSource.HEURISTIC, isStoppedFlag = false)
        } else {
            AppRunningState(isRunning = false, source = RunningDetectionSource.NONE, isStoppedFlag = false)
        }
    }

    /**
     * Pure store resolution order:
     * - F-Droid-installed apps prefer F-Droid web first.
     * - All other apps prefer Google Play Store -> Aurora Store -> Play Web.
     */
    fun resolveStoreOrder(
        installerPackage: String?,
        hasPlayStore: Boolean,
        hasAurora: Boolean,
    ): List<StoreTarget> {
        val isFdroidInstaller = installerPackage?.startsWith("org.fdroid.fdroid") == true
        val order = ArrayList<StoreTarget>(4)
        if (isFdroidInstaller) order += StoreTarget.F_DROID_WEB
        if (hasPlayStore) order += StoreTarget.PLAY_STORE
        if (hasAurora) order += StoreTarget.AURORA
        order += StoreTarget.PLAY_WEB
        if (!isFdroidInstaller) order += StoreTarget.F_DROID_WEB
        return order.distinct()
    }

    fun readAppMetadata(context: Context, packageName: String): AppMetadataSummary {
        if (isExcludedFromSystemActions(packageName, context.packageName)) {
            return AppMetadataSummary(versionName = null, installerPackage = null, isVirtualOrPwa = true)
        }
        val pm = context.packageManager
        val versionName = runCatching {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, 0).versionName
        }.getOrNull()
        val installer = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pm.getInstallSourceInfo(packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                pm.getInstallerPackageName(packageName)
            }
        }.getOrNull()
        return AppMetadataSummary(
            versionName = versionName,
            installerPackage = installer,
            isVirtualOrPwa = false,
        )
    }

    /**
     * Hybrid background check:
     * 1. Excludes virtual/PWA/self packages and immediately returns false if `FLAG_STOPPED` is set.
     * 2. If Shizuku or Root is available, runs exact `pidof <pkg>` check with a short timeout.
     * 3. Falls back to `PhoneRecentAppsTracker` + `UsageStatsManager` (30 min window) + active notification.
     */
    suspend fun detectBackgroundState(
        context: Context,
        packageName: String,
        hasActiveNotification: Boolean = false,
    ): AppRunningState = withContext(Dispatchers.IO) {
        if (isExcludedFromSystemActions(packageName, context.packageName) || !isValidPackageName(packageName)) {
            return@withContext AppRunningState(isRunning = false, source = RunningDetectionSource.NONE)
        }
        val isStopped = runCatching {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            (info.flags and ApplicationInfo.FLAG_STOPPED) != 0
        }.getOrDefault(false)
        if (isStopped) {
            return@withContext AppRunningState(isRunning = false, source = RunningDetectionSource.NONE, isStoppedFlag = true)
        }

        val canQueryPrivileged = PrivilegeCommandExecutor.isShizukuAvailable(context) ||
            PrivilegeCommandExecutor.isRootAvailable()
        if (canQueryPrivileged) {
            val privResult = withTimeoutOrNull(PRIV_CHECK_TIMEOUT_MS) {
                PrivilegeCommandExecutor.execute(
                    context = context,
                    command = "pidof $packageName",
                    preferredMode = PrivilegeMode.AUTO,
                )
            }
            if (privResult != null && privResult.succeeded) {
                val hasPid = privResult.output.trim().split(Regex("\\s+")).any { it.toIntOrNull() != null }
                return@withContext AppRunningState(
                    isRunning = hasPid,
                    source = if (hasPid) RunningDetectionSource.EXACT_PRIVILEGED else RunningDetectionSource.NONE,
                    isStoppedFlag = false,
                )
            }
        }

        val inRecent = packageName in PhoneRecentAppsTracker.recentList()
        val lastUsedAgo = queryLastUsedMsAgo(context, packageName)
        evaluateHeuristicRunning(
            isStoppedFlag = false,
            isInRecentApps = inRecent,
            lastUsedMsAgo = lastUsedAgo,
            hasActiveNotification = hasActiveNotification,
        )
    }

    /**
     * Silently runs `am force-stop <pkg>` via Shizuku/ADB/Root when available.
     * Falls back to [onOpenAppInfo] so the user can tap Force Stop directly in Android Settings.
     */
    suspend fun forceStopApp(
        context: Context,
        packageName: String,
        onOpenAppInfo: () -> Unit,
    ): ForceStopOutcome {
        if (isExcludedFromSystemActions(packageName, context.packageName) || !isValidPackageName(packageName)) {
            return ForceStopOutcome.Skipped
        }
        val result = runCatching {
            PrivilegeCommandExecutor.execute(
                context = context,
                command = "am force-stop $packageName",
                preferredMode = PrivilegeMode.AUTO,
            )
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Force stop execution failed for $packageName", err)
        }.getOrNull()

        if (result != null && result.succeeded) {
            PhoneRecentAppsTracker.remove(packageName)
            return ForceStopOutcome.StoppedSilently(result.usedMode)
        }
        withContext(Dispatchers.Main) { onOpenAppInfo() }
        return ForceStopOutcome.OpenedAppInfoFallback
    }

    /** Opens the app's listing in the best available store (Play Store preferred, Aurora/Web/F-Droid fallback). */
    fun openInSmartStore(context: Context, packageName: String): Boolean {
        if (isExcludedFromSystemActions(packageName, context.packageName) || !isValidPackageName(packageName)) {
            return false
        }
        val metadata = readAppMetadata(context, packageName)
        val hasPlay = isPackageInstalled(context, PLAY_STORE_PKG)
        val hasAurora = isPackageInstalled(context, AURORA_STORE_PKG)
        val order = resolveStoreOrder(metadata.installerPackage, hasPlay, hasAurora)
        val marketUri = Uri.parse("market://details?id=$packageName")

        for (target in order) {
            val intent = when (target) {
                StoreTarget.PLAY_STORE -> Intent(Intent.ACTION_VIEW, marketUri).setPackage(PLAY_STORE_PKG)
                StoreTarget.AURORA -> Intent(Intent.ACTION_VIEW, marketUri).setPackage(AURORA_STORE_PKG)
                StoreTarget.PLAY_WEB -> Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://play.google.com/store/apps/details?id=$packageName"),
                )
                StoreTarget.F_DROID_WEB -> Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://f-droid.org/packages/$packageName/"),
                )
            }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val opened = runCatching {
                context.startActivity(intent)
                true
            }.onFailure { err ->
                FaserfLogger.d(TAG, "Store target $target failed for $packageName: ${err.message}")
            }.getOrDefault(false)
            if (opened) return true
        }
        return false
    }

    fun openAppInfo(context: Context, packageName: String): Boolean {
        if (isExcludedFromSystemActions(packageName, context.packageName)) return false
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            true
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Unable to open App Info for $packageName", err)
        }.getOrDefault(false)
    }

    private fun isPackageInstalled(context: Context, packageName: String): Boolean = runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(packageName, 0)
        true
    }.getOrDefault(false)

    private fun queryLastUsedMsAgo(context: Context, packageName: String): Long? = runCatching {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return@runCatching null
        val now = System.currentTimeMillis()
        val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - DEFAULT_RECENCY_WINDOW_MS, now)
            .orEmpty()
        val match = stats.filter { it.packageName == packageName }.maxByOrNull { it.lastTimeUsed }
            ?: return@runCatching null
        if (match.lastTimeUsed <= 0L) null else (now - match.lastTimeUsed).coerceAtLeast(0L)
    }.getOrNull()
}
