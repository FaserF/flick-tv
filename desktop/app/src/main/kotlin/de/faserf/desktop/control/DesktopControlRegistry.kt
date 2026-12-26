// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.control

import de.faserf.control.ActionSpec
import de.faserf.control.ControlRegistry
import de.faserf.control.RouteSpec
import de.faserf.control.SettingSpec
import de.faserf.desktop.state.DesktopRoute

/** Builds the canonical [ControlRegistry] describing all desktop routes, settings, and actions. */
object DesktopControlRegistry {
    const val APP_NAME = "SmartHomeLauncher"
    const val PLATFORM = "desktop"

    fun build(appVersion: String = "0.5.0"): ControlRegistry {
        val registry = ControlRegistry(
            appName = APP_NAME,
            appVersion = appVersion,
            platform = PLATFORM,
        )
        registry.registerRoutes(routeSpecs())
        registry.registerSettings(settingSpecs())
        registry.registerActions(actionSpecs())
        return registry
    }

    private fun routeSpecs(): List<RouteSpec> = listOf(
        RouteSpec(
            id = DesktopRoute.CINEMA.name,
            label = DesktopRoute.CINEMA.label,
            subRoutes = listOf("discover", "libraries", "live_tv", "requests", "downloads", "search", "server_dialog"),
            description = "Jellyfin/Emby cinema hub",
            platform = PLATFORM,
        ),
        RouteSpec(
            id = DesktopRoute.MUSIC.name,
            label = DesktopRoute.MUSIC.label,
            subRoutes = listOf("lyrics", "queue", "audio_lab", "shortcuts"),
            description = "Multi-provider native music player",
            platform = PLATFORM,
        ),
        RouteSpec(
            id = DesktopRoute.VIDEO.name,
            label = DesktopRoute.VIDEO.label,
            subRoutes = listOf("youtube", "local", "settings_dialog"),
            description = "Video hub and libmpv playback",
            platform = PLATFORM,
        ),
        RouteSpec(
            id = DesktopRoute.PHONE_LINK.name,
            label = DesktopRoute.PHONE_LINK.label,
            subRoutes = listOf("notifications", "comms", "files", "photos", "screen_stream"),
            description = "Android Phone Link integration",
            platform = PLATFORM,
        ),
        RouteSpec(
            id = DesktopRoute.STREAMING.name,
            label = DesktopRoute.STREAMING.label,
            description = "Unified streaming catalog",
            platform = PLATFORM,
        ),
        RouteSpec(
            id = DesktopRoute.MESSAGING.name,
            label = DesktopRoute.MESSAGING.label,
            description = "Cross-device messaging hub",
            platform = PLATFORM,
        ),
        RouteSpec(
            id = DesktopRoute.GOOGLE_HOME.name,
            label = DesktopRoute.GOOGLE_HOME.label,
            description = "Google Home smart devices and automations",
            platform = PLATFORM,
        ),
        RouteSpec(
            id = DesktopRoute.ROUTINES.name,
            label = DesktopRoute.ROUTINES.label,
            subRoutes = listOf("routines", "templates", "health"),
            description = "Routine Studio v10 visual automation builder and Fleet Sync",
            platform = PLATFORM,
        ),
        RouteSpec(
            id = DesktopRoute.STORE.name,
            label = DesktopRoute.STORE.label,
            subRoutes = listOf("installed", "catalog", "plugins"),
            description = "App and plugin store",
            platform = PLATFORM,
        ),
        RouteSpec(
            id = DesktopRoute.AGENTS.name,
            label = DesktopRoute.AGENTS.label,
            description = "AI agents dashboard",
            platform = PLATFORM,
        ),
        RouteSpec(
            id = DesktopRoute.HERMES_CHAT.name,
            label = DesktopRoute.HERMES_CHAT.label,
            description = "Hermes AI chat assistant",
            platform = PLATFORM,
        ),
        RouteSpec(
            id = DesktopRoute.OMNIDESK.name,
            label = DesktopRoute.OMNIDESK.label,
            subRoutes = listOf("hardware", "lights", "ambilight"),
            description = "OmniDesk hardware control and spatial lighting",
            platform = PLATFORM,
        ),
        RouteSpec(
            id = DesktopRoute.SWITCHCRAFT.name,
            label = DesktopRoute.SWITCHCRAFT.label,
            subRoutes = listOf("detection", "winget", "sandbox", "sign", "sap", "hub"),
            description = "SwitchCraft Windows installer packaging virtual app",
            platform = PLATFORM,
        ),
        RouteSpec(
            id = DesktopRoute.NEXSCORE.name,
            label = DesktopRoute.NEXSCORE.label,
            subRoutes = listOf("catalog", "players", "scoreboards", "sudoku", "party_decks", "digital", "hub_sync"),
            description = "NexScore scoreboards, Volleyball, Sudoku campaign, party decks, and digital AI card games",
            platform = PLATFORM,
        ),
        RouteSpec(
            id = DesktopRoute.TV_REMOTE.name,
            label = DesktopRoute.TV_REMOTE.label,
            subRoutes = listOf("dpad", "keyboard", "apps"),
            description = "TV companion remote control",
            platform = PLATFORM,
        ),
        RouteSpec(
            id = DesktopRoute.HUB.name,
            label = DesktopRoute.HUB.label,
            subRoutes = listOf("overview", "monitor", "coding", "automations", "news", "knowledge"),
            description = "Hermes Hub miniapps",
            platform = PLATFORM,
        ),
        RouteSpec(
            id = DesktopRoute.SETTINGS.name,
            label = DesktopRoute.SETTINGS.label,
            subRoutes = listOf("language", "display", "media_hub", "hotkeys", "updates", "cast", "plugins", "permissions", "backup", "wallpaper"),
            description = "Unified desktop settings",
            platform = PLATFORM,
        ),
    )

    private fun settingSpecs(): List<SettingSpec> = listOf(
        SettingSpec("forceTvMode", "boolean", false, "Force 10-ft TV navigation mode"),
        SettingSpec("language", "string", "system", "UI language", listOf("system", "en", "de")),
        SettingSpec("theme", "string", "dark", "UI theme", listOf("dark", "light", "system")),
        SettingSpec("mediaHubBaseUrl", "string", "", "Media Hub base URL"),
        SettingSpec("tvCompanionHost", "string", "", "TV companion host"),
        SettingSpec("tvCompanionPort", "int", 8765, "TV companion port"),
        SettingSpec("updateFeedUrl", "string", "", "Signed appcast update feed URL"),
        SettingSpec("receiverName", "string", "Desktop Cinema", "Cast receiver display name"),
        SettingSpec("haUrl", "string", "", "Home Assistant base URL"),
        SettingSpec("companionEnabled", "boolean", true, "Enable companion HTTP server"),
        SettingSpec("companionPort", "int", 8765, "Companion HTTP server port"),
        SettingSpec("lightingRoomProfile", "string", "living_room", "Ambilight room profile"),
        SettingSpec("omnideskEnabled", "boolean", false, "Auto-start OmniDesk sidecar"),
        SettingSpec("activePreset", "string", "default", "Configuration preset"),
        SettingSpec("hideUnavailableFeatures", "boolean", false, "Hide unavailable sidebar items"),
        SettingSpec("lightingMonitorIndex", "int", 0, "Ambilight monitor index"),
        SettingSpec("lightingCaptureMode", "string", "media_only", "Ambilight capture mode"),
        SettingSpec("lightingDynamicBrightness", "boolean", true, "Dynamic Ambilight brightness"),
        SettingSpec("lightingNightMaxBrightness", "int", 45, "Night max brightness percent"),
        SettingSpec("lightingAutoTurnOnDark", "boolean", true, "Auto turn on lights in dark scenes"),
        SettingSpec("omnideskPort", "int", 17890, "OmniDesk sidecar port"),
        SettingSpec("mqttHost", "string", "", "MQTT broker host"),
        SettingSpec("mqttPort", "int", 1883, "MQTT broker port"),
        SettingSpec("mqttUsername", "string", "", "MQTT username"),
        SettingSpec("mqttUseTls", "boolean", false, "Enable MQTT TLS"),
        SettingSpec("mqttTopicPrefix", "string", "homeassistant", "MQTT discovery prefix"),
        SettingSpec("launcherAccountBaseUrl", "string", "", "Central launcher account sync URL"),
        SettingSpec("seerrBaseUrl", "string", "", "Seerr request server base URL"),
        SettingSpec("telegramApprovalRequired", "boolean", true, "Require Telegram approval for sensitive actions"),
        SettingSpec("respectFocusAssist", "boolean", true, "Respect Windows Focus Assist"),
        SettingSpec("autoMuteOnCall", "boolean", true, "Auto-mute playback during incoming calls"),
        SettingSpec("cinema.autoFrameRate", "boolean", false, "Match display refresh rate"),
        SettingSpec("cinema.matchDisplayResolution", "boolean", false, "Match display resolution"),
        SettingSpec("cinema.dolbyVisionEnabled", "boolean", false, "Enable Dolby Vision output"),
        SettingSpec("cinema.hdrToSdrToneMapping", "boolean", true, "Enable HDR to SDR tone mapping"),
        SettingSpec("cinema.audioPassthroughEnabled", "boolean", false, "Enable WASAPI audio passthrough"),
        SettingSpec("cinema.downmixNormalize", "boolean", false, "Normalize downmixed audio"),
        SettingSpec("cinema.shaderPreset", "string", "NONE", "mpv GLSL shader preset"),
        SettingSpec("cinema.mpvCustomConfig", "string", "", "Custom mpv.conf lines"),
    )

    private fun actionSpecs(): List<ActionSpec> = listOf(
        ActionSpec("music.play", "Play music track", mapOf("id" to "string", "title" to "string", "artist" to "string", "provider" to "string")),
        ActionSpec("music.pause", "Toggle music pause/resume"),
        ActionSpec("music.next", "Skip to next track in queue"),
        ActionSpec("music.search", "Search music across providers", mapOf("query" to "string", "provider" to "string")),
        ActionSpec("video.open", "Open video stream in libmpv", mapOf("title" to "string", "url" to "string", "startSeconds" to "number")),
        ActionSpec("playback.stop", "Stop active playback"),
        ActionSpec("playback.seek", "Seek relative seconds", mapOf("deltaSeconds" to "number")),
        ActionSpec("playback.volume", "Adjust volume delta", mapOf("delta" to "number")),
        ActionSpec("playback.mute", "Toggle mute"),
        ActionSpec("jellyfin.connect", "Save and activate a Jellyfin/Emby server", mapOf("name" to "string", "url" to "string", "token" to "string", "userId" to "string")),
        ActionSpec("cinema.search", "Navigate to Cinema search", mapOf("query" to "string")),
        ActionSpec("seerr.request", "Navigate to Seerr requests tab", mapOf("query" to "string")),
        ActionSpec("ha.sso.start", "Trigger Home Assistant OIDC SSO flow"),
        ActionSpec("accounts.sync", "Trigger central launcher account sync"),
        ActionSpec("cast.start", "Open cast sheet or cast current music queue", mapOf("mode" to "string")),
        ActionSpec("handoff.send", "Open universal handoff picker or send payload", mapOf("title" to "string", "kind" to "string")),
        ActionSpec("plugin.install", "Install plugin by id", mapOf("id" to "string")),
        ActionSpec("plugin.uninstall", "Uninstall plugin by id", mapOf("id" to "string")),
        ActionSpec("update.check", "Check signed appcast update feed", mapOf("feedUrl" to "string")),
        ActionSpec("quickSearch.open", "Open quick search dialog"),
        ActionSpec("quickSearch.close", "Close quick search dialog"),
        ActionSpec("remote.key", "Send keycode to TV companion", mapOf("keyCode" to "string")),
        ActionSpec("remote.text", "Send text to TV companion", mapOf("text" to "string")),
        ActionSpec("tvMode.toggle", "Toggle Force 10-ft TV Mode"),
        ActionSpec("network.set_offline", "Toggle offline simulation mode", mapOf("offline" to "boolean")),
        ActionSpec("auth.simulate_expired_token", "Simulate expired OIDC/session token"),
        ActionSpec("video.simulate_mpv_missing", "Simulate missing libmpv fallback"),
        ActionSpec("update.verify_package", "Verify update package signature and version", mapOf("bad_signature" to "boolean", "downgrade" to "boolean")),
        ActionSpec("deeplink.dispatch", "Dispatch a faserf-app:// deep link", mapOf("uri" to "string")),
        ActionSpec("window.tray_minimize", "Minimize window to system tray", mapOf("autostart" to "boolean")),
        ActionSpec("window.restore", "Restore window from system tray"),
        ActionSpec("window.display_recovery", "Verify display bounds recovery", mapOf("simulate_monitor_disconnect" to "boolean")),
        ActionSpec("packaging.verify_lifecycle", "Verify installer/upgrade/uninstall lifecycle hooks"),
    )
}
