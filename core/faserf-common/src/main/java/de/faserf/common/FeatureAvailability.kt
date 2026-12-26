// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

/** Backend/integration dependency required for a launcher feature to function live. */
enum class FeatureRequirement {
    NONE,
    HUB_SERVER,
    HOME_ASSISTANT,
    MQTT,
    JELLYFIN_OR_HUB,
    HERMES_OR_AI,
    OMNIROUTE,
    PAPERLESS,
    SHIELDDNS,
    AEGISBOT,
    TAILSCALE,
    VIRTUAL_ANDROID,
    MORPHE,
    DBF,
}

/**
 * Single-source-of-truth availability descriptor consumed by TV, Phone, and Settings UIs
 * so unconfigured features render consistently grayed out with a clear hint and tap-to-configure target.
 */
data class FeatureAvailability(
    val featureId: String,
    val available: Boolean,
    val requirement: FeatureRequirement,
    val hintEn: String,
    val hintDe: String,
    val settingsSectionId: String,
) {
    fun localizedHint(isGerman: Boolean): String = if (isGerman) hintDe else hintEn
}

/** Pure, deterministic evaluator mapping [FaserfRuntimeConfig] to live feature availability. */
object FeatureAvailabilityResolver {
    const val SECTION_SERVERS = "section_servers_cast"
    const val SECTION_HERMES = "section_hermes_about"
    const val SECTION_PRESETS = "section_presets_profiles"
    const val SECTION_CINEMA = "section_cinema"
    const val SECTION_VIDEO = "section_video"
    const val SECTION_UPDATES = "section_updates"
    const val SECTION_REMOTE = "section_remote_media"
    const val SECTION_LAUNCHER = "section_os_launcher"

    private fun ok(id: String, section: String = SECTION_LAUNCHER) =
        FeatureAvailability(id, true, FeatureRequirement.NONE, "", "", section)

    private fun gated(
        id: String,
        available: Boolean,
        req: FeatureRequirement,
        hintEn: String,
        hintDe: String,
        section: String,
    ) = FeatureAvailability(id, available, req, hintEn, hintDe, section)

    fun evaluateAll(cfg: FaserfRuntimeConfig): Map<String, FeatureAvailability> {
        val hasHub = cfg.mediaHubUrl.isNotBlank() || cfg.hermesHubUrl.isNotBlank()
        val hasHa = cfg.haUrl.isNotBlank()
        val hasMqtt = cfg.mqttHost.isNotBlank()
        val hasMedia = cfg.jellyfinUrl.isNotBlank() || cfg.mediaHubUrl.isNotBlank()
        val hasSeerr = cfg.seerrUrl.isNotBlank() || cfg.mediaHubUrl.isNotBlank()
        val hasHermes = cfg.hermesUrl.isNotBlank() || cfg.hermesHubUrl.isNotBlank()
        val hasOmni = cfg.omniRouteUrl.isNotBlank()
        val hasAi = hasHermes || hasOmni
        val hasPaperless = cfg.paperlessUrl.isNotBlank()
        val hasShieldDns = cfg.shieldDnsUrl.isNotBlank()
        val hasAegisBot = cfg.aegisBotUrl.isNotBlank()
        val hasTailscale = cfg.tailscaleApiUrl.isNotBlank()
        val hasVirtualAndroid = cfg.virtualAndroidEnabled && cfg.virtualAndroidUrl.isNotBlank()
        val hasMorphe = cfg.morphePortalUrl.isNotBlank()
        val hasDbf = cfg.dbfBaseUrl.isNotBlank()

        val items = listOf(
            // TV top-bar tabs
            gated("tab_home", hasHa, FeatureRequirement.HOME_ASSISTANT, "Requires Home Assistant", "Benötigt Home Assistant", SECTION_SERVERS),
            gated("tab_media", hasMedia, FeatureRequirement.JELLYFIN_OR_HUB, "Requires Jellyfin or Hub Server", "Benötigt Jellyfin oder Hub-Server", SECTION_SERVERS),
            gated("tab_hermes", hasHermes, FeatureRequirement.HERMES_OR_AI, "Requires Hermes / Hub Server", "Benötigt Hermes / Hub-Server", SECTION_HERMES),
            gated("tab_agents", hasAi, FeatureRequirement.HERMES_OR_AI, "Requires AI / Hub Server", "Benötigt KI / Hub-Server", SECTION_HERMES),
            ok("tab_widgets", SECTION_LAUNCHER),

            // Virtual apps
            gated("cinema", hasMedia, FeatureRequirement.JELLYFIN_OR_HUB, "Requires Jellyfin or Hub Server", "Benötigt Jellyfin oder Hub-Server", SECTION_CINEMA),
            gated("music", cfg.mediaHubUrl.isNotBlank(), FeatureRequirement.HUB_SERVER, "Requires Media Hub Server", "Benötigt Media-Hub-Server", SECTION_SERVERS),
            ok("video", SECTION_VIDEO),
            gated("shorts", hasHub || cfg.videoBackendPreference.isNotBlank(), FeatureRequirement.NONE, "", "", SECTION_VIDEO),
            gated("smarthome", hasHa, FeatureRequirement.HOME_ASSISTANT, "Requires Home Assistant", "Benötigt Home Assistant", SECTION_SERVERS),
            gated("hermes", hasHermes, FeatureRequirement.HERMES_OR_AI, "Requires Hermes / Hub Server", "Benötigt Hermes / Hub-Server", SECTION_HERMES),
            gated("agents", hasAi, FeatureRequirement.HERMES_OR_AI, "Requires Hermes or OmniRoute", "Benötigt Hermes oder OmniRoute", SECTION_HERMES),
            gated("virtual_android", hasVirtualAndroid, FeatureRequirement.VIRTUAL_ANDROID, "Requires Virtual Android URL", "Benötigt Virtual-Android-URL", SECTION_SERVERS),
            gated("messaging", hasHub, FeatureRequirement.HUB_SERVER, "Requires Hub Server", "Benötigt Hub-Server", SECTION_SERVERS),
            gated("streaming", hasSeerr, FeatureRequirement.JELLYFIN_OR_HUB, "Requires Seerr or Hub Server", "Benötigt Seerr oder Hub-Server", SECTION_SERVERS),
            gated("google_home", hasHa, FeatureRequirement.HOME_ASSISTANT, "Requires Home Assistant", "Benötigt Home Assistant", SECTION_SERVERS),
            ok("app_store", SECTION_LAUNCHER),
            ok("private_dns", SECTION_LAUNCHER),
            ok("remote", SECTION_REMOTE),
            ok("routines", SECTION_LAUNCHER),
            ok("integrations", SECTION_SERVERS),

            // Specific integrations & server utilities
            gated("paperless", hasPaperless, FeatureRequirement.PAPERLESS, "Requires Paperless-ngx URL", "Benötigt Paperless-ngx-URL", SECTION_SERVERS),
            gated("shielddns", hasShieldDns, FeatureRequirement.SHIELDDNS, "Requires ShieldDNS URL", "Benötigt ShieldDNS-URL", SECTION_SERVERS),
            gated("aegisbot", hasAegisBot, FeatureRequirement.AEGISBOT, "Requires AegisBot URL", "Benötigt AegisBot-URL", SECTION_SERVERS),
            gated("tailscale", hasTailscale, FeatureRequirement.TAILSCALE, "Requires Tailscale / Headscale URL", "Benötigt Tailscale- / Headscale-URL", SECTION_SERVERS),
            gated("dbf", hasDbf, FeatureRequirement.DBF, "Requires transit API URL", "Benötigt Fahrplan-API-URL", SECTION_SERVERS),
            gated("finance", hasHub, FeatureRequirement.HUB_SERVER, "Requires Hub Server (Finance)", "Benötigt Hub-Server (Finanzen)", SECTION_SERVERS),
            gated("openwrt", hasHa, FeatureRequirement.HOME_ASSISTANT, "Requires Home Assistant (OpenWrt)", "Benötigt Home Assistant (OpenWrt)", SECTION_SERVERS),
            gated("morphe", hasMorphe, FeatureRequirement.MORPHE, "Requires Morphe Portal URL", "Benötigt Morphe-Portal-URL", SECTION_UPDATES),
            gated("mqtt", hasMqtt, FeatureRequirement.MQTT, "Requires MQTT Broker", "Benötigt MQTT-Broker", SECTION_SERVERS),
            gated("omniroute", hasOmni, FeatureRequirement.OMNIROUTE, "Requires OmniRoute URL", "Benötigt OmniRoute-URL", SECTION_SERVERS),
            gated("server_backup", hasHub, FeatureRequirement.HUB_SERVER, "Requires Hub Server", "Benötigt Hub-Server", SECTION_SERVERS),
            gated("server_sync", hasHub, FeatureRequirement.HUB_SERVER, "Requires Hub Server", "Benötigt Hub-Server", SECTION_PRESETS),
        )
        return items.associateBy { it.featureId }
    }

    fun forFeature(cfg: FaserfRuntimeConfig, featureId: String): FeatureAvailability {
        val all = evaluateAll(cfg)
        return all[featureId] ?: ok(featureId)
    }

    /** Maps a VirtualApp ID or virtual package name to its availability descriptor key. */
    fun featureIdForVirtualApp(virtualIdOrPackage: String): String {
        val raw = virtualIdOrPackage.lowercase()
        return when {
            "cinema" in raw || "jellyfin" in raw -> "cinema"
            "music" in raw || "mediahub" in raw || "media_hub" in raw -> "music"
            "shorts" in raw -> "shorts"
            "video" in raw -> "video"
            "virtual_android" in raw || "virtualandroid" in raw -> "virtual_android"
            "agents" in raw || "antigravity" in raw || "agy" in raw -> "agents"
            "hermes" in raw || "jarvis" in raw -> "hermes"
            "messaging" in raw -> "messaging"
            "streaming" in raw || "seerr" in raw -> "streaming"
            "google_home" in raw || "googlehome" in raw -> "google_home"
            "smarthome" in raw || "homeassistant" in raw || "home_assistant" in raw -> "smarthome"
            "paperless" in raw -> "paperless"
            "shielddns" in raw -> "shielddns"
            "aegis" in raw -> "aegisbot"
            "tailscale" in raw -> "tailscale"
            "dbf" in raw || "transit" in raw -> "dbf"
            "finance" in raw -> "finance"
            "openwrt" in raw -> "openwrt"
            "privatedns" in raw || "private_dns" in raw -> "private_dns"
            "store" in raw -> "app_store"
            "remote" in raw -> "remote"
            "routine" in raw || "automation" in raw -> "routines"
            "integration" in raw -> "integrations"
            else -> raw
        }
    }

    fun forVirtualApp(cfg: FaserfRuntimeConfig, virtualIdOrPackage: String): FeatureAvailability =
        forFeature(cfg, featureIdForVirtualApp(virtualIdOrPackage))
}
