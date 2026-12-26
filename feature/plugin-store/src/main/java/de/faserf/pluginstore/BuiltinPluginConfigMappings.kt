// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.pluginstore

import de.faserf.common.FaserfRuntimeConfig
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginKind
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginPlatform

/**
 * Canonical slug registry, legacy [FaserfRuntimeConfig] migrations, write-back mappings,
 * and health checks for all 58 official plugins in `plugins/repository.json`.
 */
object BuiltinPluginConfigMappings {
    const val SLUG_MEDIA_HUB = "media-hub"
    const val SLUG_JELLYFIN = "jellyfin"
    const val SLUG_SEERR = "seerr"
    const val SLUG_HOME_ASSISTANT = "homeassistant"
    const val SLUG_ANTIGRAVITY = "antigravity"
    const val SLUG_STREAMING_HUB = "streaming-hub"
    const val SLUG_MESSAGING_HUB = "messaging-hub"
    const val SLUG_APP_STORE = "app-store"
    const val SLUG_GOOGLE_HOME = "google-home"
    const val SLUG_VIDEO_HUB = "video-hub"
    const val SLUG_SHORTS_HUB = "shorts-hub"
    const val SLUG_HERMES_AI = "hermes-ai"
    const val SLUG_ROUTINES = "routines"
    const val SLUG_TV_REMOTE = "tv-remote"
    const val SLUG_PRIVATE_DNS = "private-dns"
    const val SLUG_VIRTUAL_ANDROID = "virtual-android"
    const val SLUG_INTEGRATIONS_HUB = "integrations-hub"
    const val SLUG_UPDATES_HUB = "updates-hub"
    const val SLUG_MQTT_BRIDGE = "mqtt-bridge"
    const val SLUG_TAILSCALE = "tailscale"
    const val SLUG_PAPERLESS = "paperless"
    const val SLUG_SHIELDDNS = "shielddns"
    const val SLUG_AEGISBOT = "aegisbot"
    const val SLUG_DBF_TRANSIT = "dbf-transit"
    const val SLUG_FINANCE_HUB = "finance-hub"
    const val SLUG_OPENWRT = "openwrt"
    const val SLUG_MORPHE = "morphe"
    const val SLUG_OMNIROUTE = "omniroute"
    const val SLUG_PWA_APPS = "pwa-apps"
    const val SLUG_AMBILIGHT_SPATIAL = "ambilight-spatial"
    const val SLUG_EYE_CARE_WELLBEING = "eye-care-wellbeing"
    const val SLUG_SOUNDSCAPES = "soundscapes"
    const val SLUG_CAST_HANDOFF = "cast-handoff"
    const val SLUG_NOTIFICATION_BLOCKER = "notification-blocker"
    const val SLUG_KIDS_PROFILES = "kids-profiles"
    const val SLUG_OMNIDESK_PERIPHERALS = "omnidesk-peripherals"
    const val SLUG_SWITCHCRAFT = "switchcraft"
    const val SLUG_NEXSCORE = "nexscore"
    const val SLUG_ACTION_LOOP_ASSISTANT = "action-loop-assistant"
    const val SLUG_NOISE_JANITOR_DIGEST = "noise-janitor-digest"
    const val SLUG_OTP_PARCEL_EXTRACTOR = "otp-parcel-extractor"
    const val SLUG_SMART_REPLY_DRAFTER = "smart-reply-drafter"
    const val SLUG_SOURCE_ANDROID_OS = "source-android-os"
    const val SLUG_SOURCE_WINDOWS_OS = "source-windows-os"
    const val SLUG_SOURCE_REDROID = "source-redroid"
    const val SLUG_SOURCE_HA_NOTIFICATIONS = "source-ha-notifications"
    const val SLUG_SOURCE_WELLBEING = "source-wellbeing"
    const val SLUG_SOURCE_SYSTEM_LIVE = "source-system-live"
    const val SLUG_HA_MYDEALZ_DEALS = "ha-mydealz-deals"
    const val SLUG_HA_FOODSHARING_ALERTS = "ha-foodsharing-alerts"
    const val SLUG_HA_MAIL_HUB_NOTIFY = "ha-mail-hub-notify"
    const val SLUG_HA_KADERMANAGER_EVENTS = "ha-kadermanager-events"
    const val SLUG_UPDATE_LAUNCHER_OTA = "update-source-launcher-ota"
    const val SLUG_UPDATE_ANDROID_SYSTEM = "update-source-android-system"
    const val SLUG_UPDATE_LAUNCHER_PLUGINS = "update-source-launcher-plugins"
    const val SLUG_UPDATE_APPS = "update-source-apps"
    const val SLUG_UPDATE_MORPHE = "update-source-morphe"
    const val SLUG_UPDATE_HOME_ASSISTANT = "update-source-homeassistant"

    /** Fallback metadata used when binding runtime before bundled YAML assets finish parsing. */
    data class OfficialPluginFallback(
        val slug: String,
        val name: String,
        val kind: PluginKind,
        val category: String,
        val platforms: List<PluginPlatform> = PluginPlatform.entries,
        val coreProtected: Boolean = false,
        val virtualAppId: String? = null,
        val defaultEnabled: Boolean = true,
        val engine: String? = null,
    )

    private val WIN_WEB = listOf(PluginPlatform.WINDOWS, PluginPlatform.WEB)
    private val TV_PHONE = listOf(PluginPlatform.ANDROID_TV, PluginPlatform.ANDROID_PHONE)
    private val TV_PHONE_WIN = listOf(PluginPlatform.ANDROID_TV, PluginPlatform.ANDROID_PHONE, PluginPlatform.WINDOWS)
    private val PHONE_WIN_WEB = listOf(PluginPlatform.ANDROID_PHONE, PluginPlatform.WINDOWS, PluginPlatform.WEB)
    private val TV_WIN = listOf(PluginPlatform.ANDROID_TV, PluginPlatform.WINDOWS)

    val ALL_OFFICIAL_PLUGINS: List<OfficialPluginFallback> = listOf(
        OfficialPluginFallback(SLUG_MEDIA_HUB, "Media Hub", PluginKind.HYBRID, "media", virtualAppId = "music"),
        OfficialPluginFallback(SLUG_JELLYFIN, "Jellyfin & Emby", PluginKind.HYBRID, "media", virtualAppId = "media"),
        OfficialPluginFallback(SLUG_SEERR, "Seerr", PluginKind.VIRTUAL_APP, "media", virtualAppId = "media"),
        OfficialPluginFallback(SLUG_HOME_ASSISTANT, "Home Assistant", PluginKind.HYBRID, "smart_home", virtualAppId = "home"),
        OfficialPluginFallback(SLUG_ANTIGRAVITY, "Antigravity Agents", PluginKind.HYBRID, "ai", virtualAppId = "agents", defaultEnabled = false),
        OfficialPluginFallback(SLUG_STREAMING_HUB, "Streaming Hub", PluginKind.HYBRID, "media", TV_PHONE_WIN, virtualAppId = "media"),
        OfficialPluginFallback(SLUG_MESSAGING_HUB, "Messaging Hub", PluginKind.HYBRID, "communications", TV_PHONE_WIN, virtualAppId = "messages"),
        OfficialPluginFallback(SLUG_APP_STORE, "Native App Store", PluginKind.VIRTUAL_APP, "store", coreProtected = true, virtualAppId = "store"),
        OfficialPluginFallback(SLUG_GOOGLE_HOME, "Google Home & Gemini", PluginKind.HYBRID, "smart_home", TV_PHONE_WIN, virtualAppId = "google_home"),
        OfficialPluginFallback(SLUG_VIDEO_HUB, "Video Hub", PluginKind.HYBRID, "media", virtualAppId = "media"),
        OfficialPluginFallback(SLUG_SHORTS_HUB, "Shorts Hub", PluginKind.VIRTUAL_APP, "media", virtualAppId = "shorts"),
        OfficialPluginFallback(SLUG_HERMES_AI, "Hermes AI", PluginKind.HYBRID, "ai", virtualAppId = "hermes"),
        OfficialPluginFallback(SLUG_ROUTINES, "Routine Studio", PluginKind.VIRTUAL_APP, "smart_home", virtualAppId = "routines"),
        OfficialPluginFallback(SLUG_TV_REMOTE, "TV Remote", PluginKind.VIRTUAL_APP, "control", PHONE_WIN_WEB, virtualAppId = "remote"),
        OfficialPluginFallback(SLUG_PRIVATE_DNS, "Private DNS", PluginKind.HYBRID, "connectivity", TV_PHONE_WIN, virtualAppId = "private_dns"),
        OfficialPluginFallback(SLUG_VIRTUAL_ANDROID, "Cloud Phone", PluginKind.VIRTUAL_APP, "cloud", virtualAppId = "virtual_android"),
        OfficialPluginFallback(SLUG_INTEGRATIONS_HUB, "Integrations Hub", PluginKind.VIRTUAL_APP, "connectivity", virtualAppId = "integrations"),
        OfficialPluginFallback(SLUG_UPDATES_HUB, "Updates Hub", PluginKind.VIRTUAL_APP, "system", virtualAppId = "updates"),
        OfficialPluginFallback(SLUG_MQTT_BRIDGE, "MQTT Bridge", PluginKind.INTERFACE, "smart_home"),
        OfficialPluginFallback(SLUG_TAILSCALE, "Tailscale", PluginKind.INTERFACE, "connectivity"),
        OfficialPluginFallback(SLUG_PAPERLESS, "Paperless-ngx", PluginKind.INTERFACE, "productivity", PHONE_WIN_WEB),
        OfficialPluginFallback(SLUG_SHIELDDNS, "ShieldDNS", PluginKind.INTERFACE, "connectivity"),
        OfficialPluginFallback(SLUG_AEGISBOT, "AegisBot", PluginKind.INTERFACE, "automation", PHONE_WIN_WEB),
        OfficialPluginFallback(SLUG_DBF_TRANSIT, "DBF Transit", PluginKind.INTERFACE, "utilities"),
        OfficialPluginFallback(SLUG_FINANCE_HUB, "Finance Hub", PluginKind.INTERFACE, "finance", PHONE_WIN_WEB, virtualAppId = "finance"),
        OfficialPluginFallback(SLUG_OPENWRT, "OpenWrt & WoL", PluginKind.INTERFACE, "connectivity"),
        OfficialPluginFallback(SLUG_MORPHE, "Morphe", PluginKind.INTERFACE, "media", TV_PHONE),
        OfficialPluginFallback(SLUG_OMNIROUTE, "OmniRoute", PluginKind.INTERFACE, "ai"),
        OfficialPluginFallback(SLUG_PWA_APPS, "Web Apps (PWA)", PluginKind.SYSTEM_FEATURE, "apps", virtualAppId = "pwa_host"),
        OfficialPluginFallback(SLUG_AMBILIGHT_SPATIAL, "Ambilight Spatial", PluginKind.SYSTEM_FEATURE, "smart_home", TV_WIN),
        OfficialPluginFallback(SLUG_EYE_CARE_WELLBEING, "Eye Care & Wellbeing", PluginKind.SYSTEM_FEATURE, "wellbeing", TV_PHONE_WIN),
        OfficialPluginFallback(SLUG_SOUNDSCAPES, "Soundscapes", PluginKind.SYSTEM_FEATURE, "wellbeing"),
        OfficialPluginFallback(SLUG_CAST_HANDOFF, "Cast & Handoff", PluginKind.SYSTEM_FEATURE, "connectivity"),
        OfficialPluginFallback(SLUG_NOTIFICATION_BLOCKER, "Notification Blocker", PluginKind.SYSTEM_FEATURE, "wellbeing", listOf(PluginPlatform.ANDROID_PHONE)),
        OfficialPluginFallback(SLUG_KIDS_PROFILES, "Kids Profiles", PluginKind.SYSTEM_FEATURE, "system", TV_PHONE),
        OfficialPluginFallback(SLUG_OMNIDESK_PERIPHERALS, "OmniDesk & Peripherals", PluginKind.SYSTEM_FEATURE, "peripherals", WIN_WEB, virtualAppId = "omnidesk"),
        OfficialPluginFallback(SLUG_SWITCHCRAFT, "SwitchCraft", PluginKind.VIRTUAL_APP, "packaging", WIN_WEB, virtualAppId = "switchcraft"),
        OfficialPluginFallback(SLUG_NEXSCORE, "NexScore", PluginKind.VIRTUAL_APP, "games", virtualAppId = "nexscore"),
        OfficialPluginFallback(SLUG_SOURCE_ANDROID_OS, "Android OS Notifications", PluginKind.NOTIFICATION_SOURCE, "system", TV_PHONE),
        OfficialPluginFallback(SLUG_SOURCE_WINDOWS_OS, "Windows OS Notifications", PluginKind.NOTIFICATION_SOURCE, "system", WIN_WEB),
        OfficialPluginFallback(SLUG_SOURCE_REDROID, "Redroid Virtual Notifications", PluginKind.NOTIFICATION_SOURCE, "cloud"),
        OfficialPluginFallback(SLUG_SOURCE_HA_NOTIFICATIONS, "Home Assistant Notifications", PluginKind.NOTIFICATION_SOURCE, "smart_home"),
        OfficialPluginFallback(SLUG_SOURCE_WELLBEING, "Wellbeing & Eye Care Reminders", PluginKind.NOTIFICATION_SOURCE, "wellbeing"),
        OfficialPluginFallback(SLUG_SOURCE_SYSTEM_LIVE, "System & Live Updates", PluginKind.NOTIFICATION_SOURCE, "system"),
        OfficialPluginFallback(SLUG_HA_MYDEALZ_DEALS, "MyDealz Deals", PluginKind.NOTIFICATION_SOURCE, "deals"),
        OfficialPluginFallback(SLUG_HA_FOODSHARING_ALERTS, "Foodsharing Alerts", PluginKind.NOTIFICATION_SOURCE, "community"),
        OfficialPluginFallback(SLUG_HA_MAIL_HUB_NOTIFY, "Mail Hub Notifications", PluginKind.NOTIFICATION_SOURCE, "communications"),
        OfficialPluginFallback(SLUG_HA_KADERMANAGER_EVENTS, "KaderManager Events", PluginKind.NOTIFICATION_SOURCE, "sports"),
        OfficialPluginFallback(SLUG_UPDATE_LAUNCHER_OTA, "Launcher OTA Updates", PluginKind.UPDATE_SOURCE, "system_play"),
        OfficialPluginFallback(SLUG_UPDATE_ANDROID_SYSTEM, "Android OS & Stores", PluginKind.UPDATE_SOURCE, "system_play", TV_PHONE),
        OfficialPluginFallback(SLUG_UPDATE_LAUNCHER_PLUGINS, "Launcher & Audio Plugins", PluginKind.UPDATE_SOURCE, "plugins"),
        OfficialPluginFallback(SLUG_UPDATE_APPS, "Apps & Stores Updater", PluginKind.UPDATE_SOURCE, "apps"),
        OfficialPluginFallback(SLUG_UPDATE_MORPHE, "Morphe Updates", PluginKind.UPDATE_SOURCE, "morphe", TV_PHONE),
        OfficialPluginFallback(SLUG_UPDATE_HOME_ASSISTANT, "Home Assistant Updates", PluginKind.UPDATE_SOURCE, "home_assistant"),
        OfficialPluginFallback(SLUG_ACTION_LOOP_ASSISTANT, "Action Loop Assistant", PluginKind.AUTONOMOUS_ASSISTANT, "assistant", engine = "js:action-loop-assistant"),
        OfficialPluginFallback(SLUG_NOISE_JANITOR_DIGEST, "Noise Janitor & Digest", PluginKind.AUTONOMOUS_ASSISTANT, "wellbeing", engine = "js:noise-janitor-digest"),
        OfficialPluginFallback(SLUG_OTP_PARCEL_EXTRACTOR, "OTP & Parcel Extractor", PluginKind.AUTONOMOUS_ASSISTANT, "assistant", PHONE_WIN_WEB, engine = "js:otp-parcel-extractor"),
        OfficialPluginFallback(SLUG_SMART_REPLY_DRAFTER, "Smart Reply Drafter", PluginKind.AUTONOMOUS_ASSISTANT, "assistant", PHONE_WIN_WEB, engine = "js:smart-reply-drafter"),
    )

    val ALL_OFFICIAL_SLUGS: Set<String> = ALL_OFFICIAL_PLUGINS.map { it.slug }.toSet()

    /** Opt-in Home Assistant notification source plugins (also registered in [ALL_OFFICIAL_PLUGINS]). */
    val NOTIFICATION_SOURCE_PLUGINS: List<OfficialPluginFallback> = listOf(
        OfficialPluginFallback(SLUG_HA_MYDEALZ_DEALS, "HA Mydealz Deals", PluginKind.NOTIFICATION_SOURCE, "notifications", TV_PHONE_WIN),
        OfficialPluginFallback(SLUG_HA_FOODSHARING_ALERTS, "HA Foodsharing Alerts", PluginKind.NOTIFICATION_SOURCE, "notifications", TV_PHONE_WIN),
        OfficialPluginFallback(SLUG_HA_MAIL_HUB_NOTIFY, "HA Mail Hub Notify", PluginKind.NOTIFICATION_SOURCE, "notifications", TV_PHONE_WIN),
        OfficialPluginFallback(SLUG_HA_KADERMANAGER_EVENTS, "HA Kadermanager Events", PluginKind.NOTIFICATION_SOURCE, "notifications", TV_PHONE_WIN),
    )

    fun fallbackManifest(entry: OfficialPluginFallback): PluginManifest = PluginManifest(
        slug = entry.slug,
        name = entry.name,
        version = "1.0.0",
        schemaVersion = "2.0",
        builtin = true,
        removable = !entry.coreProtected,
        coreProtected = entry.coreProtected,
        defaultEnabled = entry.defaultEnabled,
        engine = entry.engine ?: "native:${entry.slug}",
        kind = entry.kind,
        platforms = entry.platforms,
        virtualAppId = entry.virtualAppId,
        category = entry.category,
    )

    fun applyToRuntimeConfig(
        slug: String,
        options: Map<String, Any?>,
        secrets: Map<String, String?>,
        current: FaserfRuntimeConfig,
    ): FaserfRuntimeConfig {
        val enabled = options["enabled"] as? Boolean ?: true
        return when (slug) {
            SLUG_MEDIA_HUB -> current.copy(
                mediaHubNativeEnabled = enabled,
                mediaHubUrl = cleanUrl(options["server_url"]) ?: current.mediaHubUrl,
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
                seerrUrl = cleanUrl(options["server_url"]) ?: current.seerrUrl,
                seerrApiKey = secrets["api_key"] ?: current.seerrApiKey,
            )
            SLUG_HOME_ASSISTANT -> current.copy(
                haUrl = cleanUrl(options["ha_url"]) ?: current.haUrl,
                discoveryPrefix = cleanStr(options["mqtt_topic_prefix"]) ?: current.discoveryPrefix,
                haToken = secrets["access_token"] ?: current.haToken,
                mqttPassword = secrets["mqtt_password"] ?: current.mqttPassword,
            )
            SLUG_ANTIGRAVITY -> current.copy(
                agyPluginEnabled = enabled,
                agySkinMascotEnabled = options["agy_skin_mascot_enabled"] as? Boolean ?: current.agySkinMascotEnabled,
                agyOnboardingTipsEnabled = options["show_onboarding_tips"] as? Boolean ?: current.agyOnboardingTipsEnabled,
                agyGlobalCompanionEnabled = options["global_companion_enabled"] as? Boolean ?: current.agyGlobalCompanionEnabled,
                agyCompanionAiQuipsEnabled = options["companion_ai_quips_enabled"] as? Boolean ?: current.agyCompanionAiQuipsEnabled,
                agyProactiveAlertsEnabled = options["proactive_alerts_enabled"] as? Boolean ?: current.agyProactiveAlertsEnabled,
                agyLocalAndroidNodeEnabled = options["local_android_node_enabled"] as? Boolean ?: current.agyLocalAndroidNodeEnabled,
            )
            SLUG_STREAMING_HUB -> current.copy(streamingHubEnabled = enabled)
            SLUG_MESSAGING_HUB -> current.copy(
                messagingHubEnabled = enabled,
                messagingTvPrivacyMode = options["tv_privacy_mode"] as? Boolean ?: current.messagingTvPrivacyMode,
            )
            SLUG_APP_STORE -> current.copy(
                appStoreEnabled = true,
                appStoreGplayApiEnabled = options["enable_gplayapi"] as? Boolean ?: current.appStoreGplayApiEnabled,
            )
            SLUG_GOOGLE_HOME -> current.copy(
                googleHomeEnabled = enabled,
                googleHomeGeminiVoiceEnabled = options["enable_gemini_voice"] as? Boolean ?: current.googleHomeGeminiVoiceEnabled,
                googleHomeSourceMode = cleanStr(options["source_mode"]) ?: current.googleHomeSourceMode,
            )
            SLUG_VIDEO_HUB -> current.copy(videoIconEnabled = enabled)
            SLUG_SHORTS_HUB -> current.copy(shortsIconEnabled = enabled)
            SLUG_HERMES_AI -> current.copy(
                hermesIconEnabled = enabled,
                hermesHubUrl = cleanUrl(options["hub_url"]) ?: current.hermesHubUrl,
                hermesToken = secrets["access_token"] ?: current.hermesToken,
            )
            SLUG_VIRTUAL_ANDROID -> current.copy(
                virtualAndroidEnabled = enabled,
                virtualAndroidUrl = cleanUrl(options["server_url"]) ?: current.virtualAndroidUrl,
                virtualAndroidApiToken = secrets["api_token"] ?: current.virtualAndroidApiToken,
            )
            SLUG_TAILSCALE -> current.copy(
                tailscaleApiUrl = cleanUrl(options["api_url"]) ?: current.tailscaleApiUrl,
                tailscaleApiKey = secrets["api_key"] ?: current.tailscaleApiKey,
            )
            SLUG_PAPERLESS -> current.copy(
                paperlessUrl = cleanUrl(options["server_url"]) ?: current.paperlessUrl,
                paperlessToken = secrets["api_token"] ?: current.paperlessToken,
            )
            SLUG_SHIELDDNS -> current.copy(
                shieldDnsUrl = cleanUrl(options["server_url"]) ?: current.shieldDnsUrl,
                shieldDnsToken = secrets["api_token"] ?: current.shieldDnsToken,
                shieldDnsDotHost = cleanStr(options["dot_hostname"]) ?: current.shieldDnsDotHost,
            )
            SLUG_AEGISBOT -> current.copy(
                aegisBotUrl = cleanUrl(options["server_url"]) ?: current.aegisBotUrl,
                aegisBotToken = secrets["api_token"] ?: current.aegisBotToken,
            )
            SLUG_DBF_TRANSIT -> current.copy(
                dbfBaseUrl = cleanUrl(options["base_url"]) ?: current.dbfBaseUrl,
                dbfFavoriteStations = cleanStr(options["favorite_stations"]) ?: current.dbfFavoriteStations,
            )
            SLUG_OPENWRT -> current.copy(
                wolMac = cleanStr(options["wol_mac"]) ?: current.wolMac,
            )
            SLUG_OMNIROUTE -> current.copy(
                omniRouteUrl = cleanUrl(options["endpoint_url"]) ?: current.omniRouteUrl,
                omniRouteModel = cleanStr(options["model"]) ?: current.omniRouteModel,
                omniRouteApiKey = secrets["api_key"] ?: current.omniRouteApiKey,
            )
            SLUG_SOUNDSCAPES -> current.copy(launcherSoundscapesEnabled = enabled)
            SLUG_UPDATE_LAUNCHER_OTA -> {
                val explicitChannel = cleanStr(options["channel"])?.lowercase()
                val legacyPre = options["include_prerelease"] as? Boolean
                val resolvedChannel = when {
                    explicitChannel in setOf("stable", "beta", "dev") -> explicitChannel!!
                    legacyPre == true -> "dev"
                    legacyPre == false && current.updateChannel.isBlank() -> "stable"
                    else -> current.updateChannel.ifBlank { "stable" }
                }
                val customRepo = cleanStr(options["custom_repo"])
                current.copy(
                    updateChannel = resolvedChannel,
                    launcherRepo = customRepo ?: current.launcherRepo,
                )
            }
            else -> current
        }
    }

    fun extractLegacyFields(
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
        SLUG_STREAMING_HUB -> mapOf("enabled" to runtime.streamingHubEnabled) to emptyMap()
        SLUG_MESSAGING_HUB -> mapOf(
            "enabled" to runtime.messagingHubEnabled,
            "tv_privacy_mode" to runtime.messagingTvPrivacyMode,
        ) to emptyMap()
        SLUG_APP_STORE -> mapOf(
            "enabled" to true,
            "enable_gplayapi" to runtime.appStoreGplayApiEnabled,
        ) to emptyMap()
        SLUG_GOOGLE_HOME -> mapOf(
            "enabled" to runtime.googleHomeEnabled,
            "enable_gemini_voice" to runtime.googleHomeGeminiVoiceEnabled,
            "source_mode" to runtime.googleHomeSourceMode,
        ) to emptyMap()
        SLUG_VIDEO_HUB -> mapOf("enabled" to runtime.videoIconEnabled) to emptyMap()
        SLUG_SHORTS_HUB -> mapOf("enabled" to runtime.shortsIconEnabled) to emptyMap()
        SLUG_HERMES_AI -> mapOf(
            "enabled" to runtime.hermesIconEnabled,
            "hub_url" to runtime.hermesHubUrl,
        ) to mapOf("access_token" to runtime.hermesToken.ifBlank { null })
        SLUG_VIRTUAL_ANDROID -> mapOf(
            "enabled" to runtime.virtualAndroidEnabled,
            "server_url" to runtime.virtualAndroidUrl,
        ) to mapOf("api_token" to runtime.virtualAndroidApiToken.ifBlank { null })
        SLUG_TAILSCALE -> mapOf("api_url" to runtime.tailscaleApiUrl) to
            mapOf("api_key" to runtime.tailscaleApiKey.ifBlank { null })
        SLUG_PAPERLESS -> mapOf("server_url" to runtime.paperlessUrl) to
            mapOf("api_token" to runtime.paperlessToken.ifBlank { null })
        SLUG_SHIELDDNS -> mapOf(
            "server_url" to runtime.shieldDnsUrl,
            "dot_hostname" to runtime.shieldDnsDotHost,
        ) to mapOf("api_token" to runtime.shieldDnsToken.ifBlank { null })
        SLUG_AEGISBOT -> mapOf("server_url" to runtime.aegisBotUrl) to
            mapOf("api_token" to runtime.aegisBotToken.ifBlank { null })
        SLUG_DBF_TRANSIT -> mapOf(
            "base_url" to runtime.dbfBaseUrl,
            "favorite_stations" to runtime.dbfFavoriteStations,
        ) to emptyMap()
        SLUG_OPENWRT -> mapOf("wol_mac" to runtime.wolMac) to emptyMap()
        SLUG_OMNIROUTE -> mapOf(
            "endpoint_url" to runtime.omniRouteUrl,
            "model" to runtime.omniRouteModel,
        ) to mapOf("api_key" to runtime.omniRouteApiKey.ifBlank { null })
        SLUG_SOUNDSCAPES -> mapOf("enabled" to runtime.launcherSoundscapesEnabled) to emptyMap()
        SLUG_UPDATE_LAUNCHER_OTA -> {
            val ch = runtime.updateChannel.lowercase().takeIf { it in setOf("stable", "beta", "dev") } ?: "stable"
            val defaultRepo = "FaserF/smarthome-launcher"
            mapOf(
                "enabled" to true,
                "channel" to ch,
                "include_prerelease" to (ch != "stable"),
                "custom_repo" to runtime.launcherRepo.takeIf { it.isNotBlank() && it != defaultRepo }.orEmpty(),
            ) to emptyMap()
        }
        else -> emptyMap<String, Any?>() to emptyMap()
    }

    fun evaluateHealth(manifest: PluginManifest, runtime: FaserfRuntimeConfig): PluginHealthReport {
        val (status, msg) = when (manifest.slug) {
            SLUG_MEDIA_HUB -> configured(runtime.mediaHubUrl.isNotBlank(), "Connected to Media Hub", "Media Hub URL not configured")
            SLUG_JELLYFIN -> configured(runtime.jellyfinUrl.isNotBlank(), "Cinema server configured", "Add a Jellyfin or Emby server")
            SLUG_SEERR -> configured(runtime.seerrUrl.isNotBlank() || runtime.mediaHubUrl.isNotBlank(), "Requests ready", "Seerr URL not configured")
            SLUG_HOME_ASSISTANT -> configured(runtime.haUrl.isNotBlank(), "Home Assistant URL configured", "Home Assistant URL not configured")
            SLUG_ANTIGRAVITY -> configured(runtime.haUrl.isNotBlank() && runtime.haToken.isNotBlank(), "Connected via Home Assistant", "Requires Home Assistant plugin to be configured")
            SLUG_STREAMING_HUB -> toggle(runtime.streamingHubEnabled, "Streaming Hub active", "Streaming Hub disabled")
            SLUG_MESSAGING_HUB -> toggle(runtime.messagingHubEnabled, "Messaging Hub active", "Messaging Hub disabled")
            SLUG_APP_STORE -> PluginHealthStatus.HEALTHY to "Core OS Store active"
            SLUG_GOOGLE_HOME -> configured(runtime.haUrl.isNotBlank() || runtime.googleHomeEnabled, "Smart Home hub ready", "Configure Home Assistant or Google Home")
            SLUG_HERMES_AI -> configured(runtime.hermesHubUrl.isNotBlank() || runtime.hermesUrl.isNotBlank(), "Hermes Hub configured", "Hermes URL not configured")
            SLUG_TAILSCALE -> configured(runtime.tailscaleApiUrl.isNotBlank(), "Tailscale API configured", "Standalone monitor mode")
            SLUG_PAPERLESS -> configured(runtime.paperlessUrl.isNotBlank(), "Paperless configured", "Paperless URL not configured")
            SLUG_SHIELDDNS -> configured(runtime.shieldDnsUrl.isNotBlank() || runtime.shieldDnsDotHost.isNotBlank(), "ShieldDNS configured", "ShieldDNS not configured")
            SLUG_AEGISBOT -> configured(runtime.aegisBotUrl.isNotBlank(), "AegisBot configured", "AegisBot not configured")
            SLUG_OMNIROUTE -> configured(runtime.omniRouteUrl.isNotBlank(), "OmniRoute configured", "OmniRoute URL not configured")
            SLUG_VIRTUAL_ANDROID -> configured(runtime.virtualAndroidUrl.isNotBlank(), "Cloud Phone configured", "Cloud Phone URL not configured")
            SLUG_OMNIDESK_PERIPHERALS -> PluginHealthStatus.HEALTHY to "Windows Desktop plugin"
            SLUG_UPDATE_LAUNCHER_OTA -> {
                val ch = runtime.updateChannel.ifBlank { "stable" }
                val repo = runtime.launcherRepo.ifBlank { "FaserF/smarthome-launcher" }
                PluginHealthStatus.HEALTHY to "Channel: $ch · $repo"
            }
            SLUG_HA_MYDEALZ_DEALS,
            SLUG_HA_FOODSHARING_ALERTS,
            SLUG_HA_MAIL_HUB_NOTIFY,
            SLUG_HA_KADERMANAGER_EVENTS,
            -> configured(runtime.haUrl.isNotBlank(), "Notification source ready", "Requires Home Assistant URL")
            else -> PluginHealthStatus.HEALTHY to "Ready"
        }
        return PluginHealthReport(slug = manifest.slug, status = status, message = msg)
    }

    private fun configured(ok: Boolean, okMsg: String, warnMsg: String): Pair<PluginHealthStatus, String> =
        if (ok) PluginHealthStatus.HEALTHY to okMsg else PluginHealthStatus.DEGRADED to warnMsg

    private fun toggle(enabled: Boolean, onMsg: String, offMsg: String): Pair<PluginHealthStatus, String> =
        if (enabled) PluginHealthStatus.HEALTHY to onMsg else PluginHealthStatus.DISABLED to offMsg

    private fun cleanUrl(value: Any?): String? = (value as? String)?.trim()?.trimEnd('/')
    private fun cleanStr(value: Any?): String? = (value as? String)?.trim()?.ifEmpty { null }
}
