// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import app.flick.tv.apps.AppEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ln

/**
 * Local recency & frequency app scorer backed by `UsageStatsManager`.
 * Returns empty scores cleanly when Usage Access permission is not granted.
 */
object PhoneUsageScorer {
    fun hasUsageAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        return runCatching {
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            } else {
                appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            }
            mode == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)
    }

    suspend fun rankSuggested(
        context: Context,
        apps: List<AppEntry>,
        excludePackages: Set<String> = emptySet(),
        limit: Int = 6,
    ): List<AppEntry> = withContext(Dispatchers.IO) {
        if (!hasUsageAccess(context)) return@withContext emptyList()
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return@withContext emptyList()
        val now = System.currentTimeMillis()
        val weekAgo = now - 7L * 86_400_000L
        val stats = runCatching {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, weekAgo, now).orEmpty()
        }.getOrDefault(emptyList())
        if (stats.isEmpty()) return@withContext emptyList()

        val scoreByPkg = HashMap<String, Double>()
        for (st in stats) {
            val pkg = st.packageName ?: continue
            if (pkg == context.packageName || pkg in excludePackages || st.totalTimeInForeground <= 0L) continue
            val ageHours = ((now - st.lastTimeUsed).coerceAtLeast(0L) / 3_600_000.0)
            val recency = 1.0 / (1.0 + ageHours / 12.0)
            val durationScore = ln(1.0 + st.totalTimeInForeground / 60_000.0)
            val combined = recency * 2.5 + durationScore
            scoreByPkg[pkg] = (scoreByPkg[pkg] ?: 0.0) + combined
        }

        val byPkg = apps.filterNot { it.isPrivateSpace }.associateBy { it.packageName }
        scoreByPkg.entries
            .sortedByDescending { it.value }
            .mapNotNull { byPkg[it.key] }
            .take(limit)
    }
}
