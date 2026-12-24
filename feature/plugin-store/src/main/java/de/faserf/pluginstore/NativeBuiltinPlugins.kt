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

/**
 * Native [LauncherPlugin] implementation backing each of the 4 official built-in plugins
 * (`media-hub`, `jellyfin`, `seerr`, `homeassistant`).
 */
class NativeBuiltinPlugin(
    override val manifest: PluginManifest,
    private val configStore: PluginConfigStore,
    private val healthCheckProvider: (PluginManifest) -> PluginHealthReport,
) : LauncherPlugin {
    override suspend fun checkHealth(): PluginHealthReport {
        val stored = configStore.load(manifest)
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
 * live write-back synchronization so Cinema, Music, Seerr, and Home Assistant immediately
 * reflect edits made inside the Plugin Store.
 */
object BuiltinPluginConfigBridge {
    const val SLUG_MEDIA_HUB = "media-hub"
    const val SLUG_JELLYFIN = "jellyfin"
    const val SLUG_SEERR = "seerr"
    const val SLUG_HOME_ASSISTANT = "homeassistant"
    const val SLUG_ANTIGRAVITY = "antigravity"
    const val SLUG_STREAMING_HUB = "streaming-hub"
    const val SLUG_MESSAGING_HUB = "messaging-hub"
    const val SLUG_APP_STORE = "app-store"
    const val SLUG_GOOGLE_HOME = "google-home"

    fun createBuiltinPlugin(
        manifest: PluginManifest,
        configStore: PluginConfigStore,
        runtimeConfigProvider: () -> FaserfRuntimeConfig,
    ): LauncherPlugin = NativeBuiltinPlugin(
        manifest = manifest.copy(builtin = true, removable = false),
        configStore = configStore,
        healthCheckProvider = { m -> evaluateHealth(m, runtimeConfigProvider()) },
    )

    /**
     * Migrates existing credentials and options from [FaserfRuntimeConfig] into
     * [configStore] once per plugin slug (idempotent via `legacyMigrated`).
     */
    fun migrateFromRuntimeConfig(
        manifest: PluginManifest,
        configStore: PluginConfigStore,
        runtime: FaserfRuntimeConfig,
    ): Boolean {
        val (options, secrets) = extractLegacyFields(manifest.slug, runtime)
        return configStore.migrateLegacyCredentials(
            manifest = manifest,
            legacyOptions = options,
            legacySecrets = secrets.filterValues { !it.isNullOrBlank() }.mapValues { it.value.orEmpty() },
        )
    }

    /**
     * Applies saved plugin options and secrets back onto [FaserfRuntimeConfig].
     */
    fun applyPluginToRuntimeConfig(
        slug: String,
        options: Map<String, Any?>,
        secrets: Map<String, String?>,
        current: FaserfRuntimeConfig,
    ): FaserfRuntimeConfig {
        val enabled = options["enabled"] as? Boolean ?: true
        return when (slug) {
            SLUG_MEDIA_HUB -> current.copy(
                mediaHubNativeEnabled = enabled,
                mediaHubUrl = (options["server_url"] as? String)?.trim()?.trimEnd('/') ?: current.mediaHubUrl,
                sponsorBlockEnabled = options["enable_sponsorblock"] as? Boolean ?: current.sponsorBlockEnabled,
                mediaHubToken = secrets["api_token"] ?: current.mediaHubToken,
            )

            SLUG_JELLYFIN -> current.copy(
                cinemaIconEnabled = enabled,
                mediaHubVideoPlayerMode = when ((options["default_player"] as? String)?.lowercase()) {
                    "external" -> "jellyfin_client"
                    "libmpv" -> "native_media3"
                    else -> current.mediaHubVideoPlayerMode
                },
            )

            SLUG_SEERR -> current.copy(
                seerrUrl = (options["server_url"] as? String)?.trim()?.trimEnd('/') ?: current.seerrUrl,
                seerrApiKey = secrets["api_key"] ?: current.seerrApiKey,
            )

            SLUG_HOME_ASSISTANT -> current.copy(
                haUrl = (options["ha_url"] as? String)?.trim()?.trimEnd('/') ?: current.haUrl,
                discoveryPrefix = (options["mqtt_topic_prefix"] as? String)?.trim()?.ifEmpty { null }
                    ?: current.discoveryPrefix,
                haToken = secrets["access_token"] ?: current.haToken,
                mqttPassword = secrets["mqtt_password"] ?: current.mqttPassword,
            )

            SLUG_ANTIGRAVITY -> current.copy(
                agyPluginEnabled = options["enabled"] as? Boolean ?: current.agyPluginEnabled,
                agySkinMascotEnabled = options["agy_skin_mascot_enabled"] as? Boolean ?: current.agySkinMascotEnabled,
                agyOnboardingTipsEnabled = options["show_onboarding_tips"] as? Boolean ?: current.agyOnboardingTipsEnabled,
                agyGlobalCompanionEnabled = options["global_companion_enabled"] as? Boolean ?: current.agyGlobalCompanionEnabled,
                agyCompanionAiQuipsEnabled = options["companion_ai_quips_enabled"] as? Boolean ?: current.agyCompanionAiQuipsEnabled,
                agyProactiveAlertsEnabled = options["proactive_alerts_enabled"] as? Boolean ?: current.agyProactiveAlertsEnabled,
                agyLocalAndroidNodeEnabled = options["local_android_node_enabled"] as? Boolean ?: current.agyLocalAndroidNodeEnabled,
            )

            SLUG_STREAMING_HUB -> current.copy(
                streamingHubEnabled = options["enabled"] as? Boolean ?: current.streamingHubEnabled,
            )

            SLUG_MESSAGING_HUB -> current.copy(
                messagingHubEnabled = options["enabled"] as? Boolean ?: current.messagingHubEnabled,
                messagingTvPrivacyMode = options["tv_privacy_mode"] as? Boolean ?: current.messagingTvPrivacyMode,
            )

            SLUG_APP_STORE -> current.copy(
                appStoreEnabled = options["enabled"] as? Boolean ?: current.appStoreEnabled,
                appStoreGplayApiEnabled = options["enable_gplayapi"] as? Boolean ?: current.appStoreGplayApiEnabled,
            )

            SLUG_GOOGLE_HOME -> current.copy(
                googleHomeEnabled = options["enabled"] as? Boolean ?: current.googleHomeEnabled,
                googleHomeGeminiVoiceEnabled = options["enable_gemini_voice"] as? Boolean ?: current.googleHomeGeminiVoiceEnabled,
                googleHomeSourceMode = (options["source_mode"] as? String)?.trim()?.ifEmpty { null } ?: current.googleHomeSourceMode,
            )

            else -> current
        }
    }

    private fun extractLegacyFields(
        slug: String,
        runtime: FaserfRuntimeConfig,
    ): Pair<Map<String, Any?>, Map<String, String?>> = when (slug) {
        SLUG_MEDIA_HUB -> mapOf(
            "enabled" to runtime.mediaHubNativeEnabled,
            "server_url" to runtime.mediaHubUrl,
            "enable_sponsorblock" to runtime.sponsorBlockEnabled,
        ) to mapOf("api_token" to runtime.mediaHubToken.ifBlank { null })

        SLUG_JELLYFIN -> mapOf(
            "enabled" to runtime.cinemaIconEnabled,
            "default_player" to if (runtime.mediaHubVideoPlayerMode == "jellyfin_client") "external" else "libmpv",
        ) to mapOf("server_tokens" to runtime.jellyfinApiKey.ifBlank { null })

        SLUG_SEERR -> mapOf(
            "enabled" to runtime.seerrUrl.isNotBlank(),
            "server_url" to runtime.seerrUrl,
        ) to mapOf("api_key" to runtime.seerrApiKey.ifBlank { null })

        SLUG_HOME_ASSISTANT -> mapOf(
            "enabled" to runtime.haUrl.isNotBlank(),
            "ha_url" to runtime.haUrl,
            "mqtt_topic_prefix" to runtime.discoveryPrefix.ifBlank { "homeassistant" },
        ) to mapOf(
            "access_token" to runtime.haToken.ifBlank { null },
            "mqtt_password" to runtime.mqttPassword.ifBlank { null },
        )

        SLUG_ANTIGRAVITY -> mapOf(
            "enabled" to runtime.agyPluginEnabled,
            "agy_skin_mascot_enabled" to runtime.agySkinMascotEnabled,
            "show_onboarding_tips" to runtime.agyOnboardingTipsEnabled,
            "global_companion_enabled" to runtime.agyGlobalCompanionEnabled,
            "companion_ai_quips_enabled" to runtime.agyCompanionAiQuipsEnabled,
            "proactive_alerts_enabled" to runtime.agyProactiveAlertsEnabled,
            "local_android_node_enabled" to runtime.agyLocalAndroidNodeEnabled,
        ) to emptyMap()

        SLUG_STREAMING_HUB -> mapOf(
            "enabled" to runtime.streamingHubEnabled,
        ) to emptyMap()

        SLUG_MESSAGING_HUB -> mapOf(
            "enabled" to runtime.messagingHubEnabled,
            "tv_privacy_mode" to runtime.messagingTvPrivacyMode,
        ) to emptyMap()

        SLUG_APP_STORE -> mapOf(
            "enabled" to runtime.appStoreEnabled,
            "enable_gplayapi" to runtime.appStoreGplayApiEnabled,
        ) to emptyMap()

        SLUG_GOOGLE_HOME -> mapOf(
            "enabled" to runtime.googleHomeEnabled,
            "enable_gemini_voice" to runtime.googleHomeGeminiVoiceEnabled,
            "source_mode" to runtime.googleHomeSourceMode,
        ) to emptyMap()

        else -> emptyMap<String, Any?>() to emptyMap()
    }

    private fun evaluateHealth(
        manifest: PluginManifest,
        runtime: FaserfRuntimeConfig,
    ): PluginHealthReport {
        val (status, msg) = when (manifest.slug) {
            SLUG_MEDIA_HUB -> if (runtime.mediaHubUrl.isNotBlank()) {
                PluginHealthStatus.HEALTHY to "Connected to Media Hub"
            } else {
                PluginHealthStatus.DEGRADED to "Media Hub URL not configured"
            }

            SLUG_JELLYFIN -> if (runtime.jellyfinUrl.isNotBlank()) {
                PluginHealthStatus.HEALTHY to "Cinema server configured"
            } else {
                PluginHealthStatus.DEGRADED to "Add a Jellyfin or Emby server"
            }

            SLUG_SEERR -> if (runtime.seerrUrl.isNotBlank() || runtime.mediaHubUrl.isNotBlank()) {
                PluginHealthStatus.HEALTHY to "Requests ready"
            } else {
                PluginHealthStatus.DEGRADED to "Seerr URL not configured"
            }

            SLUG_HOME_ASSISTANT -> if (runtime.haUrl.isNotBlank()) {
                PluginHealthStatus.HEALTHY to "Home Assistant URL configured"
            } else {
                PluginHealthStatus.DEGRADED to "Home Assistant URL not configured"
            }

            SLUG_ANTIGRAVITY -> if (runtime.haUrl.isBlank() || runtime.haToken.isBlank()) {
                PluginHealthStatus.DEGRADED to "Requires Home Assistant plugin to be configured"
            } else {
                PluginHealthStatus.HEALTHY to "Connected via Home Assistant"
            }

            SLUG_STREAMING_HUB -> if (runtime.streamingHubEnabled) {
                PluginHealthStatus.HEALTHY to "Streaming Hub active"
            } else {
                PluginHealthStatus.DISABLED to "Streaming Hub disabled"
            }

            SLUG_MESSAGING_HUB -> if (runtime.messagingHubEnabled) {
                PluginHealthStatus.HEALTHY to "Messaging Hub active"
            } else {
                PluginHealthStatus.DISABLED to "Messaging Hub disabled"
            }

            SLUG_APP_STORE -> if (runtime.appStoreEnabled) {
                PluginHealthStatus.HEALTHY to "Unified Store active"
            } else {
                PluginHealthStatus.DISABLED to "Unified Store disabled"
            }

            SLUG_GOOGLE_HOME -> if (runtime.haUrl.isNotBlank() || runtime.googleHomeEnabled) {
                PluginHealthStatus.HEALTHY to "Smart Home hub ready"
            } else {
                PluginHealthStatus.DEGRADED to "Configure Home Assistant or Google Home"
            }

            else -> PluginHealthStatus.HEALTHY to "Ready"
        }
        return PluginHealthReport(slug = manifest.slug, status = status, message = msg)
    }
}
