// SPDX-License-Identifier: MIT
package de.faserf.streaminghub

import android.content.Context
import android.content.Intent
import android.net.Uri
import de.faserf.common.FaserfLogger
import de.faserf.streaming.StreamingDeepLinkBuilder
import de.faserf.streaming.StreamingLaunchTarget
import de.faserf.streaming.StreamingPlatform
import de.faserf.streaming.StreamingService
import de.faserf.streaming.StreamingTitle

/**
 * Launches native Android TV / Phone streaming apps via deep links with browser and Play Store fallbacks.
 */
object StreamingDeepLinkLauncher {

    private const val LOG_SOURCE = "StreamingDeepLinkLauncher"

    fun launchTitle(
        context: Context,
        title: StreamingTitle,
        platform: StreamingPlatform,
    ): Boolean = launchTarget(context, StreamingDeepLinkBuilder.buildForTitle(title, platform))

    fun launchServiceHome(
        context: Context,
        service: StreamingService,
        platform: StreamingPlatform,
    ): Boolean = launchTarget(context, StreamingDeepLinkBuilder.buildForServiceHome(service, platform))

    fun launchSearch(
        context: Context,
        service: StreamingService,
        query: String,
        platform: StreamingPlatform,
    ): Boolean = launchTarget(context, StreamingDeepLinkBuilder.buildForSearch(service, query, platform))

    fun launchTarget(
        context: Context,
        target: StreamingLaunchTarget,
    ): Boolean {
        val pm = context.packageManager
        // 1. Try explicit native app packages with the primary deep-link URI.
        for (pkg in target.preferredPackages) {
            if (!isPackageInstalled(pm, pkg)) continue
            val deepIntent = Intent(Intent.ACTION_VIEW, Uri.parse(target.primaryUri)).apply {
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (tryStartActivity(context, deepIntent, "deep link into $pkg")) return true

            val launchIntent = (pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg))
                ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            if (launchIntent != null && tryStartActivity(context, launchIntent, "app launch $pkg")) return true
        }

        // 2. Try generic ACTION_VIEW on primary URI.
        if (target.primaryUri.isNotBlank()) {
            val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(target.primaryUri)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (tryStartActivity(context, viewIntent, "generic view ${target.primaryUri}")) return true
        }

        // 3. Fallback to HTTPS browser URL if different from primary.
        if (target.fallbackUri.isNotBlank() && target.fallbackUri != target.primaryUri) {
            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(target.fallbackUri)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (tryStartActivity(context, webIntent, "browser fallback ${target.fallbackUri}")) return true
        }

        // 4. Final fallback: Play Store page for the primary package.
        val storeUri = target.storeUri
        if (!storeUri.isNullOrBlank()) {
            val storeIntent = Intent(Intent.ACTION_VIEW, Uri.parse(storeUri)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (tryStartActivity(context, storeIntent, "store fallback $storeUri")) return true
        }

        FaserfLogger.w(LOG_SOURCE, "Unable to launch target for service=${target.service.id}")
        return false
    }

    private fun isPackageInstalled(pm: android.content.pm.PackageManager, packageName: String): Boolean =
        try {
            pm.getPackageInfo(packageName, 0)
            true
        } catch (ex: Exception) {
            FaserfLogger.d(LOG_SOURCE, "Package not installed: $packageName (${ex::class.simpleName})")
            false
        }

    private fun tryStartActivity(context: Context, intent: Intent, reason: String): Boolean =
        try {
            context.startActivity(intent)
            true
        } catch (ex: Exception) {
            FaserfLogger.d(LOG_SOURCE, "Failed $reason: ${ex.message}")
            false
        }
}
