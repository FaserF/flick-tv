// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.pluginstore

import de.faserf.common.FaserfRuntimeConfig
import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.PluginActionResult
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginSearchHit
import de.faserf.plugin.PluginShelf
import de.faserf.pwaengine.GenericPwaLauncherPlugin

/**
 * Native [LauncherPlugin] implementation backing official built-in plugins.
 */
class NativeBuiltinPlugin(
    override val manifest: PluginManifest,
    private val configStore: PluginConfigStore,
    private val healthCheckProvider: (PluginManifest) -> PluginHealthReport,
) : LauncherPlugin {
    override suspend fun checkHealth(): PluginHealthReport {
        val stored = configStore.load(manifest)
        if (!stored.installed) {
            return PluginHealthReport(
                slug = manifest.slug,
                status = PluginHealthStatus.UNAVAILABLE,
                message = "${manifest.name} is uninstalled.",
            )
        }
        if (!stored.enabled) {
            return PluginHealthReport(
                slug = manifest.slug,
                status = PluginHealthStatus.DISABLED,
                message = "${manifest.name} is disabled.",
            )
        }
        return healthCheckProvider(manifest)
    }

    override suspend fun homeShelves(): List<PluginShelf> = emptyList()
    override suspend fun search(query: String): List<PluginSearchHit> = emptyList()

    override suspend fun executeAction(actionId: String, params: Map<String, Any?>): PluginActionResult =
        PluginActionResult(success = false, message = "Action '$actionId' is handled natively by ${manifest.name}.")
}

/**
 * Handles idempotent migration from [FaserfRuntimeConfig] into [PluginConfigStore] and
 * live write-back synchronization for all 36 official built-in plugins.
 */
object BuiltinPluginConfigBridge {
    const val SLUG_MEDIA_HUB = BuiltinPluginConfigMappings.SLUG_MEDIA_HUB
    const val SLUG_JELLYFIN = BuiltinPluginConfigMappings.SLUG_JELLYFIN
    const val SLUG_SEERR = BuiltinPluginConfigMappings.SLUG_SEERR
    const val SLUG_HOME_ASSISTANT = BuiltinPluginConfigMappings.SLUG_HOME_ASSISTANT
    const val SLUG_ANTIGRAVITY = BuiltinPluginConfigMappings.SLUG_ANTIGRAVITY
    const val SLUG_STREAMING_HUB = BuiltinPluginConfigMappings.SLUG_STREAMING_HUB
    const val SLUG_MESSAGING_HUB = BuiltinPluginConfigMappings.SLUG_MESSAGING_HUB
    const val SLUG_APP_STORE = BuiltinPluginConfigMappings.SLUG_APP_STORE
    const val SLUG_GOOGLE_HOME = BuiltinPluginConfigMappings.SLUG_GOOGLE_HOME
    const val SLUG_PWA_APPS = BuiltinPluginConfigMappings.SLUG_PWA_APPS

    /** Preserves v2 soft-uninstall flags: only core-protected plugins (e.g. `app-store`) are locked. */
    fun normalizeOfficialManifest(manifest: PluginManifest): PluginManifest {
        val coreProtected = manifest.coreProtected || manifest.slug == SLUG_APP_STORE
        return manifest.copy(
            builtin = true,
            coreProtected = coreProtected,
            removable = !coreProtected,
        )
    }

    fun createBuiltinPlugin(
        manifest: PluginManifest,
        configStore: PluginConfigStore,
        runtimeConfigProvider: () -> FaserfRuntimeConfig,
    ): LauncherPlugin = NativeBuiltinPlugin(
        manifest = normalizeOfficialManifest(manifest),
        configStore = configStore,
        healthCheckProvider = { m -> BuiltinPluginConfigMappings.evaluateHealth(m, runtimeConfigProvider()) },
    )

    fun createPwaLauncherPlugin(manifest: PluginManifest? = null): LauncherPlugin {
        val delegate = GenericPwaLauncherPlugin()
        return if (manifest == null) {
            delegate
        } else {
            object : LauncherPlugin by delegate {
                override val manifest: PluginManifest = normalizeOfficialManifest(manifest)
            }
        }
    }

    fun migrateFromRuntimeConfig(
        manifest: PluginManifest,
        configStore: PluginConfigStore,
        runtime: FaserfRuntimeConfig,
    ): Boolean {
        val (options, secrets) = BuiltinPluginConfigMappings.extractLegacyFields(manifest.slug, runtime)
        return configStore.migrateLegacyCredentials(
            manifest = normalizeOfficialManifest(manifest),
            legacyOptions = options,
            legacySecrets = secrets.filterValues { !it.isNullOrBlank() }.mapValues { it.value.orEmpty() },
        )
    }

    fun applyPluginToRuntimeConfig(
        slug: String,
        options: Map<String, Any?>,
        secrets: Map<String, String?>,
        current: FaserfRuntimeConfig,
    ): FaserfRuntimeConfig = BuiltinPluginConfigMappings.applyToRuntimeConfig(slug, options, secrets, current)
}
