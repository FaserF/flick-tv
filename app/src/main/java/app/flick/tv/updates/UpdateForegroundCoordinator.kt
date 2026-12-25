// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import java.lang.ref.WeakReference

/**
 * Tracks the active foreground Activity so downloads completing while backgrounded or after
 * returning from `ACTION_MANAGE_UNKNOWN_APP_SOURCES` auto-resume installation cleanly.
 */
object UpdateForegroundCoordinator {
    @Volatile
    private var installed = false

    @Volatile
    private var resumedRef: WeakReference<Activity>? = null

    @Volatile
    private var pendingInstallAction: ((Activity) -> Unit)? = null

    fun install(application: Application) {
        if (installed) return
        installed = true
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                resumedRef = WeakReference(activity)
                flushPending(activity)
            }

            override fun onActivityPaused(activity: Activity) {
                if (resumedRef?.get() === activity) resumedRef = null
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    fun currentActivity(): Activity? = resumedRef?.get()?.takeUnless { it.isFinishing || it.isDestroyed }

    /**
     * Runs [action] immediately on the foreground activity, or queues it until the user returns
     * to the app (or grants `REQUEST_INSTALL_PACKAGES`).
     */
    fun runOrDeferInstall(action: (Activity) -> Unit, requireInstallPermission: Boolean = true) {
        val act = currentActivity()
        if (act != null && (!requireInstallPermission || canRequestPackageInstalls(act))) {
            pendingInstallAction = null
            action(act)
        } else {
            pendingInstallAction = action
        }
    }

    fun clearPending() {
        pendingInstallAction = null
    }

    fun canRequestPackageInstalls(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    private fun flushPending(activity: Activity) {
        val action = pendingInstallAction ?: return
        if (!canRequestPackageInstalls(activity)) return
        pendingInstallAction = null
        action(activity)
    }
}
