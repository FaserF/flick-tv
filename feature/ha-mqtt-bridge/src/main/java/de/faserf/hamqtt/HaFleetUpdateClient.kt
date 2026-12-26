// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import de.faserf.common.EcosystemConfigStore
import de.faserf.updater.HaUpdateProviderConfig
import de.faserf.updater.HomeAssistantUpdateProvider
import de.faserf.updater.ManagedUpdateItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * Compatibility facade delegating to repo-template's [HomeAssistantUpdateProvider].
 */
class HaFleetUpdateClient(
    private val configStore: EcosystemConfigStore,
    private val http: OkHttpClient,
) {
    private val delegate = HomeAssistantUpdateProvider(http) {
        val cfg = configStore.current
        HaUpdateProviderConfig(
            haUrl = if (cfg.haConfigured) cfg.haUrl else "",
            haToken = if (cfg.updateIncludeHaFleet) cfg.haToken else "",
            useWebSocket = false,
            includeUpToDate = true,
        )
    }

    suspend fun fetchUpdateEntities(
        excludedDeviceIds: Set<String> = emptySet(),
    ): List<ManagedUpdateItem> = withContext(Dispatchers.IO) {
        val cfg = configStore.current
        if (!cfg.haConfigured || cfg.haToken.isBlank() || !cfg.updateIncludeHaFleet) {
            return@withContext emptyList()
        }
        delegate.checkUpdates(
            de.faserf.updater.UpdateCheckContext(excludedDeviceIds = excludedDeviceIds),
        )
    }

    suspend fun callUpdateService(service: String, entityId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val dummy = ManagedUpdateItem(
            id = entityId,
            deviceId = HA_DEVICE_ID,
            deviceName = "Home Assistant",
            providerId = HomeAssistantUpdateProvider.PROVIDER_ID,
            title = entityId,
            supportsBackup = true,
        )
        val res = when (service) {
            "install" -> delegate.installUpdate(dummy)
            "skip" -> delegate.skipUpdate(dummy)
            "clear_skip" -> delegate.clearSkip(dummy)
            "update_entity" -> {
                delegate.refreshItem(dummy)
                de.faserf.plugin.PluginUpdateActionResult(ok = true)
            }
            else -> de.faserf.plugin.PluginUpdateActionResult(ok = false, error = "Unsupported service $service")
        }
        if (res.ok) Result.success(Unit) else Result.failure(IllegalStateException(res.error.ifBlank { "HA call failed" }))
    }

    companion object {
        const val HA_DEVICE_ID = HomeAssistantUpdateProvider.HA_DEVICE_ID

        fun classifyGroup(entityId: String, friendlyName: String): String =
            HomeAssistantUpdateProvider.classifyGroup(entityId, friendlyName)

        fun parseStatesJson(raw: String, excludedDeviceIds: Set<String> = emptySet()): List<ManagedUpdateItem> =
            HomeAssistantUpdateProvider.parseStatesJson(raw, excludedDeviceIds = excludedDeviceIds, includeUpToDate = true)
    }
}
