// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import de.faserf.updater.UpdatePreferencesStore
import java.util.concurrent.TimeUnit

/**
 * WorkManager scheduler supporting exact `4h` / `6h` / `12h` / `24h` periodic checks
 * (or cancellation when set to `0` / Manual) plus a deferred startup check (~30s).
 */
object LauncherOtaScheduler {
    private const val PERIODIC_WORK_NAME = "launcher_ota_periodic_check"
    private const val STARTUP_WORK_NAME = "launcher_ota_startup_check"

    fun reschedule(context: Context) {
        val app = context.applicationContext
        val ota = LauncherOtaSettings(app)
        val basePrefs = UpdatePreferencesStore(app)
        val wm = runCatching { WorkManager.getInstance(app) }.getOrNull() ?: return

        val hours = ota.checkIntervalHours
        if (!basePrefs.backgroundNotificationsEnabled || hours <= 0) {
            wm.cancelUniqueWork(PERIODIC_WORK_NAME)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (basePrefs.wifiOnlyMeteredGuard) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<LauncherOtaBackgroundWorker>(hours.toLong(), TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        wm.enqueueUniquePeriodicWork(PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun scheduleStartupCheck(context: Context, delaySeconds: Long = 30L) {
        val app = context.applicationContext
        val basePrefs = UpdatePreferencesStore(app)
        val ota = LauncherOtaSettings(app)
        if (!basePrefs.backgroundNotificationsEnabled || ota.checkIntervalHours <= 0) return
        val wm = runCatching { WorkManager.getInstance(app) }.getOrNull() ?: return
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (basePrefs.wifiOnlyMeteredGuard) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<LauncherOtaBackgroundWorker>()
            .setInitialDelay(delaySeconds.coerceAtLeast(0L), TimeUnit.SECONDS)
            .setConstraints(constraints)
            .build()
        wm.enqueueUniqueWork(STARTUP_WORK_NAME, ExistingWorkPolicy.KEEP, request)
    }

    fun cancelAll(context: Context) {
        val wm = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull() ?: return
        wm.cancelUniqueWork(PERIODIC_WORK_NAME)
        wm.cancelUniqueWork(STARTUP_WORK_NAME)
    }
}
