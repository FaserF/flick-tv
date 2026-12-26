// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.control

import app.flick.tv.EcosystemOverlay
import app.flick.tv.home.LauncherTab
import de.faserf.common.SettingSpec
import de.faserf.common.SettingType

internal data class ControlRouteSpec(
    val id: String,
    val label: String,
    val profile: String,
    val subRoutes: List<String> = emptyList(),
)

internal data class ControlActionSpec(
    val id: String,
    val description: String,
    val args: List<String> = emptyList(),
)

/**
 * Static registry of Android routes, actions, and extra setting specs exposed
 * via `FaserfConfigReceiver` (`cmd=control`) and exported to `control-manifest.json`.
 */
internal object AndroidControlSpecs {
    val EXTRA_SETTING_SPECS: List<SettingSpec> = listOf(
        SettingSpec("wallpaper_source_mode", SettingType.Enum, "local", enumValues = listOf("local", "seerr", "bing", "unsplash", "ha"), description = "Wallpaper source mode", store = "wallpaper"),
        SettingSpec("wallpaper_interval_seconds", SettingType.Int, "45", 15.0, 900.0, description = "Wallpaper rotation interval in seconds", store = "wallpaper"),
        SettingSpec("phone_icon_shape", SettingType.String, "CIRCLE", description = "Phone icon shape", store = "phone_prefs"),
        SettingSpec("phone_themed_icons", SettingType.Bool, "false", description = "Enable themed icons on phone", store = "phone_prefs"),
        SettingSpec("phone_grid_cols", SettingType.Int, "4", 3.0, 6.0, description = "Phone home grid columns", store = "phone_prefs"),
        SettingSpec("phone_grid_rows", SettingType.Int, "5", 4.0, 7.0, description = "Phone home grid rows", store = "phone_prefs"),
        SettingSpec("phone_auto_dpi_grid", SettingType.Bool, "true", description = "Auto-size phone grid from DPI", store = "phone_prefs"),
        SettingSpec("phone_dock_slots", SettingType.Int, "4", 3.0, 6.0, description = "Phone hotseat dock slots", store = "phone_prefs"),
        SettingSpec("phone_compact_margins", SettingType.Bool, "false", description = "Compact phone launcher margins", store = "phone_prefs"),
        SettingSpec("phone_one_hand_reachability", SettingType.Bool, "false", description = "Enable one-hand reachability", store = "phone_prefs"),
        SettingSpec("phone_home_labels", SettingType.Bool, "true", description = "Show phone home app labels", store = "phone_prefs"),
        SettingSpec("phone_drawer_labels", SettingType.Bool, "true", description = "Show phone drawer app labels", store = "phone_prefs"),
        SettingSpec("phone_notif_dots", SettingType.Bool, "true", description = "Show notification dots on phone", store = "phone_prefs"),
        SettingSpec("phone_lock_layout", SettingType.Bool, "false", description = "Lock phone home layout", store = "phone_prefs"),
    )

    val ROUTES: List<ControlRouteSpec> = listOf(
        ControlRouteSpec("home", "Home / Start", "both"),
        ControlRouteSpec("tab.for_you", "TV For You", "tv"),
        ControlRouteSpec("tab.movies", "TV Movies", "tv"),
        ControlRouteSpec("tab.series", "TV Series", "tv"),
        ControlRouteSpec("tab.collections", "TV Collections", "tv"),
        ControlRouteSpec("tab.seerr", "TV Seerr", "tv"),
        ControlRouteSpec("tab.live_tv", "TV Live TV", "tv"),
        ControlRouteSpec("tab.music", "TV Music", "tv"),
        ControlRouteSpec("tab.home_assistant", "TV Home Assistant", "tv"),
        ControlRouteSpec("tab.hermes", "TV Hermes", "tv"),
        ControlRouteSpec("tab.agents", "TV Agents", "tv"),
        ControlRouteSpec("tab.widgets", "TV Widgets", "tv"),
        ControlRouteSpec("phone.home", "Phone Home", "phone"),
        ControlRouteSpec("launcher", "Smart Home Sheet", "both"),
        ControlRouteSpec("hermes", "Hermes Agent", "both"),
        ControlRouteSpec("cinema", "Cinema Hub", "both", listOf("item", "server")),
        ControlRouteSpec("music", "Music Hub", "both"),
        ControlRouteSpec("video", "Video Hub", "both", listOf("video_id")),
        ControlRouteSpec("media_hub", "Media Hub", "both"),
        ControlRouteSpec("settings", "Launcher Settings", "both", listOf("general", "appearance", "home_assistant", "media_hub", "phone_home_gestures", "updates", "about")),
        ControlRouteSpec("wallpaper", "Wallpaper & Style", "both"),
        ControlRouteSpec("qr_login", "QR SSO Login", "both"),
        ControlRouteSpec("wizard", "Setup Wizard", "both"),
        ControlRouteSpec("app_updated", "App Updated (What's New)", "both", listOf("prev")),
        ControlRouteSpec("update_available", "App Update Available", "both"),
        ControlRouteSpec("tv_remote", "TV Remote", "both"),
        ControlRouteSpec("updates", "Fleet Updates", "both"),
        ControlRouteSpec("private_dns", "Private DNS", "both"),
        ControlRouteSpec("integrations", "Integrations Hub", "both"),
        ControlRouteSpec("tailscale", "Tailscale", "both"),
        ControlRouteSpec("dbf", "DBF Departures", "both"),
        ControlRouteSpec("agents", "Antigravity Agents", "both"),
        ControlRouteSpec("store", "Store & Plugins", "both", listOf("apps", "plugins")),
        ControlRouteSpec("streaming_hub", "Streaming Hub", "both"),
        ControlRouteSpec("messaging_hub", "Messaging Hub", "both"),
        ControlRouteSpec("google_home", "Google Home Hub", "both"),
    )

    val ACTIONS: List<ControlActionSpec> = listOf(
        ControlActionSpec("media.play", "Start or resume Media Hub playback"),
        ControlActionSpec("media.pause", "Pause Media Hub playback"),
        ControlActionSpec("media.toggle", "Toggle Media Hub play/pause"),
        ControlActionSpec("media.next", "Skip to next track"),
        ControlActionSpec("media.previous", "Skip to previous track"),
        ControlActionSpec("media.status", "Return current Media Hub playback state"),
        ControlActionSpec("jellyfin.connect", "Configure Jellyfin URL/API key and sync Cinema vault", listOf("url", "apiKey")),
        ControlActionSpec("jellyfin.play", "Open Cinema item playback", listOf("itemId", "serverId")),
        ControlActionSpec("ha.sso.start", "Launch HA OIDC SSO login flow"),
        ControlActionSpec("accounts.sync", "Trigger central account sync via Media Hub / Cinema vault"),
        ControlActionSpec("auth.logout", "Clear stored Media Hub session token"),
        ControlActionSpec("ha.mqtt.status", "Return HA MQTT bridge & companion pairing status"),
        ControlActionSpec("ha.mqtt.sync", "Start or refresh HA MQTT bridge service"),
        ControlActionSpec("virtual_apps.list", "List visible virtual app entries"),
        ControlActionSpec("virtual_apps.launch", "Launch a virtual app by id or package", listOf("id")),
        ControlActionSpec("wallpaper.status", "Return unified wallpaper status"),
        ControlActionSpec("wallpaper.update", "Update wallpaper source mode or rotation interval", listOf("sourceMode", "intervalSeconds")),
        ControlActionSpec("updater.check", "Check for launcher OTA updates"),
        ControlActionSpec("updater.status", "Return current OTA updater state"),
        ControlActionSpec("ambilight.status", "Return ambilight controller status"),
        ControlActionSpec("ambilight.calibrate", "Start ambilight calibration"),
        ControlActionSpec("ambilight.restore", "Restore and pause ambilight"),
        ControlActionSpec("companion.info", "Return companion pairing JSON"),
        ControlActionSpec("companion.rotate_pin", "Rotate companion pairing PIN"),
        ControlActionSpec("debug.hud", "Toggle debug HUD overlay", listOf("enabled")),
        ControlActionSpec("hermes.query", "Route a local Hermes command query", listOf("query")),
    )

    fun tabForRoute(route: String): LauncherTab? = when (route.trim().lowercase()) {
        "tab.for_you", "for_you" -> LauncherTab.ForYou
        "tab.movies", "movies" -> LauncherTab.Movies
        "tab.series", "series" -> LauncherTab.Series
        "tab.collections", "collections" -> LauncherTab.Collections
        "tab.seerr", "seerr" -> LauncherTab.Seerr
        "tab.live_tv", "live_tv" -> LauncherTab.LiveTv
        "tab.music", "music_tab" -> LauncherTab.Music
        "tab.home_assistant", "home_assistant" -> LauncherTab.HomeAssistant
        "tab.hermes", "hermes_tab" -> LauncherTab.Hermes
        "tab.agents", "agents_tab" -> LauncherTab.Agents
        "tab.widgets", "widgets" -> LauncherTab.Widgets
        else -> null
    }

    fun overlayForRoute(route: String, sub: String? = null): EcosystemOverlay? = when (route.trim().lowercase()) {
        "launcher" -> EcosystemOverlay.LauncherThreeWay
        "hermes" -> EcosystemOverlay.HermesAgent
        "cinema" -> EcosystemOverlay.Cinema(initialItemId = sub?.takeIf { it.isNotBlank() })
        "music" -> EcosystemOverlay.Music
        "video" -> EcosystemOverlay.Video(initialVideoId = sub?.takeIf { it.isNotBlank() })
        "media_hub" -> EcosystemOverlay.MediaHub
        "settings" -> EcosystemOverlay.LauncherSettings(initialSectionId = sub?.takeIf { it.isNotBlank() })
        "wallpaper" -> EcosystemOverlay.WallpaperAndStyle
        "qr_login" -> EcosystemOverlay.QrSsoLogin
        "wizard" -> EcosystemOverlay.SetupWizard
        "app_updated" -> EcosystemOverlay.AppUpdated(previousVersion = sub?.takeIf { it.isNotBlank() } ?: "0.5.11")
        "update_available" -> EcosystemOverlay.UpdateAvailable
        "tv_remote" -> EcosystemOverlay.TvRemote
        "pc_remote", "pc-remote" -> EcosystemOverlay.PcRemote(host = sub?.takeIf { it.isNotBlank() })
        "updates" -> EcosystemOverlay.Updates
        "private_dns", "dns" -> EcosystemOverlay.PrivateDns
        "integrations" -> EcosystemOverlay.IntegrationsHub
        "tailscale" -> EcosystemOverlay.Tailscale
        "dbf" -> EcosystemOverlay.DbfDepartures
        "agents" -> EcosystemOverlay.Agents(entryId = sub?.takeIf { it.isNotBlank() })
        "store", "plugins" -> EcosystemOverlay.StoreAndPlugins(initialTab = sub?.takeIf { it.isNotBlank() })
        "streaming_hub" -> EcosystemOverlay.StreamingHub
        "messaging_hub" -> EcosystemOverlay.MessagingHub(initialThreadId = sub?.takeIf { it.isNotBlank() })
        "google_home" -> EcosystemOverlay.GoogleHome(initialFocusId = sub?.takeIf { it.isNotBlank() })
        "virtual_app" -> sub?.takeIf { it.isNotBlank() }?.let { EcosystemOverlay.VirtualApp(it) }
        else -> null
    }
}
