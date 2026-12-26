// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.pluginstore

import de.faserf.minios.MiniOsKernel
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginKind
import de.faserf.plugin.PluginPlatform
import de.faserf.plugin.PluginPlatformMode
import de.faserf.plugin.PluginRegistry
import de.faserf.plugin.PluginTranslations
import de.faserf.plugin.StoredPluginConfig

/**
 * Extracted Mini-OS kernel lifecycle, soft-uninstall/reinstall, platform support,
 * and category filtering helpers keeping [PluginStoreController] under 500 lines.
 */
internal object PluginStoreLifecycleHelper {
    fun createKernel(
        platform: PluginPlatform,
        registry: PluginRegistry,
        configStore: PluginConfigStore,
    ): MiniOsKernel = MiniOsKernel(
        platform = platform,
        registry = registry,
        configStore = configStore,
    )

    fun matchesCategory(
        item: PluginCardItem,
        filter: PluginStoreCategoryFilter,
    ): Boolean {
        if (filter == PluginStoreCategoryFilter.ALL) return true
        val m = item.manifest
        val cat = m.category.trim().lowercase()
        return when (filter) {
            PluginStoreCategoryFilter.ALL -> true
            PluginStoreCategoryFilter.VIRTUAL_APPS ->
                m.kind == PluginKind.VIRTUAL_APP || m.kind == PluginKind.HYBRID && !m.virtualAppId.isNullOrBlank()
            PluginStoreCategoryFilter.INTERFACES ->
                m.kind == PluginKind.INTERFACE || m.kind == PluginKind.NOTIFICATION_SOURCE
            PluginStoreCategoryFilter.SYSTEM ->
                m.kind == PluginKind.SYSTEM_FEATURE || cat == "system" || cat == "wellbeing" || cat == "peripherals" || cat == "apps"
            PluginStoreCategoryFilter.MEDIA_AUDIO ->
                cat == "media" || cat == "audio" || m.kind == PluginKind.MEDIA_PROVIDER || m.kind == PluginKind.AUDIO_PROVIDER
            PluginStoreCategoryFilter.COMMUNITY_AI ->
                !m.builtin || m.kind == PluginKind.AUTONOMOUS_ASSISTANT || cat == "ai" || cat == "automation" || cat == "communications"
        }
    }

    fun buildCards(
        registry: PluginRegistry,
        configStore: PluginConfigStore,
        currentPlatform: PluginPlatform,
        docsBySlug: Map<String, String>,
        translationsBySlug: Map<String, PluginTranslations>,
        healthBySlug: Map<String, PluginHealthReport>,
        unmetDependencies: (String) -> List<String>,
        catalogMetaBySlug: Map<String, PluginCatalogMeta> = emptyMap(),
    ): List<PluginCardItem> = registry.list().map { plugin ->
        val m = plugin.manifest
        val cfg = configStore.load(m)
        val platformMode = m.platformModeFor(currentPlatform)
        val supported = platformMode != PluginPlatformMode.UNSUPPORTED
        val deps = if (cfg.installed && supported) unmetDependencies(m.slug) else emptyList()
        val health = when {
            !supported -> PluginHealthReport(m.slug, PluginHealthStatus.UNAVAILABLE, "Unsupported on ${currentPlatform.shortLabel()}")
            !cfg.installed -> PluginHealthReport(m.slug, PluginHealthStatus.UNAVAILABLE, "Uninstalled — tap Reinstall to restore")
            deps.isNotEmpty() -> PluginHealthReport(m.slug, PluginHealthStatus.DEGRADED, deps.first())
            platformMode == PluginPlatformMode.REMOTE_RELAY && healthBySlug[m.slug] == null ->
                PluginHealthReport(
                    m.slug,
                    PluginHealthStatus.HEALTHY,
                    if (m.companionRequirements.isNotEmpty()) {
                        "Remote relay (${m.companionRequirements.joinToString(", ")})"
                    } else {
                        "Remote relay"
                    },
                )
            else -> healthBySlug[m.slug]
        }
        PluginCardItem(
            manifest = m,
            config = cfg,
            health = health,
            docsMarkdown = docsBySlug[m.slug].orEmpty(),
            translations = translationsBySlug[m.slug],
            installed = cfg.installed,
            isSupportedOnCurrentPlatform = supported,
            platformMode = platformMode,
            availability = m.availability,
            companionRequirements = m.companionRequirements,
            catalogMeta = catalogMetaBySlug[m.slug] ?: if (m.builtin) PluginChangelogCache.fallbackFor(m.slug) else null,
        )
    }

    fun softUninstall(
        kernel: MiniOsKernel,
        slug: String,
    ): Result<StoredPluginConfig> = kernel.softUninstall(slug)

    fun reinstall(
        kernel: MiniOsKernel,
        slug: String,
    ): Result<StoredPluginConfig> {
        val result = kernel.reinstall(slug)
        if (result.isSuccess && result.getOrNull()?.enabled == false) {
            return kernel.setEnabled(slug, true)
        }
        return result
    }

    fun setEnabled(
        kernel: MiniOsKernel,
        slug: String,
        enabled: Boolean,
    ): Result<StoredPluginConfig> = kernel.setEnabled(slug, enabled)

    fun setPlatformEnabled(
        kernel: MiniOsKernel,
        slug: String,
        platform: PluginPlatform,
        enabled: Boolean,
    ): Result<StoredPluginConfig> = kernel.setPlatformEnabled(slug, platform, enabled)
}
