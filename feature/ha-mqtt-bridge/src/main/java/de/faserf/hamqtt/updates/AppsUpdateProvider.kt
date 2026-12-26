// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.updates

import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.FleetApkInstaller
import de.faserf.hamqtt.FleetUpdateCheckers
import de.faserf.plugin.PluginUpdateActionResult
import de.faserf.plugin.PluginUpdateSourceCapabilities
import de.faserf.updater.BuiltInUpdateCatalog
import de.faserf.updater.CustomUpdateSource
import de.faserf.updater.InstalledAppSummary
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.NativeUpdateProvider
import de.faserf.updater.UpdateCategoryIds
import de.faserf.updater.UpdateCategoryMeta
import de.faserf.updater.UpdateCheckContext

/**
 * Unified native provider for GitHub Releases, Forgejo/Gitea, App Stores (APKMirror, APKPure,
 * Uptodown, F-Droid), manual Antigravity APK monitoring, SmartTube, Eden, and custom sources.
 */
internal class AppsUpdateProvider(
    private val configStore: EcosystemConfigStore,
    private val checkers: FleetUpdateCheckers,
    private val apkInstaller: FleetApkInstaller,
    private val installedAppsProvider: () -> List<InstalledAppSummary>,
) : NativeUpdateProvider {
    override val providerId = "update-source-apps"
    override val displayName = "Apps & Stores Updater"
    override val categories = listOf(
        UpdateCategoryMeta(UpdateCategoryIds.APPS, "Apps", sortOrder = 20),
        UpdateCategoryMeta(UpdateCategoryIds.CUSTOM, "Custom", sortOrder = 40),
    )

    override fun capabilities() = PluginUpdateSourceCapabilities(
        canInstall = true,
        supportsReleaseNotes = true,
        supportsCustomSources = true,
    )

    override suspend fun checkUpdates(context: UpdateCheckContext): List<ManagedUpdateItem> {
        val installed = installedAppsProvider()
        val byPkg = installed.associateBy { it.packageName }
        val results = mutableListOf<ManagedUpdateItem>()
        val excludedIds = setOf(
            BuiltInUpdateCatalog.ID_LAUNCHER,
            BuiltInUpdateCatalog.ID_SYSTEM_OS,
            BuiltInUpdateCatalog.ID_PLAY_SYSTEM,
            BuiltInUpdateCatalog.ID_PLAY_STORE_APP,
            BuiltInUpdateCatalog.ID_PLAY_STORE_APPS,
            BuiltInUpdateCatalog.ID_AURORA_STORE,
            BuiltInUpdateCatalog.ID_LAUNCHER_PLUGINS,
            BuiltInUpdateCatalog.ID_MICROG_RE,
            BuiltInUpdateCatalog.ID_MORPHE_MANAGER,
        )
        for (spec in BuiltInUpdateCatalog.specs) {
            if (spec.id in excludedIds) continue
            runCatching {
                val item = when (spec.id) {
                    BuiltInUpdateCatalog.ID_EDEN -> checkers.checkForgejoSpec(spec, byPkg, context.channel)
                    BuiltInUpdateCatalog.ID_ANTIGRAVITY -> checkers.checkStoreSpec(spec, byPkg)
                    else -> checkers.checkGitHubSpec(spec, byPkg, context.channel)
                }
                results += item.copy(providerId = providerId)
            }.onFailure { err ->
                FaserfLogger.w(providerId, "Update check failed for ${spec.id}: ${err.message}", err)
            }
        }
        CustomUpdateSource.decodeList(configStore.current.customUpdateSourcesJson).forEach { src ->
            runCatching {
                results += checkers.checkCustom(src, installed, context.channel).copy(providerId = providerId)
            }.onFailure { err ->
                FaserfLogger.w(providerId, "Custom update check failed for ${src.id}: ${err.message}", err)
            }
        }
        return results
    }

    override suspend fun installUpdate(item: ManagedUpdateItem, backup: Boolean?, version: String?): PluginUpdateActionResult {
        if (item.downloadUrl.isBlank()) {
            return PluginUpdateActionResult(ok = false, error = "Manual download required for ${item.title}")
        }
        apkInstaller.downloadAndInstall(item)
        return PluginUpdateActionResult(ok = true, message = "Started install for ${item.title}")
    }
}
