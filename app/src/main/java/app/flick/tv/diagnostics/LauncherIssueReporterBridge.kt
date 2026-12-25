// SPDX-License-Identifier: MIT
package app.flick.tv.diagnostics

import android.content.Context
import app.flick.tv.BuildConfig
import de.faserf.issuereporter.AndroidIssueReporter
import de.faserf.issuereporter.EncryptedIssueReporterPrefs
import de.faserf.issuereporter.IssueReporterStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * App-level bridge connecting [AndroidIssueReporter] to `FlickApplication`
 * with strict opt-in (default OFF) and zero embedded credentials.
 */
object LauncherIssueReporterBridge {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var instance: AndroidIssueReporter? = null

    fun get(context: Context): AndroidIssueReporter {
        return instance ?: synchronized(this) {
            instance ?: AndroidIssueReporter(
                store = IssueReporterStore(EncryptedIssueReporterPrefs(context.applicationContext)),
            ).also { rep ->
                val cur = rep.getConfig()
                if (cur.appVersion != BuildConfig.VERSION_NAME) {
                    rep.updateConfig(cur.copy(appName = "smarthome-launcher", appVersion = BuildConfig.VERSION_NAME))
                }
                instance = rep
            }
        }
    }

    fun install(context: Context) {
        val reporter = get(context)
        reporter.installCrashHandler(context.applicationContext)
    }

    fun processPendingAsync(context: Context) {
        val reporter = get(context)
        scope.launch {
            runCatching { reporter.processPendingCrashes() }
            runCatching { reporter.flushOutbox() }
        }
    }

    fun reportUiBug(context: Context, source: String, message: String, error: Throwable? = null) {
        val reporter = get(context)
        scope.launch {
            runCatching { reporter.reportUiError(source, message, error) }
        }
    }
}
