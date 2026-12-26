// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.updates

import de.faserf.common.EcosystemConfigStore
import de.faserf.hamqtt.FleetApkInstaller
import de.faserf.hamqtt.FleetUpdateCheckers
import de.faserf.plugin.PluginUpdateActionResult
import de.faserf.plugin.PluginUpdateSourceCapabilities
import de.faserf.updater.BuiltInUpdateCatalog
import de.faserf.updater.InstalledAppSummary
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.MorpheBuildRunStatus
import de.faserf.updater.MorphePortalSource
import de.faserf.updater.NativeUpdateProvider
import de.faserf.updater.UpdateCategoryIds
import de.faserf.updater.UpdateCategoryMeta
import de.faserf.updater.UpdateCheckContext

internal class MorpheUpdateProvider(
    private val configStore: EcosystemConfigStore,
    private val checkers: FleetUpdateCheckers,
    private val morpheSource: MorphePortalSource,
    private val apkInstaller: FleetApkInstaller,
    private val installedAppsProvider: () -> List<InstalledAppSummary>,
    private val onRunStatus: (MorpheBuildRunStatus) -> Unit,
) : NativeUpdateProvider {
    override val providerId = "update-source-morphe"
    override val displayName = "Morphe Updates"
    override val categories = listOf(UpdateCategoryMeta(UpdateCategoryIds.MORPHE, "Morphe", sortOrder = 35))

    override fun capabilities() = PluginUpdateSourceCapabilities(canInstall = true, supportsReleaseNotes = true)

    override suspend fun checkUpdates(context: UpdateCheckContext): List<ManagedUpdateItem> {
        val byPkg = installedAppsProvider().associateBy { it.packageName }
        val results = mutableListOf<ManagedUpdateItem>()
        for (id in listOf(BuiltInUpdateCatalog.ID_MICROG_RE, BuiltInUpdateCatalog.ID_MORPHE_MANAGER)) {
            val spec = BuiltInUpdateCatalog.byId(id) ?: continue
            runCatching {
                results += checkers.checkGitHubSpec(spec, byPkg, context.channel).copy(providerId = providerId)
            }
        }
        val (morpheItems, run) = checkers.checkMorphe(byPkg)
        results += morpheItems.map { it.copy(providerId = providerId) }
        if (run != null) onRunStatus(run)
        return results
    }

    override suspend fun installUpdate(item: ManagedUpdateItem, backup: Boolean?, version: String?): PluginUpdateActionResult {
        if (item.downloadUrl.isBlank()) return PluginUpdateActionResult(ok = false, error = "No Morphe APK URL available")
        apkInstaller.downloadAndInstall(item)
        return PluginUpdateActionResult(ok = true, message = "Started Morphe install for ${item.title}")
    }

    override suspend fun executeProviderAction(actionId: String, params: Map<String, Any?>): PluginUpdateActionResult {
        if (actionId != "rebuild") return PluginUpdateActionResult(ok = false, error = "Unknown action '$actionId'")
        val cfg = configStore.current
        if (!cfg.morpheConfigured) return PluginUpdateActionResult(ok = false, error = "Morphe Portal not configured")
        morpheSource.triggerRebuild(cfg.morphePortalUrl, cfg.morphePortalToken, forceFullRebuild = false, skipDeploy = true)
        morpheSource.fetchBuildRuns(cfg.morphePortalUrl, cfg.morphePortalToken).getOrNull()?.firstOrNull()?.let(onRunStatus)
        return PluginUpdateActionResult(ok = true, message = "Morphe rebuild triggered")
    }
}
