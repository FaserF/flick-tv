// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.apps

import android.content.Context
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.virtualapps.VirtualAppAdaptiveDrawableFactory
import de.faserf.virtualapps.VirtualAppLocalization
import de.faserf.virtualapps.VirtualAppRegistry
import java.text.Collator
import java.util.Locale

/**
 * Single Source of Truth generating all 23 Virtual App drawer entries directly
 * from [VirtualAppRegistry.allApps] with bespoke multi-layer Adaptive Icons
 * and short localized titles that never truncate in a 4-column App Drawer.
 */
object VirtualAppCatalogueBuilder {
    fun buildAll(
        context: Context,
        cfg: FaserfRuntimeConfig,
        isTv: Boolean = false,
    ): List<AppEntry> = VirtualAppRegistry.allApps
        .filter { app ->
            if (!app.supportsFormFactor(isTv)) return@filter false
            if (app.id == VirtualAppRegistry.CORE_AGENTS && !cfg.agyPluginEnabled) return@filter false
            true
        }
        .map { app ->
            val iconDrawable = VirtualAppAdaptiveDrawableFactory.createForId(context, app.id)
            AppEntry(
                packageName = app.virtualPackage,
                name = VirtualAppLocalization.localizedTitle(context, app),
                artwork = iconDrawable,
                icon = iconDrawable,
                system = false,
                artworkIsBanner = false,
                canUninstall = true,
                category = android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED,
            )
        }

    fun isVirtualPackage(packageName: String): Boolean =
        packageName.startsWith("virtual.") || packageName.startsWith("de.faserf.virtual.")

    /**
     * Locale-aware A–Z comparator mixing regular and integrated virtual apps naturally,
     * tie-broken by lowercase display label and then [AppEntry.packageName].
     */
    fun sortCatalogueAlpha(
        apps: List<AppEntry>,
        locale: Locale = Locale.getDefault(),
    ): List<AppEntry> {
        if (apps.size <= 1) return apps
        val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
        return apps.sortedWith { a, b ->
            val primary = collator.compare(a.name.trim(), b.name.trim())
            if (primary != 0) return@sortedWith primary
            val lower = a.name.lowercase(locale).compareTo(b.name.lowercase(locale))
            if (lower != 0) return@sortedWith lower
            a.packageName.compareTo(b.packageName)
        }
    }
}
