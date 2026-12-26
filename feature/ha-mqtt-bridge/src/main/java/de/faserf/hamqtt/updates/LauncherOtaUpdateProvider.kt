// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.updates

import de.faserf.hamqtt.FleetApkInstaller
import de.faserf.hamqtt.FleetUpdateCheckers
import de.faserf.plugin.PluginUpdateActionResult
import de.faserf.plugin.PluginUpdateSourceCapabilities
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.NativeUpdateProvider
import de.faserf.updater.UpdateCategoryIds
import de.faserf.updater.UpdateCategoryMeta
import de.faserf.updater.UpdateCheckContext

internal class LauncherOtaUpdateProvider(
    private val checkers: FleetUpdateCheckers,
    private val apkInstaller: FleetApkInstaller,
) : NativeUpdateProvider {
    override val providerId = "update-source-launcher-ota"
    override val displayName = "Launcher OTA Updates"
    override val categories = listOf(UpdateCategoryMeta(UpdateCategoryIds.SYSTEM_PLAY, "System & Play", sortOrder = 10))

    override fun capabilities() = PluginUpdateSourceCapabilities(canInstall = true, supportsReleaseNotes = true)

    override suspend fun checkUpdates(context: UpdateCheckContext): List<ManagedUpdateItem> =
        listOf(checkers.checkLauncherSelf(context.channel).copy(providerId = providerId))

    override suspend fun installUpdate(item: ManagedUpdateItem, backup: Boolean?, version: String?): PluginUpdateActionResult {
        if (item.downloadUrl.isBlank()) return PluginUpdateActionResult(ok = false, error = "No download URL available")
        apkInstaller.downloadAndInstall(item)
        return PluginUpdateActionResult(ok = true, message = "Started launcher OTA install")
    }
}
