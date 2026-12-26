// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.updates

import de.faserf.common.EcosystemConfigStore
import de.faserf.updater.HaUpdateProviderConfig
import de.faserf.updater.HomeAssistantUpdateProvider
import de.faserf.updater.NativeUpdateProvider
import okhttp3.OkHttpClient

/**
 * Native Android wrapper around repo-template's [HomeAssistantUpdateProvider].
 * Reuses existing `homeassistant` / [EcosystemConfigStore] URL & token by default,
 * while honoring plugin-level overrides (backup default, WS streaming, globs).
 */
internal object HomeAssistantNativeUpdateProvider {
    fun create(
        configStore: EcosystemConfigStore,
        http: OkHttpClient,
        excludedDeviceIdsProvider: () -> Set<String>,
        optionsProvider: () -> HomeAssistantUpdaterOptions = { HomeAssistantUpdaterOptions() },
    ): NativeUpdateProvider = HomeAssistantUpdateProvider(http) {
        val cfg = configStore.current
        val opts = optionsProvider()
        val effectiveUrl = opts.haUrlOverride.ifBlank { if (cfg.haConfigured) cfg.haUrl else "" }
        val effectiveToken = opts.haTokenOverride.ifBlank { if (cfg.updateIncludeHaFleet) cfg.haToken else "" }
        HaUpdateProviderConfig(
            haUrl = effectiveUrl,
            haToken = effectiveToken,
            backupBeforeUpdate = opts.backupBeforeUpdate,
            useWebSocket = opts.useWebSocket,
            fetchFullReleaseNotes = opts.fetchFullReleaseNotes,
            includeUpToDate = opts.includeUpToDate,
            entityExcludeGlobs = opts.entityExcludeGlobs,
            excludedDeviceIds = excludedDeviceIdsProvider(),
        )
    }
}

data class HomeAssistantUpdaterOptions(
    val backupBeforeUpdate: Boolean = true,
    val useWebSocket: Boolean = true,
    val fetchFullReleaseNotes: Boolean = true,
    val includeUpToDate: Boolean = false,
    val entityExcludeGlobs: List<String> = emptyList(),
    val haUrlOverride: String = "",
    val haTokenOverride: String = "",
)
