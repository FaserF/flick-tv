// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.updates

import de.faserf.hamqtt.SystemAndPlayUpdater
import de.faserf.plugin.PluginUpdateActionResult
import de.faserf.plugin.PluginUpdateSourceCapabilities
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.NativeUpdateProvider
import de.faserf.updater.UpdateCategoryIds
import de.faserf.updater.UpdateCategoryMeta
import de.faserf.updater.UpdateCheckContext
import de.faserf.updater.UpdateTargetKind

internal class AndroidSystemUpdateProvider(
    private val sysUpdater: SystemAndPlayUpdater,
) : NativeUpdateProvider {
    override val providerId = "update-source-android-system"
    override val displayName = "Android OS & Stores"
    override val categories = listOf(UpdateCategoryMeta(UpdateCategoryIds.SYSTEM_PLAY, "System & Play", sortOrder = 10))

    override fun capabilities() = PluginUpdateSourceCapabilities(canInstall = true)

    override suspend fun checkUpdates(context: UpdateCheckContext): List<ManagedUpdateItem> = listOf(
        sysUpdater.checkSystemOs(),
        sysUpdater.checkPlaySystem(),
        sysUpdater.checkPlayStoreApp(),
        sysUpdater.checkPlayStoreApps(),
        sysUpdater.checkAuroraStore(),
    ).map { it.copy(providerId = providerId) }

    override suspend fun installUpdate(item: ManagedUpdateItem, backup: Boolean?, version: String?): PluginUpdateActionResult {
        when (item.kind) {
            UpdateTargetKind.SYSTEM_OS -> sysUpdater.triggerSystemOsUpdate(item)
            UpdateTargetKind.PLAY_SYSTEM -> sysUpdater.triggerPlaySystemUpdate(item)
            UpdateTargetKind.PLAY_STORE_APP -> sysUpdater.triggerPlayStoreSelfUpdate(item)
            UpdateTargetKind.PLAY_STORE_APPS -> sysUpdater.triggerPlayStoreUpdateAll(item)
            UpdateTargetKind.AURORA_STORE -> sysUpdater.triggerAuroraStoreUpdates(item)
            else -> return PluginUpdateActionResult(ok = false, error = "Unsupported kind ${item.kind}")
        }
        return PluginUpdateActionResult(ok = true, message = "Triggered ${item.title}")
    }
}
