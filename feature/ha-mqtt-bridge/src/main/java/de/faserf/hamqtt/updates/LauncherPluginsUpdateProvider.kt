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

internal class LauncherPluginsUpdateProvider(
    private val sysUpdater: SystemAndPlayUpdater,
) : NativeUpdateProvider {
    override val providerId = "update-source-launcher-plugins"
    override val displayName = "Launcher & Audio Plugins"
    override val categories = listOf(UpdateCategoryMeta(UpdateCategoryIds.PLUGINS, "Plugins", sortOrder = 30))

    override fun capabilities() = PluginUpdateSourceCapabilities(canInstall = true)

    override suspend fun checkUpdates(context: UpdateCheckContext): List<ManagedUpdateItem> =
        listOf(sysUpdater.checkLauncherPlugins().copy(providerId = providerId))

    override suspend fun installUpdate(item: ManagedUpdateItem, backup: Boolean?, version: String?): PluginUpdateActionResult {
        sysUpdater.triggerLauncherPluginsUpdate(item)
        return PluginUpdateActionResult(ok = true, message = "Triggered launcher plugins update")
    }
}
