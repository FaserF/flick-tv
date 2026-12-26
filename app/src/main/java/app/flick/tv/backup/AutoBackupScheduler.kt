// SPDX-License-Identifier: MIT
package app.flick.tv.backup

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.flick.tv.FlickApplication
import java.util.concurrent.TimeUnit

/**
 * Schedules strictly 1 automatic backup upload every 24h per client device
 * (`ExistingPeriodicWorkPolicy.KEEP`) when `autoBackupEnabled` is true.
 */
object AutoBackupScheduler {
    const val WORK_NAME = "faserf_auto_backup_24h"
    private const val PREFS_NAME = "faserf_auto_backup_state"
    private const val K_LAST_AT = "last_uploaded_at"
    private const val K_LAST_SHA = "last_uploaded_sha256"

    fun syncWithConfig(context: Context) {
        val app = context.applicationContext as? FlickApplication ?: return
        val enabled = app.ecosystem.configStore.current.autoBackupEnabled &&
            app.ecosystem.configStore.current.mediaHubUrl.isNotBlank()
        if (enabled) schedule(context) else cancel(context)
    }

    fun schedule(context: Context) {
        val wm = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull() ?: return
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<AutoBackupWorker>(24L, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun cancel(context: Context) {
        runCatching { WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME) }
    }

    fun lastUploadedAt(context: Context): Long =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getLong(K_LAST_AT, 0L)

    fun lastUploadedSha256(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(K_LAST_SHA, "").orEmpty()

    internal fun recordUpload(context: Context, sha256: String, atEpochMs: Long = System.currentTimeMillis()) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putLong(K_LAST_AT, atEpochMs)
            .putString(K_LAST_SHA, sha256)
            .apply()
    }
}
