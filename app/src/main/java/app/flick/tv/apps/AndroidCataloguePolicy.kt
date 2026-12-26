// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.apps

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build

internal object AndroidCataloguePolicy {
    const val INVALIDATE_DEBOUNCE_MS = 1_500L

    /**
     * Filters noisy `ACTION_PACKAGE_CHANGED` broadcasts (own alias toggles or
     * component-only `EXTRA_DONT_KILL_APP` updates from background services) so
     * the TV launcher does not reload its entire app catalogue during idle operation.
     */
    fun shouldInvalidateForPackageIntent(
        action: String?,
        pkgName: String?,
        ownPackage: String,
        dontKillApp: Boolean,
    ): Boolean {
        if (action == Intent.ACTION_PACKAGE_CHANGED) {
            if (!pkgName.isNullOrBlank() && pkgName == ownPackage) return false
            if (dontKillApp) return false
        }
        return true
    }

    fun registerPackageObservers(context: Context, receiver: BroadcastReceiver) {
        fun observe(filter: IntentFilter) {
            if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else @Suppress("DEPRECATION") context.registerReceiver(receiver, filter)
        }
        observe(IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        })
        observe(IntentFilter().apply {
            addAction(Intent.ACTION_LOCALE_CHANGED)
            addAction(Intent.ACTION_EXTERNAL_APPLICATIONS_AVAILABLE)
            addAction(Intent.ACTION_EXTERNAL_APPLICATIONS_UNAVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                addAction(Intent.ACTION_PROFILE_AVAILABLE)
                addAction(Intent.ACTION_PROFILE_UNAVAILABLE)
                addAction(Intent.ACTION_PROFILE_ACCESSIBLE)
                addAction(Intent.ACTION_PROFILE_INACCESSIBLE)
            }
        })
    }
}
