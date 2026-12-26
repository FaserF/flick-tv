// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.apps

import android.content.Context
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.virtualapps.VirtualAppAdaptiveDrawableFactory
import de.faserf.virtualapps.VirtualAppLocalization
import de.faserf.virtualapps.VirtualAppRegistry
import de.faserf.virtualapps.VirtualAppTvBannerFactory
import java.text.Collator
import java.util.Locale

/**
 * Single Source of Truth generating all 23 Virtual App drawer entries directly
 * from [VirtualAppRegistry.allApps] with bespoke multi-layer Adaptive Icons,
 * 16:9 dark-glass Android TV banners on TV, and short localized titles.
 */
object VirtualAppCatalogueBuilder {
    fun buildAll(
        context: Context,
        cfg: FaserfRuntimeConfig,
        isTv: Boolean = false,
        isPluginActive: (String) -> Boolean = de.faserf.common.minios.MiniOsProviderBridge::isPluginActive,
    ): List<AppEntry> {
        val base = VirtualAppRegistry.allApps
            .filter { app ->
                if (!app.supportsFormFactor(isTv)) return@filter false
                if (!isPluginActive(app.pluginSlug)) return@filter false
                if (app.id == VirtualAppRegistry.CORE_AGENTS && !cfg.agyPluginEnabled) return@filter false
                if (cfg.hideUnavailableFeatures && !de.faserf.common.FeatureAvailabilityResolver.forVirtualApp(cfg, app.id).available) {
                    return@filter false
                }
                true
            }
            .map { app ->
                val title = VirtualAppLocalization.localizedTitle(context, app)
                val iconDrawable = VirtualAppAdaptiveDrawableFactory.createForId(context, app.id)
                val bannerDrawable = if (isTv) {
                    VirtualAppTvBannerFactory.createBanner(context, app, title)
                } else {
                    null
                }
                AppEntry(
                    packageName = app.virtualPackage,
                    name = title,
                    artwork = bannerDrawable ?: iconDrawable,
                    icon = iconDrawable,
                    system = false,
                    artworkIsBanner = bannerDrawable != null,
                    canUninstall = true,
                    category = android.content.pm.ApplicationInfo.CATEGORY_UNDEFINED,
                )
            }
        val nexScore = if (isPluginActive("nexscore")) {
            val manifest = VirtualAppRegistry.findById("nexscore") ?: de.faserf.virtualapps.VirtualAppManifest(
                id = "nexscore",
                virtualPackage = "de.faserf.virtual.nexscore",
                title = "NexScore",
                subtitle = "Scoreboards, Digital AI Games, Party Decks & Sudoku",
                category = de.faserf.virtualapps.VirtualAppCategory.HERMES_LIFESTYLE,
                iconKey = "nexscore",
                aliasClassName = "de.faserf.virtualapps.alias.NexScoreAlias",
                supportsOffline = true,
                pluginSlug = "nexscore",
            )
            val title = VirtualAppLocalization.localizedTitle(context, manifest)
            val iconDrawable = runCatching {
                VirtualAppAdaptiveDrawableFactory.createForId(context, manifest.id)
            }.getOrNull() ?: androidx.core.content.ContextCompat.getDrawable(
                context,
                app.flick.tv.R.drawable.ic_virtual_integrations,
            )
            val bannerDrawable = if (isTv) {
                runCatching { VirtualAppTvBannerFactory.createBanner(context, manifest, title) }.getOrNull()
            } else {
                null
            }
            listOfNotNull(
                iconDrawable?.let { icon ->
                    AppEntry(
                        packageName = manifest.virtualPackage,
                        name = title,
                        artwork = bannerDrawable ?: icon,
                        icon = icon,
                        system = false,
                        artworkIsBanner = bannerDrawable != null,
                        canUninstall = true,
                        category = android.content.pm.ApplicationInfo.CATEGORY_GAME,
                    )
                },
            )
        } else {
            emptyList()
        }
        return base + nexScore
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
