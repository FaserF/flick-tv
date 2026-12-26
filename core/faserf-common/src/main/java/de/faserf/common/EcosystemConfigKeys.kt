package de.faserf.common

import org.json.JSONArray
import org.json.JSONObject

/**
 * Typed key registry for [FaserfRuntimeConfig] so ADB commands can validate, inspect,
 * reset, and redact every ecosystem setting consistently.
 */
object EcosystemConfigKeys {
    val SPECS: List<SettingSpec> = listOf(
        SettingSpec("device_id", SettingType.String, "", store = "ecosystem"),
        SettingSpec("device_name", SettingType.String, "Android TV", store = "ecosystem"),
        SettingSpec("topic_prefix", SettingType.String, "smarthome", store = "ecosystem"),
        SettingSpec("discovery_prefix", SettingType.String, "homeassistant", store = "ecosystem"),
        SettingSpec("active_preset", SettingType.Enum, LauncherPreset.DEFAULT.id, enumValues = LauncherPreset.entries.map { it.id }, description = "Active launcher configuration preset", store = "ecosystem"),
        SettingSpec("hide_unavailable_features", SettingType.Bool, "false", description = "Hide features requiring unconfigured servers instead of graying them out", store = "ecosystem"),
        SettingSpec("server_entity_mappings_json", SettingType.String, "{}", description = "Non-secret HA entity mappings synced from central server", store = "ecosystem"),
        SettingSpec("mqtt_host", SettingType.String, "", store = "ecosystem"),
        SettingSpec("mqtt_port", SettingType.Int, "1883", 1.0, 65535.0, store = "ecosystem"),
        SettingSpec("mqtt_username", SettingType.String, "", store = "ecosystem"),
        SettingSpec("mqtt_password", SettingType.String, "", secret = true, store = "ecosystem"),
        SettingSpec("mqtt_tls", SettingType.Bool, "false", store = "ecosystem"),
        SettingSpec("ha_url", SettingType.String, "", store = "ecosystem"),
        SettingSpec("ha_public_url", SettingType.String, "", description = "Public or Tailnet URL for Home Assistant QR SSO", store = "ecosystem"),
        SettingSpec("ha_token", SettingType.String, "", secret = true, store = "ecosystem"),
        SettingSpec("ha_dashboard_path", SettingType.String, "", store = "ecosystem"),
        SettingSpec("ha_screensaver_path", SettingType.String, "", store = "ecosystem"),
        SettingSpec("use_ha_webview_dream", SettingType.Bool, "true", store = "ecosystem"),
        SettingSpec("spatial_depth_mode", SettingType.Enum, "subtle", enumValues = listOf("off", "subtle", "cinema"), description = "3D spatial depth mode (off, subtle, cinema)", store = "ecosystem"),
        SettingSpec("media_hub_url", SettingType.String, "", store = "ecosystem"),
        SettingSpec("media_hub_public_url", SettingType.String, "", description = "Public or Tailnet URL for Media Hub QR pairing", store = "ecosystem"),
        SettingSpec("media_hub_token", SettingType.String, "", secret = true, store = "ecosystem"),
        SettingSpec("hermes_url", SettingType.String, "", store = "ecosystem"),
        SettingSpec("hermes_token", SettingType.String, "", secret = true, store = "ecosystem"),
        SettingSpec("hermes_hub_url", SettingType.String, "", store = "ecosystem"),
        SettingSpec("hermes_hub_enabled", SettingType.Bool, "false", store = "ecosystem"),
        SettingSpec("idle_fade_seconds", SettingType.Int, "60", 0.0, 300.0, description = "Soft chrome fade after Xs, power-saving dim after 2×s", store = "ecosystem"),
        SettingSpec("jellyfin_url", SettingType.String, "", store = "ecosystem"),
        SettingSpec("jellyfin_api_key", SettingType.String, "", secret = true, store = "ecosystem"),
        SettingSpec("seerr_url", SettingType.String, "", store = "ecosystem"),
        SettingSpec("seerr_api_key", SettingType.String, "", secret = true, store = "ecosystem"),
        SettingSpec("seerr_user_override", SettingType.String, "", store = "ecosystem"),
        SettingSpec("dynamic_color_enabled", SettingType.Bool, "true", store = "ecosystem"),
        SettingSpec("phone_hotseat_packages", SettingType.String, "", store = "ecosystem"),
        SettingSpec("phone_home_packages", SettingType.String, "", store = "ecosystem"),
        SettingSpec("phone_themed_icons", SettingType.Bool, "false", store = "ecosystem"),
        SettingSpec("paired_tv_device_id", SettingType.String, "", store = "ecosystem"),
        SettingSpec("forward_phone_notifications", SettingType.Bool, "false", store = "ecosystem"),
        SettingSpec("forwarded_app_allowlist", SettingType.String, "", store = "ecosystem"),
        SettingSpec("phone_remote_haptics", SettingType.Bool, "true", store = "ecosystem"),
        SettingSpec("crossfade_s", SettingType.Int, "4", 0.0, 12.0, store = "ecosystem"),
        SettingSpec("dj_mix_enabled", SettingType.Bool, "false", store = "ecosystem"),
        SettingSpec("gapless_preload", SettingType.Bool, "true", store = "ecosystem"),
        SettingSpec("normalize_volume", SettingType.Bool, "true", store = "ecosystem"),
        SettingSpec("local_adb_host", SettingType.String, "127.0.0.1", store = "ecosystem"),
        SettingSpec("local_adb_port", SettingType.Int, "5555", 1.0, 65535.0, store = "ecosystem"),
        SettingSpec("local_adb_enabled", SettingType.Bool, "true", store = "ecosystem"),
        SettingSpec("auto_backup_enabled", SettingType.Bool, "true", store = "ecosystem"),
        SettingSpec("launcher_tile_hidden", SettingType.Bool, "false", store = "ecosystem"),
        SettingSpec("setup_completed", SettingType.Bool, "false", store = "ecosystem"),
        SettingSpec("form_factor_override", SettingType.Enum, "auto", enumValues = listOf("auto", "tv", "phone"), store = "ecosystem"),
        SettingSpec("app_language", SettingType.Enum, FaserfLocaleManager.MODE_SYSTEM, enumValues = FaserfLocaleManager.VALID_MODES, description = "UI language override (system, en, de)", store = "ecosystem"),
        SettingSpec("ai_assistant_provider", SettingType.Enum, "hermes", enumValues = listOf("hermes", "gemini"), store = "ecosystem"),
        SettingSpec("apps_only_mode", SettingType.Bool, "false", store = "ecosystem"),
        SettingSpec("omniroute_url", SettingType.String, "", store = "ecosystem"),
        SettingSpec("omniroute_api_key", SettingType.String, "", secret = true, store = "ecosystem"),
        SettingSpec("omniroute_model", SettingType.String, "auto/fast", description = "OmniRoute AI model for smart music & recommendations", store = "ecosystem"),
        SettingSpec("home_row_order", SettingType.String, TvHomeChannelsCodec.DEFAULT_LEGACY_ROW_ORDER, store = "ecosystem"),
        SettingSpec("hidden_home_rows", SettingType.String, "", store = "ecosystem"),
        SettingSpec("tv_home_channels_json", SettingType.String, "", description = "JSON array of Projectivy-style TV Home channels & custom app categories", store = "ecosystem"),
        SettingSpec("home_top_spacer_dp", SettingType.Int, "84", 48.0, 340.0, store = "ecosystem"),
        SettingSpec("custom_tv_input_names_enabled", SettingType.Bool, "false", description = "Display custom names for HDMI/TV inputs", store = "ecosystem"),
        SettingSpec("custom_tv_input_names_json", SettingType.String, "{}", description = "JSON map of input keys/IDs to custom labels", store = "ecosystem"),
        SettingSpec("jellyfin_client_package", SettingType.String, "", description = "Optional override Jellyfin client app package", store = "ecosystem"),
        SettingSpec("jellyfin_library_badge_mappings", SettingType.String, JellyfinLibraryBadgeMapper.DEFAULT_MAPPING_SPEC, description = "Custom Jellyfin library name to display badge mappings (Library=Badge per line)", store = "ecosystem"),
        SettingSpec("tv_media_tab_enabled", SettingType.Bool, "true", description = "Show Media tab in TV header bar (opt-out)", store = "ecosystem"),
        SettingSpec("tv_home_tab_enabled", SettingType.Bool, "true", description = "Show Home (Home Assistant) tab in TV header bar (opt-out)", store = "ecosystem"),
        SettingSpec("tv_hermes_tab_enabled", SettingType.Bool, "true", description = "Show Hermes tab in TV header bar (opt-out)", store = "ecosystem"),
        SettingSpec("tv_widgets_tab_enabled", SettingType.Bool, "true", description = "Show universal Widgets tab on TV (opt-out)", store = "ecosystem"),
        SettingSpec("wol_mac", SettingType.String, "", store = "ecosystem"),
        SettingSpec("media_hub_native_enabled", SettingType.Bool, "true", description = "Enable native Media Hub integration", store = "ecosystem"),
        SettingSpec("media_hub_tab_enabled", SettingType.Bool, "true", description = "Show Media Hub tab in launcher navigation", store = "ecosystem"),
        SettingSpec("media_hub_icon_enabled", SettingType.Bool, "true", description = "Show Media Hub launcher icon and virtual tile", store = "ecosystem"),
        SettingSpec("media_hub_mini_player_enabled", SettingType.Bool, "true", description = "Show persistent Media Hub mini player", store = "ecosystem"),
        SettingSpec("media_hub_screensaver_lyrics_enabled", SettingType.Bool, "true", description = "Show synced lyrics on screensaver", store = "ecosystem"),
        SettingSpec("media_hub_cover_ambilight_enabled", SettingType.Bool, "true", description = "Drive ambilight palette from album cover art", store = "ecosystem"),
        SettingSpec("media_hub_video_player_mode", SettingType.Enum, "auto", enumValues = FaserfRuntimeConfig.VALID_VIDEO_PLAYER_MODES, description = "Video playback engine preference", store = "ecosystem"),
        SettingSpec("omdb_api_key", SettingType.String, "", secret = true, description = "Optional OMDb API key for IMDb/Rotten Tomatoes badges", store = "ecosystem"),
        SettingSpec("mdblist_api_key", SettingType.String, "", secret = true, description = "Optional MDBList API key for IMDb/Rotten Tomatoes badges", store = "ecosystem"),
        SettingSpec("cinema_icon_enabled", SettingType.Bool, "true", description = "Show Cinema launcher icon and virtual tile", store = "ecosystem"),
        SettingSpec("video_icon_enabled", SettingType.Bool, "true", description = "Show Video launcher icon and virtual tile", store = "ecosystem"),
        SettingSpec("video_backend_preference", SettingType.String, "auto", description = "4-tier video backend override (auto, SMARTTUBE, MORPHE_YOUTUBE, REVANCED_YOUTUBE, OFFICIAL_YOUTUBE, or package)", store = "ecosystem"),
        SettingSpec("video_settings_json", SettingType.String, "{}", description = "Serialized VideoSettingsConfig JSON", store = "ecosystem"),
        SettingSpec("youtube_oauth_json", SettingType.String, "", secret = true, description = "Encrypted YouTube OAuth session JSON", store = "ecosystem"),
        SettingSpec("hide_managed_media_icons", SettingType.Bool, "true", description = "Hide raw YouTube/SmartTube/Spotify/YT Music icons when native Video/Music hubs are active", store = "ecosystem"),
        SettingSpec("dbf_base_url", SettingType.String, "", description = "Optional self-hosted DBF server URL", store = "ecosystem"),
        SettingSpec("dbf_favorite_stations", SettingType.String, "", description = "Comma-separated DBF favorite station names (optional :walkMinutes suffix)", store = "ecosystem"),
        SettingSpec("dbf_walk_time_minutes", SettingType.Int, "5", 1.0, 45.0, description = "Default walking time in minutes to transit station", store = "ecosystem"),
        SettingSpec("dbf_auto_location_enabled", SettingType.Bool, "true", description = "Auto-detect nearest DBF station via device location", store = "ecosystem"),
        SettingSpec("paperless_url", SettingType.String, "", description = "Paperless-ngx server URL", store = "ecosystem"),
        SettingSpec("paperless_token", SettingType.String, "", secret = true, description = "Paperless-ngx API token", store = "ecosystem"),
        SettingSpec("shielddns_url", SettingType.String, "", description = "ShieldDNS server URL", store = "ecosystem"),
        SettingSpec("shielddns_token", SettingType.String, "", secret = true, description = "ShieldDNS API token", store = "ecosystem"),
        SettingSpec("shielddns_dot_host", SettingType.String, "", description = "ShieldDNS DNS-over-TLS hostname", store = "ecosystem"),
        SettingSpec("aegisbot_url", SettingType.String, "", description = "AegisBot server URL", store = "ecosystem"),
        SettingSpec("aegisbot_token", SettingType.String, "", secret = true, description = "AegisBot API token", store = "ecosystem"),
        SettingSpec("tailscale_api_url", SettingType.String, "", description = "Optional Tailscale or Headscale API URL", store = "ecosystem"),
        SettingSpec("tailscale_api_key", SettingType.String, "", secret = true, description = "Optional Tailscale or Headscale API key", store = "ecosystem"),
        SettingSpec("pixel_ai_prefer_local", SettingType.Bool, "true", description = "Prefer on-device Pixel AI (AICore/Nano) before cloud fallback", store = "ecosystem"),
        SettingSpec("agy_plugin_enabled", SettingType.Bool, "false", description = "Enable opt-in official Antigravity Agents control center", store = "ecosystem"),
        SettingSpec("agy_skin_mascot_enabled", SettingType.Bool, "true", description = "Show Zero-G skin & mascot inside Antigravity Agents view", store = "ecosystem"),
        SettingSpec("agy_onboarding_tips_enabled", SettingType.Bool, "true", description = "Show progressive first-time tips inside Agents view", store = "ecosystem"),
        SettingSpec("agy_global_companion_enabled", SettingType.Bool, "false", description = "Enable opt-in global Zero-G Tamagotchi companion", store = "ecosystem"),
        SettingSpec("agy_companion_ai_quips_enabled", SettingType.Bool, "true", description = "Allow short AI quips when interacting with the companion", store = "ecosystem"),
        SettingSpec("agy_proactive_alerts_enabled", SettingType.Bool, "true", description = "Show proactive agent alerts (auto-muted during Cinema/Video)", store = "ecosystem"),
        SettingSpec("agy_local_android_node_enabled", SettingType.Bool, "true", description = "Enable local Android 17 AVF node control & onboarding", store = "ecosystem"),
        SettingSpec("omniroute_fallback_enabled", SettingType.Bool, "false", description = "Allow OmniRoute cloud fallback when local AI is unavailable", store = "ecosystem"),
        SettingSpec("streaming_hub_enabled", SettingType.Bool, "true", description = "Enable unified Streaming Hub plugin", store = "ecosystem"),
        SettingSpec("messaging_hub_enabled", SettingType.Bool, "true", description = "Enable unified Messaging Hub plugin", store = "ecosystem"),
        SettingSpec("messaging_tv_privacy_mode", SettingType.Bool, "true", description = "Blur message previews on TV until explicitly revealed", store = "ecosystem"),
        SettingSpec("app_store_enabled", SettingType.Bool, "true", description = "Enable unified native Store Hub", store = "ecosystem"),
        SettingSpec("app_store_gplay_api_enabled", SettingType.Bool, "false", description = "Enable gplayapi backend in fullFleet builds", store = "ecosystem"),
        SettingSpec("google_home_enabled", SettingType.Bool, "true", description = "Enable Google Home & Home Assistant unified hub", store = "ecosystem"),
        SettingSpec("google_home_gemini_voice_enabled", SettingType.Bool, "true", description = "Enable Gemini for Home voice and natural-language control", store = "ecosystem"),
        SettingSpec("google_home_source_mode", SettingType.String, "merged", description = "Smart home source filter: merged, google_home, or home_assistant", store = "ecosystem"),
        SettingSpec("plugin_auto_sync_enabled", SettingType.Bool, "true", description = "Keep plugins and audio extensions synced via Launcher Login", store = "ecosystem"),
        SettingSpec("virtual_android_enabled", SettingType.Bool, "false", description = "Enable opt-in Virtual Android remote smartphone integration", store = "ecosystem"),
        SettingSpec("virtual_android_url", SettingType.String, "", description = "Virtual Android PWA base URL (e.g. https://your-android.example.com)", store = "ecosystem"),
        SettingSpec("virtual_android_api_token", SettingType.String, "", secret = true, description = "Bearer token for Virtual Android /api/v1/* endpoints", store = "ecosystem"),
        SettingSpec("virtual_android_notifications_enabled", SettingType.Bool, "false", description = "Mirror allowlisted Virtual Android notifications natively", store = "ecosystem"),
        SettingSpec("virtual_android_notification_allowlist", SettingType.String, "", description = "Comma-separated package names allowed for notification mirroring", store = "ecosystem"),
        SettingSpec("virtual_android_poll_interval_seconds", SettingType.Int, "30", 15.0, 600.0, description = "Background poll interval in seconds for Virtual Android notifications", store = "ecosystem"),
        SettingSpec("virtual_android_mail_hub_badge_enabled", SettingType.Bool, "true", description = "Show Home Assistant mail_hub keepalive & unread badge", store = "ecosystem"),
    ) + ModularMediaNavConfig.SPECS + RecommendationConfig.SPECS + DynamicWallpaperConfig.SPECS + LauncherSoundscapeConfig.SPECS

    private val byKey: Map<String, SettingSpec> = SPECS.associateBy { it.key }
    fun specFor(key: String): SettingSpec? = byKey[key]

    fun getValue(c: FaserfRuntimeConfig, key: String): Any? = when (key) {
        "device_id" -> c.deviceId
        "device_name" -> c.deviceName
        "topic_prefix" -> c.topicPrefix
        "discovery_prefix" -> c.discoveryPrefix
        "active_preset" -> c.activePreset
        "hide_unavailable_features" -> c.hideUnavailableFeatures
        "server_entity_mappings_json" -> c.serverEntityMappingsJson
        "mqtt_host" -> c.mqttHost
        "mqtt_port" -> c.mqttPort
        "mqtt_username" -> c.mqttUsername
        "mqtt_password" -> c.mqttPassword
        "mqtt_tls" -> c.mqttTls
        "ha_url" -> c.haUrl
        "ha_public_url" -> c.haPublicUrl
        "ha_token" -> c.haToken
        "ha_dashboard_path" -> c.haDashboardPath
        "ha_screensaver_path" -> c.haScreensaverPath
        "use_ha_webview_dream" -> c.useHaWebViewDream
        "spatial_depth_mode" -> c.spatialDepthMode
        "show_notifications" -> c.screensaverShowNotifications
        "show_ai_briefing" -> c.screensaverShowAiBriefing
        "show_appliances" -> c.screensaverShowAppliances
        "show_transit" -> c.screensaverShowTransit
        "show_calendar" -> c.screensaverShowCalendar
        "show_news" -> c.screensaverShowNews
        "show_media_picks" -> c.screensaverShowMediaPicks
        "show_fleet_pill" -> c.screensaverShowFleetPill
        "living_room_chat_privacy" -> c.livingRoomChatPrivacy
        "media_hub_url" -> c.mediaHubUrl
        "media_hub_public_url" -> c.mediaHubPublicUrl
        "media_hub_token" -> c.mediaHubToken
        "hermes_url" -> c.hermesUrl
        "hermes_token" -> c.hermesToken
        "hermes_hub_url" -> c.hermesHubUrl
        "hermes_hub_enabled" -> c.hermesHubEnabled
        "idle_fade_seconds" -> c.idleFadeSeconds
        "jellyfin_url" -> c.jellyfinUrl
        "jellyfin_api_key" -> c.jellyfinApiKey
        "seerr_url" -> c.seerrUrl
        "seerr_api_key" -> c.seerrApiKey
        "seerr_user_override" -> c.seerrUserOverride
        "dynamic_color_enabled" -> c.dynamicColorEnabled
        "phone_hotseat_packages" -> c.phoneHotseatPackages
        "phone_home_packages" -> c.phoneHomePackages
        "phone_themed_icons" -> c.phoneThemedIcons
        "paired_tv_device_id" -> c.pairedTvDeviceId
        "forward_phone_notifications" -> c.forwardPhoneNotificationsToTv
        "forwarded_app_allowlist" -> c.forwardedAppAllowlist
        "phone_remote_haptics" -> c.phoneRemoteHaptics
        "crossfade_s" -> c.crossfadeSeconds
        "dj_mix_enabled" -> c.djMixEnabled
        "gapless_preload" -> c.gaplessPreload
        "normalize_volume" -> c.normalizeVolume
        "local_adb_host" -> c.localAdbHost
        "local_adb_port" -> c.localAdbPort
        "local_adb_enabled" -> c.localAdbEnabled
        "auto_backup_enabled" -> c.autoBackupEnabled
        "launcher_tile_hidden" -> c.launcherTileHidden
        "setup_completed" -> c.setupCompleted
        "form_factor_override" -> c.formFactorOverride
        "app_language" -> c.appLanguage
        "ai_assistant_provider" -> c.aiAssistantProvider
        "apps_only_mode" -> c.appsOnlyMode
        "omniroute_url" -> c.omniRouteUrl
        "omniroute_api_key" -> c.omniRouteApiKey
        "omniroute_model" -> c.omniRouteModel
        "home_row_order" -> c.homeRowOrder
        "hidden_home_rows" -> c.hiddenHomeRows
        "tv_home_channels_json" -> c.tvHomeChannelsJson
        "home_top_spacer_dp" -> c.homeTopSpacerDp
        "custom_tv_input_names_enabled" -> c.customTvInputNamesEnabled
        "custom_tv_input_names_json" -> c.customTvInputNamesJson
        "jellyfin_client_package" -> c.jellyfinClientPackage
        "jellyfin_library_badge_mappings" -> c.jellyfinLibraryBadgeMappings
        "tv_widgets_tab_enabled" -> c.tvWidgetsTabEnabled
        "wol_mac" -> c.wolMac
        "media_hub_native_enabled" -> c.mediaHubNativeEnabled
        "media_hub_tab_enabled" -> c.mediaHubTabEnabled
        "media_hub_icon_enabled" -> c.mediaHubIconEnabled
        "media_hub_mini_player_enabled" -> c.mediaHubMiniPlayerEnabled
        "media_hub_screensaver_lyrics_enabled" -> c.mediaHubScreensaverLyricsEnabled
        "media_hub_cover_ambilight_enabled" -> c.mediaHubCoverAmbilightEnabled
        "media_hub_video_player_mode" -> c.mediaHubVideoPlayerMode
        "omdb_api_key" -> c.omdbApiKey
        "mdblist_api_key" -> c.mdblistApiKey
        "cinema_icon_enabled" -> c.cinemaIconEnabled
        "video_icon_enabled" -> c.videoIconEnabled
        "shorts_icon_enabled" -> c.shortsIconEnabled
        "video_backend_preference" -> c.videoBackendPreference
        "video_settings_json" -> c.videoSettingsJson
        "shorts_settings_json" -> c.shortsSettingsJson
        "youtube_oauth_json" -> c.youtubeOAuthJson
        "hide_managed_media_icons" -> c.hideManagedMediaIcons
        "dbf_base_url" -> c.dbfBaseUrl
        "dbf_favorite_stations" -> c.dbfFavoriteStations
        "dbf_walk_time_minutes" -> c.dbfWalkTimeMinutes
        "dbf_auto_location_enabled" -> c.dbfAutoLocationEnabled
        "paperless_url" -> c.paperlessUrl
        "paperless_token" -> c.paperlessToken
        "shielddns_url" -> c.shieldDnsUrl
        "shielddns_token" -> c.shieldDnsToken
        "shielddns_dot_host" -> c.shieldDnsDotHost
        "aegisbot_url" -> c.aegisBotUrl
        "aegisbot_token" -> c.aegisBotToken
        "tailscale_api_url" -> c.tailscaleApiUrl
        "tailscale_api_key" -> c.tailscaleApiKey
        "pixel_ai_prefer_local" -> c.pixelAiPreferLocal
        "omniroute_fallback_enabled" -> c.omniRouteFallbackEnabled
        "agy_plugin_enabled" -> c.agyPluginEnabled
        "agy_skin_mascot_enabled" -> c.agySkinMascotEnabled
        "agy_onboarding_tips_enabled" -> c.agyOnboardingTipsEnabled
        "agy_global_companion_enabled" -> c.agyGlobalCompanionEnabled
        "agy_companion_ai_quips_enabled" -> c.agyCompanionAiQuipsEnabled
        "agy_proactive_alerts_enabled" -> c.agyProactiveAlertsEnabled
        "agy_local_android_node_enabled" -> c.agyLocalAndroidNodeEnabled
        "streaming_hub_enabled" -> c.streamingHubEnabled
        "messaging_hub_enabled" -> c.messagingHubEnabled
        "messaging_tv_privacy_mode" -> c.messagingTvPrivacyMode
        "app_store_enabled" -> c.appStoreEnabled
        "app_store_gplay_api_enabled" -> c.appStoreGplayApiEnabled
        "google_home_enabled" -> c.googleHomeEnabled
        "google_home_gemini_voice_enabled" -> c.googleHomeGeminiVoiceEnabled
        "google_home_source_mode" -> c.googleHomeSourceMode
        "plugin_auto_sync_enabled" -> c.pluginAutoSyncEnabled
        "virtual_android_enabled" -> c.virtualAndroidEnabled
        "virtual_android_url" -> c.virtualAndroidUrl
        "virtual_android_api_token" -> c.virtualAndroidApiToken
        "virtual_android_notifications_enabled" -> c.virtualAndroidNotificationsEnabled
        "virtual_android_notification_allowlist" -> c.virtualAndroidNotificationAllowlist
        "virtual_android_poll_interval_seconds" -> c.virtualAndroidPollIntervalSeconds
        "virtual_android_mail_hub_badge_enabled" -> c.virtualAndroidMailHubBadgeEnabled
        else -> ModularMediaNavConfig.getValue(c.modularNav, key)
            ?: RecommendationConfig.getValue(c.recommendation, key)
            ?: DynamicWallpaperConfig.getValue(c.dynamicWallpaper, key)
            ?: LauncherSoundscapeConfig.getValue(c, key)
    }

    fun getRedacted(c: FaserfRuntimeConfig, key: String): Any? {
        val spec = specFor(key) ?: return null
        val value = getValue(c, key)
        return if (spec.secret && value?.toString()?.isNotBlank() == true) "[REDACTED]" else value
    }

    fun toPatchJson(spec: SettingSpec, parsed: ParsedSettingValue): JSONObject = JSONObject().apply {
        when (parsed) {
            is ParsedSettingValue.BoolVal -> put(spec.key, parsed.value)
            is ParsedSettingValue.IntVal -> put(spec.key, parsed.value)
            is ParsedSettingValue.FloatVal -> put(spec.key, parsed.value.toDouble())
            is ParsedSettingValue.StringVal -> put(spec.key, parsed.value)
        }
    }

    fun listSpecsWithValues(c: FaserfRuntimeConfig): JSONArray = JSONArray().apply {
        for (spec in SPECS) put(spec.toJson(getValue(c, spec.key)))
    }
}
