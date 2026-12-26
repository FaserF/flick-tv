// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.apps

import android.content.Context
import de.faserf.designsystem.channels.TvChannelDisplayRules
import java.util.concurrent.ConcurrentHashMap

/** Official TV app label resolver delegating to centralized [TvChannelDisplayRules]. */
internal object AndroidCatalogueLabels {
    val KNOWN_HOME_LAUNCHERS = setOf(
        "com.google.android.apps.nexuslauncher",
        "com.android.launcher3",
        "com.android.launcher",
        "com.android.tvlauncher",
        "com.google.android.tvlauncher",
    )

    private val systemLabelCache = ConcurrentHashMap<String, String>()

    fun humanizePackageLabel(pkg: String, systemAppLabel: String? = null): String =
        TvChannelDisplayRules.resolveOfficialTvAppLabel(pkg, systemAppLabel)

    fun resolveAppLabel(context: Context, pkg: String): String {
        val cleanPkg = pkg.trim()
        if (cleanPkg.isEmpty()) return ""
        val cachedSys = systemLabelCache.getOrPut(cleanPkg) {
            runCatching {
                val ai = context.packageManager.getApplicationInfo(cleanPkg, 0)
                context.packageManager.getApplicationLabel(ai).toString().trim()
            }.getOrDefault("")
        }
        return humanizePackageLabel(cleanPkg, cachedSys.ifBlank { null })
    }
}
