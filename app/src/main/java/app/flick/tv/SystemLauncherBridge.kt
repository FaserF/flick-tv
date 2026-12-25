// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.Settings
import app.flick.tv.apps.AppEntry
import androidx.core.content.ContextCompat
import de.faserf.common.FaserfLogger

/**
 * Virtual App helper that launches the device's original OS home launcher once
 * without changing the default HOME app setting (supports Pixel Launcher, Google TV, etc.).
 */
object SystemLauncherBridge {
    const val PKG_SYSTEM_LAUNCHER = "de.faserf.virtual.system_launcher"

    fun buildVirtualEntry(context: Context): AppEntry {
        val adaptiveIcon = de.faserf.virtualapps.VirtualAppAdaptiveDrawableFactory.createForId(context, "system_launcher")
            ?: ContextCompat.getDrawable(context, R.drawable.ic_virtual_settings)
        return AppEntry(
            packageName = PKG_SYSTEM_LAUNCHER,
            name = "System",
            artwork = adaptiveIcon,
            icon = adaptiveIcon,
            system = false,
            canUninstall = true,
        )
    }

    fun launchOriginalOsLauncherOnce(context: Context): Boolean {
        de.faserf.hamqtt.LauncherAccessibilityService.grantTemporaryBypass(30_000L)
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val pm = context.packageManager
        val candidates = runCatching {
            pm.queryIntentActivities(homeIntent, PackageManager.MATCH_ALL)
        }.getOrDefault(emptyList())
            .mapNotNull { it.activityInfo }
            .filter { info ->
                info.packageName != context.packageName &&
                    !info.packageName.equals("com.android.settings", ignoreCase = true)
            }
            .sortedByDescending { info ->
                val isSystem = (info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val isKnown = info.packageName in KNOWN_SYSTEM_LAUNCHERS
                (if (isKnown) 10 else 0) + (if (isSystem) 5 else 0)
            }

        val target = candidates.firstOrNull()
        if (target != null) {
            val intent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                component = ComponentName(target.packageName, target.name)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            }
            val started = runCatching {
                context.startActivity(intent)
                true
            }.onFailure {
                FaserfLogger.w("SystemLauncherBridge", "Failed starting ${target.packageName}", it)
            }.getOrDefault(false)
            if (started) return true
        }

        // Fallback: open Default Home App settings so the user can choose.
        return runCatching {
            context.startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

    private val KNOWN_SYSTEM_LAUNCHERS = setOf(
        "com.google.android.apps.nexuslauncher",
        "com.google.android.apps.tv.launcherx",
        "com.google.android.tvlauncher",
        "com.android.launcher3",
        "com.sec.android.app.launcher",
        "com.oneplus.launcher",
        "com.miui.home",
    )
}
