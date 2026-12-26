// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

class EcosystemConfigStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = EcosystemConfigBootstrap.getOrCreateEncryptedPrefs(appContext)
    private val _state = MutableStateFlow(load().also { EcosystemConfigBootstrap.persistFast(appContext, it) })
    val state: StateFlow<FaserfRuntimeConfig> = _state.asStateFlow()

    val current: FaserfRuntimeConfig get() = _state.value

    companion object {
        fun get(context: Context): EcosystemConfigStore = EcosystemConfigBootstrap.getOrCreateStore(context)
        fun readFastBootstrap(context: Context): EcosystemFastBootstrap = EcosystemConfigBootstrap.readFast(context)
    }

    private fun defaultDeviceId(): String {
        val raw = runCatching {
            Settings.Secure.getString(appContext.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty()
        val safe = raw.replace(Regex("[^a-zA-Z0-9_-]"), "").take(16)
        val prefix = if (DeviceModeHelper.isTvHardware(appContext)) "tv" else "phone"
        return if (safe.isNotBlank()) "${prefix}_$safe" else "${prefix}_launcher"
    }

    private fun defaultDeviceName(): String {
        if (DeviceModeHelper.isTvHardware(appContext)) return "Android TV"
        val model = Build.MODEL?.trim().orEmpty()
        return model.ifBlank { "Android Phone" }
    }

    private fun resolveMigratedIdleFadeSeconds(): Int {
        val raw = prefs.getInt("idle_fade_seconds", 60)
        if (!prefs.getBoolean("idle_fade_v2_migrated", false)) {
            val migrated = if (raw == 12) 60 else raw.coerceIn(0, 300)
            prefs.edit()
                .putInt("idle_fade_seconds", migrated)
                .putBoolean("idle_fade_v2_migrated", true)
                .apply()
            return migrated
        }
        return raw.coerceIn(0, 300)
    }

    private fun load(): FaserfRuntimeConfig = FaserfRuntimeConfig(
        deviceId = prefs.getString("device_id", null)?.takeIf { it.isNotBlank() } ?: defaultDeviceId(),
        deviceName = prefs.getString("device_name", null)?.takeIf { it.isNotBlank() } ?: defaultDeviceName(),
        topicPrefix = prefs.getString("topic_prefix", "smarthome") ?: "smarthome",
        discoveryPrefix = prefs.getString("discovery_prefix", "homeassistant") ?: "homeassistant",
        activePreset = LauncherPreset.fromId(prefs.getString("active_preset", LauncherPreset.DEFAULT.id)).id,
        hideUnavailableFeatures = prefs.getBoolean("hide_unavailable_features", false),
        localOverrideKeysJson = prefs.getString("local_override_keys_json", "[]").orEmpty().ifBlank { "[]" },
        lastServerBootstrapSyncAt = prefs.getLong("last_server_bootstrap_sync_at", 0L),
        serverEntityMappingsJson = prefs.getString("server_entity_mappings_json", "{}").orEmpty().ifBlank { "{}" },
        mqttHost = prefs.getString("mqtt_host", "") ?: "",
        mqttPort = prefs.getInt("mqtt_port", 1883),
        mqttUsername = prefs.getString("mqtt_username", "") ?: "",
        mqttPassword = prefs.getString("mqtt_password", "") ?: "",
        mqttTls = prefs.getBoolean("mqtt_tls", false),
        haUrl = prefs.getString("ha_url", "") ?: "",
        haPublicUrl = prefs.getString("ha_public_url", "") ?: "",
        haToken = prefs.getString("ha_token", "") ?: "",
        haDashboardPath = prefs.getString("ha_dashboard_path", "") ?: "",
        haScreensaverPath = prefs.getString("ha_screensaver_path", "") ?: "",
        useHaWebViewDream = prefs.getBoolean("use_ha_webview_dream", true),
        spatialDepthMode = de.faserf.tokens.SpatialDepthMode.fromWire(prefs.getString("spatial_depth_mode", "subtle")).wireValue,
        screensaverShowNotifications = prefs.getBoolean("show_notifications", true),
        screensaverShowAiBriefing = prefs.getBoolean("show_ai_briefing", true),
        screensaverShowAppliances = prefs.getBoolean("show_appliances", true),
        screensaverShowTransit = prefs.getBoolean("show_transit", true),
        screensaverShowCalendar = prefs.getBoolean("show_calendar", true),
        screensaverShowNews = prefs.getBoolean("show_news", true),
        screensaverShowMediaPicks = prefs.getBoolean("show_media_picks", true),
        screensaverShowFleetPill = prefs.getBoolean("show_fleet_pill", true),
        livingRoomChatPrivacy = prefs.getBoolean("living_room_chat_privacy", true),
        mediaHubUrl = prefs.getString("media_hub_url", "") ?: "",
        mediaHubPublicUrl = prefs.getString("media_hub_public_url", "") ?: "",
        mediaHubToken = prefs.getString("media_hub_token", "") ?: "",
        hermesUrl = prefs.getString("hermes_url", "") ?: "",
        hermesToken = prefs.getString("hermes_token", "") ?: "",
        hermesHubUrl = prefs.getString("hermes_hub_url", "") ?: "",
        hermesHubEnabled = prefs.getBoolean("hermes_hub_enabled", false),
        idleFadeSeconds = resolveMigratedIdleFadeSeconds(),
        jellyfinUrl = prefs.getString("jellyfin_url", "") ?: "",
        jellyfinApiKey = prefs.getString("jellyfin_api_key", "") ?: "",
        seerrUrl = prefs.getString("seerr_url", "") ?: "",
        seerrApiKey = prefs.getString("seerr_api_key", "") ?: "",
        seerrUserOverride = prefs.getString("seerr_user_override", "") ?: "",
        dynamicColorEnabled = prefs.getBoolean("dynamic_color_enabled", true),
        phoneHotseatPackages = prefs.getString("phone_hotseat_packages", "").orEmpty(),
        phoneHomePackages = prefs.getString("phone_home_packages", "").orEmpty(),
        phoneThemedIcons = prefs.getBoolean("phone_themed_icons", false),
        pairedTvDeviceId = prefs.getString("paired_tv_device_id", "") ?: "",
        forwardPhoneNotificationsToTv = prefs.getBoolean("forward_phone_notifications", false),
        forwardedAppAllowlist = prefs.getString("forwarded_app_allowlist", "") ?: "",
        phoneRemoteHaptics = prefs.getBoolean("phone_remote_haptics", true),
        smartTubePackage = prefs.getString("smarttube_pkg", "com.teamsmarttube.videomanager.tv") ?: "com.teamsmarttube.videomanager.tv",
        launcherRepo = prefs.getString("launcher_repo", "FaserF/smarthome-launcher") ?: "FaserF/smarthome-launcher",
        crossfadeSeconds = prefs.getInt("crossfade_s", 4).coerceIn(0, 12),
        djMixEnabled = prefs.getBoolean("dj_mix_enabled", false),
        gaplessPreload = prefs.getBoolean("gapless_preload", true),
        normalizeVolume = prefs.getBoolean("normalize_volume", true),
        localAdbHost = prefs.getString("local_adb_host", "127.0.0.1") ?: "127.0.0.1",
        localAdbPort = prefs.getInt("local_adb_port", 5555),
        localAdbEnabled = prefs.getBoolean("local_adb_enabled", true),
        autoBackupEnabled = prefs.getBoolean("auto_backup_enabled", true),
        launcherTileHidden = prefs.getBoolean("launcher_tile_hidden", false),
        setupCompleted = prefs.getBoolean("setup_completed", false),
        formFactorOverride = prefs.getString("form_factor_override", "auto").orEmpty().ifBlank { "auto" },
        appLanguage = FaserfLocaleManager.normalizeMode(prefs.getString("app_language", FaserfLocaleManager.MODE_SYSTEM)),
        aiAssistantProvider = prefs.getString("ai_assistant_provider", "hermes").orEmpty().ifBlank { "hermes" },
        appsOnlyMode = prefs.getBoolean("apps_only_mode", false),
        omniRouteUrl = prefs.getString("omniroute_url", "").orEmpty(),
        omniRouteApiKey = prefs.getString("omniroute_api_key", "").orEmpty(),
        omniRouteModel = prefs.getString("omniroute_model", "auto/fast").orEmpty().trim().ifBlank { "auto/fast" },
        homeRowOrder = prefs.getString("home_row_order", TvHomeChannelsCodec.DEFAULT_LEGACY_ROW_ORDER).orEmpty().ifBlank { TvHomeChannelsCodec.DEFAULT_LEGACY_ROW_ORDER },
        hiddenHomeRows = prefs.getString("hidden_home_rows", "").orEmpty(),
        tvHomeChannelsJson = prefs.getString("tv_home_channels_json", "").orEmpty(),
        homeTopSpacerDp = prefs.getInt("home_top_spacer_dp", 84).coerceIn(48, 340),
        customTvInputNamesEnabled = prefs.getBoolean("custom_tv_input_names_enabled", false),
        customTvInputNamesJson = prefs.getString("custom_tv_input_names_json", "{}").orEmpty().ifBlank { "{}" },
        jellyfinClientPackage = prefs.getString("jellyfin_client_package", "").orEmpty(),
        jellyfinLibraryBadgeMappings = prefs.getString("jellyfin_library_badge_mappings", JellyfinLibraryBadgeMapper.DEFAULT_MAPPING_SPEC) ?: JellyfinLibraryBadgeMapper.DEFAULT_MAPPING_SPEC,
        tvMediaTabEnabled = prefs.getBoolean("tv_media_tab_enabled", true),
        tvHomeTabEnabled = prefs.getBoolean("tv_home_tab_enabled", true),
        tvHermesTabEnabled = prefs.getBoolean("tv_hermes_tab_enabled", false),
        tvWidgetsTabEnabled = prefs.getBoolean("tv_widgets_tab_enabled", true),
        wolMac = prefs.getString("wol_mac", "") ?: "",
        mediaHubNativeEnabled = prefs.getBoolean("media_hub_native_enabled", true),
        mediaHubTabEnabled = prefs.getBoolean("media_hub_tab_enabled", true),
        mediaHubIconEnabled = prefs.getBoolean("media_hub_icon_enabled", true),
        mediaHubMiniPlayerEnabled = prefs.getBoolean("media_hub_mini_player_enabled", true),
        mediaHubScreensaverLyricsEnabled = prefs.getBoolean("media_hub_screensaver_lyrics_enabled", true),
        mediaHubCoverAmbilightEnabled = prefs.getBoolean("media_hub_cover_ambilight_enabled", true),
        mediaHubVideoPlayerMode = FaserfRuntimeConfig.normalizeVideoPlayerMode(
            prefs.getString("media_hub_video_player_mode", "auto").orEmpty(),
        ),
        hermesIconEnabled = prefs.getBoolean("hermes_icon_enabled", false),
        oledBlackoutEnabled = prefs.getBoolean("oled_blackout_enabled", false),
        audioTransitionStyle = prefs.getString("audio_transition_style", "SMART").orEmpty().ifBlank { "SMART" },
        eqPresetName = prefs.getString("eq_preset_name", "Flat").orEmpty().ifBlank { "Flat" },
        sponsorBlockEnabled = prefs.getBoolean("sponsorblock_enabled", true),
        playbackSpeed = prefs.getFloat("playback_speed", 1.0f).coerceIn(0.5f, 2.0f),
        playbackPitch = prefs.getFloat("playback_pitch", 1.0f).coerceIn(0.5f, 2.0f),
        skipSilence = prefs.getBoolean("skip_silence", false),
        shuffleEnabled = prefs.getBoolean("shuffle_enabled", false),
        repeatMode = prefs.getString("repeat_mode", "off").orEmpty().ifBlank { "off" },
        playbackOutputMode = prefs.getString("playback_output_mode", "local").orEmpty().ifBlank { "local" },
        omdbApiKey = prefs.getString("omdb_api_key", "").orEmpty(),
        mdblistApiKey = prefs.getString("mdblist_api_key", "").orEmpty(),
        cinemaIconEnabled = prefs.getBoolean("cinema_icon_enabled", true),
        videoIconEnabled = prefs.getBoolean("video_icon_enabled", true),
        shortsIconEnabled = prefs.getBoolean("shorts_icon_enabled", false),
        tvStandaloneVirtualAppsEnabled = prefs.getBoolean("tv_standalone_virtual_apps_enabled", true),
        videoBackendPreference = prefs.getString("video_backend_preference", "auto").orEmpty().ifBlank { "auto" },
        videoSettingsJson = prefs.getString("video_settings_json", "{}").orEmpty().ifBlank { "{}" },
        shortsSettingsJson = prefs.getString("shorts_settings_json", "{}").orEmpty().ifBlank { "{}" },
        youtubeOAuthJson = prefs.getString("youtube_oauth_json", "").orEmpty(),
        hideManagedMediaIcons = prefs.getBoolean("hide_managed_media_icons", true),
        morphePortalUrl = prefs.getString("morphe_portal_url", "").orEmpty(),
        morphePortalToken = prefs.getString("morphe_portal_token", "").orEmpty(),
        updateChannel = prefs.getString("update_channel", "stable").orEmpty().ifBlank { "stable" },
        updatePolicy = prefs.getString("update_policy", "download").orEmpty().ifBlank { "download" },
        updateWifiOnly = prefs.getBoolean("update_wifi_only", true),
        updateShizukuEnabled = prefs.getBoolean("update_shizuku_enabled", false),
        updateRootEnabled = prefs.getBoolean("update_root_enabled", false),
        updateIncludeHaFleet = prefs.getBoolean("update_include_ha_fleet", true),
        updateShowAllHaUpToDate = prefs.getBoolean("update_show_all_ha_up_to_date", false),
        customUpdateSourcesJson = prefs.getString("custom_update_sources_json", "").orEmpty(),
        dbfBaseUrl = prefs.getString("dbf_base_url", "").orEmpty(),
        dbfFavoriteStations = prefs.getString("dbf_favorite_stations", "").orEmpty(),
        dbfWalkTimeMinutes = prefs.getInt("dbf_walk_time_minutes", 5).coerceIn(1, 45),
        dbfAutoLocationEnabled = prefs.getBoolean("dbf_auto_location_enabled", true),
        paperlessUrl = prefs.getString("paperless_url", "").orEmpty(),
        paperlessToken = prefs.getString("paperless_token", "").orEmpty(),
        shieldDnsUrl = prefs.getString("shielddns_url", "").orEmpty(),
        shieldDnsToken = prefs.getString("shielddns_token", "").orEmpty(),
        shieldDnsDotHost = prefs.getString("shielddns_dot_host", "").orEmpty(),
        aegisBotUrl = prefs.getString("aegisbot_url", "").orEmpty(),
        aegisBotToken = prefs.getString("aegisbot_token", "").orEmpty(),
        tailscaleApiUrl = prefs.getString("tailscale_api_url", "").orEmpty(),
        tailscaleApiKey = prefs.getString("tailscale_api_key", "").orEmpty(),
        pixelAiPreferLocal = prefs.getBoolean("pixel_ai_prefer_local", true),
        omniRouteFallbackEnabled = prefs.getBoolean("omniroute_fallback_enabled", false),
        agyPluginEnabled = prefs.getBoolean("agy_plugin_enabled", false),
        agySkinMascotEnabled = prefs.getBoolean("agy_skin_mascot_enabled", true),
        agyOnboardingTipsEnabled = prefs.getBoolean("agy_onboarding_tips_enabled", true),
        agyGlobalCompanionEnabled = prefs.getBoolean("agy_global_companion_enabled", false),
        agyCompanionAiQuipsEnabled = prefs.getBoolean("agy_companion_ai_quips_enabled", true),
        agyProactiveAlertsEnabled = prefs.getBoolean("agy_proactive_alerts_enabled", true),
        agyLocalAndroidNodeEnabled = prefs.getBoolean("agy_local_android_node_enabled", true),
        streamingHubEnabled = prefs.getBoolean("streaming_hub_enabled", true),
        messagingHubEnabled = prefs.getBoolean("messaging_hub_enabled", false),
        messagingTvPrivacyMode = prefs.getBoolean("messaging_tv_privacy_mode", true),
        appStoreEnabled = prefs.getBoolean("app_store_enabled", true),
        appStoreGplayApiEnabled = prefs.getBoolean("app_store_gplay_api_enabled", false),
        googleHomeEnabled = prefs.getBoolean("google_home_enabled", true),
        googleHomeGeminiVoiceEnabled = prefs.getBoolean("google_home_gemini_voice_enabled", true),
        googleHomeSourceMode = prefs.getString("google_home_source_mode", "merged").orEmpty().ifBlank { "merged" },
        pluginAutoSyncEnabled = prefs.getBoolean("plugin_auto_sync_enabled", true),
        virtualAndroidEnabled = prefs.getBoolean("virtual_android_enabled", false),
        virtualAndroidUrl = prefs.getString("virtual_android_url", "").orEmpty(),
        virtualAndroidApiToken = prefs.getString("virtual_android_api_token", "").orEmpty(),
        virtualAndroidNotificationsEnabled = prefs.getBoolean("virtual_android_notifications_enabled", false),
        virtualAndroidNotificationAllowlist = prefs.getString("virtual_android_notification_allowlist", "").orEmpty(),
        virtualAndroidPollIntervalSeconds = prefs.getInt("virtual_android_poll_interval_seconds", 30).coerceIn(15, 600),
        virtualAndroidMailHubBadgeEnabled = prefs.getBoolean("virtual_android_mail_hub_badge_enabled", true),
        launcherSoundscapesEnabled = LauncherSoundscapeConfig.loadEnabled(prefs),
        launcherSoundscapeProfile = LauncherSoundscapeConfig.loadProfile(prefs),
        launcherSoundscapeVolumePct = LauncherSoundscapeConfig.loadVolumePct(prefs),
        recommendation = RecommendationConfig.load(prefs),
        alwaysOnFleetBridge = prefs.getBoolean("always_on_fleet_bridge", false),
        modularNav = ModularMediaNavConfig.load(prefs),
        dynamicWallpaper = DynamicWallpaperConfig.load(prefs),
    )

    fun update(transform: (FaserfRuntimeConfig) -> FaserfRuntimeConfig) {
        val prev = _state.value
        val next = transform(prev)
        if (next == prev) return
        prefs.edit()
            .putString("device_id", next.deviceId)
            .putString("device_name", next.deviceName)
            .putString("topic_prefix", next.topicPrefix)
            .putString("discovery_prefix", next.discoveryPrefix)
            .putString("active_preset", next.activePreset)
            .putBoolean("hide_unavailable_features", next.hideUnavailableFeatures)
            .putString("local_override_keys_json", next.localOverrideKeysJson.ifBlank { "[]" })
            .putLong("last_server_bootstrap_sync_at", next.lastServerBootstrapSyncAt)
            .putString("server_entity_mappings_json", next.serverEntityMappingsJson.ifBlank { "{}" })
            .putString("mqtt_host", next.mqttHost)
            .putInt("mqtt_port", next.mqttPort)
            .putString("mqtt_username", next.mqttUsername)
            .putString("mqtt_password", next.mqttPassword)
            .putBoolean("mqtt_tls", next.mqttTls)
            .putString("ha_url", next.haUrl.trimEnd('/'))
            .putString("ha_public_url", next.haPublicUrl.trimEnd('/'))
            .putString("ha_token", next.haToken)
            .putString("ha_dashboard_path", next.haDashboardPath)
            .putString("ha_screensaver_path", next.haScreensaverPath)
            .putBoolean("use_ha_webview_dream", next.useHaWebViewDream)
            .putString("spatial_depth_mode", de.faserf.tokens.SpatialDepthMode.fromWire(next.spatialDepthMode).wireValue)
            .putBoolean("show_notifications", next.screensaverShowNotifications)
            .putBoolean("show_ai_briefing", next.screensaverShowAiBriefing)
            .putBoolean("show_appliances", next.screensaverShowAppliances)
            .putBoolean("show_transit", next.screensaverShowTransit)
            .putBoolean("show_calendar", next.screensaverShowCalendar)
            .putBoolean("show_news", next.screensaverShowNews)
            .putBoolean("show_media_picks", next.screensaverShowMediaPicks)
            .putBoolean("show_fleet_pill", next.screensaverShowFleetPill)
            .putBoolean("living_room_chat_privacy", next.livingRoomChatPrivacy)
            .putString("media_hub_url", next.mediaHubUrl.trimEnd('/'))
            .putString("media_hub_public_url", next.mediaHubPublicUrl.trimEnd('/'))
            .putString("media_hub_token", next.mediaHubToken)
            .putString("hermes_url", next.hermesUrl.trimEnd('/'))
            .putString("hermes_token", next.hermesToken)
            .putString("hermes_hub_url", next.hermesHubUrl.trimEnd('/'))
            .putBoolean("hermes_hub_enabled", next.hermesHubEnabled)
            .putInt("idle_fade_seconds", next.idleFadeSeconds.coerceIn(0, 300))
            .putString("jellyfin_url", next.jellyfinUrl.trimEnd('/'))
            .putString("jellyfin_api_key", next.jellyfinApiKey)
            .putString("seerr_url", next.seerrUrl.trimEnd('/'))
            .putString("seerr_api_key", next.seerrApiKey)
            .putString("seerr_user_override", next.seerrUserOverride)
            .putBoolean("dynamic_color_enabled", next.dynamicColorEnabled)
            .putString("phone_hotseat_packages", next.phoneHotseatPackages)
            .putString("phone_home_packages", next.phoneHomePackages)
            .putBoolean("phone_themed_icons", next.phoneThemedIcons)
            .putString("paired_tv_device_id", next.pairedTvDeviceId)
            .putBoolean("forward_phone_notifications", next.forwardPhoneNotificationsToTv)
            .putString("forwarded_app_allowlist", next.forwardedAppAllowlist)
            .putBoolean("phone_remote_haptics", next.phoneRemoteHaptics)
            .putString("smarttube_pkg", next.smartTubePackage)
            .putString("launcher_repo", next.launcherRepo)
            .putInt("crossfade_s", next.crossfadeSeconds.coerceIn(0, 12))
            .putBoolean("dj_mix_enabled", next.djMixEnabled)
            .putBoolean("gapless_preload", next.gaplessPreload)
            .putBoolean("normalize_volume", next.normalizeVolume)
            .putString("local_adb_host", next.localAdbHost)
            .putInt("local_adb_port", next.localAdbPort)
            .putBoolean("local_adb_enabled", next.localAdbEnabled)
            .putBoolean("auto_backup_enabled", next.autoBackupEnabled)
            .putBoolean("launcher_tile_hidden", next.launcherTileHidden)
            .putBoolean("setup_completed", next.setupCompleted)
            .putString("form_factor_override", next.formFactorOverride)
            .putString("app_language", FaserfLocaleManager.normalizeMode(next.appLanguage))
            .putString("ai_assistant_provider", next.aiAssistantProvider)
            .putBoolean("apps_only_mode", next.appsOnlyMode)
            .putString("omniroute_url", next.omniRouteUrl.trimEnd('/'))
            .putString("omniroute_api_key", next.omniRouteApiKey)
            .putString("omniroute_model", next.omniRouteModel.trim().ifBlank { "auto/fast" })
            .putString("home_row_order", next.homeRowOrder)
            .putString("hidden_home_rows", next.hiddenHomeRows)
            .putString("tv_home_channels_json", next.tvHomeChannelsJson)
            .putInt("home_top_spacer_dp", next.homeTopSpacerDp.coerceIn(48, 340))
            .putBoolean("custom_tv_input_names_enabled", next.customTvInputNamesEnabled)
            .putString("custom_tv_input_names_json", next.customTvInputNamesJson.ifBlank { "{}" })
            .putString("jellyfin_client_package", next.jellyfinClientPackage)
            .putString("jellyfin_library_badge_mappings", next.jellyfinLibraryBadgeMappings)
            .putBoolean("tv_media_tab_enabled", next.tvMediaTabEnabled)
            .putBoolean("tv_home_tab_enabled", next.tvHomeTabEnabled)
            .putBoolean("tv_hermes_tab_enabled", next.tvHermesTabEnabled)
            .putBoolean("tv_widgets_tab_enabled", next.tvWidgetsTabEnabled)
            .putString("wol_mac", next.wolMac)
            .putBoolean("media_hub_native_enabled", next.mediaHubNativeEnabled)
            .putBoolean("media_hub_tab_enabled", next.mediaHubTabEnabled)
            .putBoolean("media_hub_icon_enabled", next.mediaHubIconEnabled)
            .putBoolean("media_hub_mini_player_enabled", next.mediaHubMiniPlayerEnabled)
            .putBoolean("media_hub_screensaver_lyrics_enabled", next.mediaHubScreensaverLyricsEnabled)
            .putBoolean("media_hub_cover_ambilight_enabled", next.mediaHubCoverAmbilightEnabled)
            .putString("media_hub_video_player_mode", FaserfRuntimeConfig.normalizeVideoPlayerMode(next.mediaHubVideoPlayerMode))
            .putBoolean("hermes_icon_enabled", next.hermesIconEnabled)
            .putBoolean("oled_blackout_enabled", next.oledBlackoutEnabled)
            .putString("audio_transition_style", next.audioTransitionStyle)
            .putString("eq_preset_name", next.eqPresetName)
            .putBoolean("sponsorblock_enabled", next.sponsorBlockEnabled)
            .putFloat("playback_speed", next.playbackSpeed.coerceIn(0.5f, 2.0f))
            .putFloat("playback_pitch", next.playbackPitch.coerceIn(0.5f, 2.0f))
            .putBoolean("skip_silence", next.skipSilence)
            .putBoolean("shuffle_enabled", next.shuffleEnabled)
            .putString("repeat_mode", next.repeatMode)
            .putString("playback_output_mode", next.playbackOutputMode)
            .putString("omdb_api_key", next.omdbApiKey)
            .putString("mdblist_api_key", next.mdblistApiKey)
            .putBoolean("cinema_icon_enabled", next.cinemaIconEnabled)
            .putBoolean("video_icon_enabled", next.videoIconEnabled)
            .putBoolean("shorts_icon_enabled", next.shortsIconEnabled)
            .putBoolean("tv_standalone_virtual_apps_enabled", next.tvStandaloneVirtualAppsEnabled)
            .putString("video_backend_preference", next.videoBackendPreference.ifBlank { "auto" })
            .putString("video_settings_json", next.videoSettingsJson.ifBlank { "{}" })
            .putString("shorts_settings_json", next.shortsSettingsJson.ifBlank { "{}" })
            .putString("youtube_oauth_json", next.youtubeOAuthJson)
            .putBoolean("hide_managed_media_icons", next.hideManagedMediaIcons)
            .putString("morphe_portal_url", next.morphePortalUrl.trimEnd('/'))
            .putString("morphe_portal_token", next.morphePortalToken)
            .putString("update_channel", next.updateChannel)
            .putString("update_policy", next.updatePolicy)
            .putBoolean("update_wifi_only", next.updateWifiOnly)
            .putBoolean("update_shizuku_enabled", next.updateShizukuEnabled)
            .putBoolean("update_root_enabled", next.updateRootEnabled)
            .putBoolean("update_include_ha_fleet", next.updateIncludeHaFleet)
            .putBoolean("update_show_all_ha_up_to_date", next.updateShowAllHaUpToDate)
            .putString("custom_update_sources_json", next.customUpdateSourcesJson)
            .putString("dbf_base_url", next.dbfBaseUrl.trimEnd('/'))
            .putString("dbf_favorite_stations", next.dbfFavoriteStations)
            .putInt("dbf_walk_time_minutes", next.dbfWalkTimeMinutes.coerceIn(1, 45))
            .putBoolean("dbf_auto_location_enabled", next.dbfAutoLocationEnabled)
            .putString("paperless_url", next.paperlessUrl.trimEnd('/'))
            .putString("paperless_token", next.paperlessToken)
            .putString("shielddns_url", next.shieldDnsUrl.trimEnd('/'))
            .putString("shielddns_token", next.shieldDnsToken)
            .putString("shielddns_dot_host", next.shieldDnsDotHost.trim().lowercase())
            .putString("aegisbot_url", next.aegisBotUrl.trimEnd('/'))
            .putString("aegisbot_token", next.aegisBotToken)
            .putString("tailscale_api_url", next.tailscaleApiUrl.trimEnd('/'))
            .putString("tailscale_api_key", next.tailscaleApiKey)
            .putBoolean("pixel_ai_prefer_local", next.pixelAiPreferLocal)
            .putBoolean("omniroute_fallback_enabled", next.omniRouteFallbackEnabled)
            .putBoolean("agy_plugin_enabled", next.agyPluginEnabled)
            .putBoolean("agy_skin_mascot_enabled", next.agySkinMascotEnabled)
            .putBoolean("agy_onboarding_tips_enabled", next.agyOnboardingTipsEnabled)
            .putBoolean("agy_global_companion_enabled", next.agyGlobalCompanionEnabled)
            .putBoolean("agy_companion_ai_quips_enabled", next.agyCompanionAiQuipsEnabled)
            .putBoolean("agy_proactive_alerts_enabled", next.agyProactiveAlertsEnabled)
            .putBoolean("agy_local_android_node_enabled", next.agyLocalAndroidNodeEnabled)
            .putBoolean("streaming_hub_enabled", next.streamingHubEnabled)
            .putBoolean("messaging_hub_enabled", next.messagingHubEnabled)
            .putBoolean("messaging_tv_privacy_mode", next.messagingTvPrivacyMode)
            .putBoolean("app_store_enabled", next.appStoreEnabled)
            .putBoolean("app_store_gplay_api_enabled", next.appStoreGplayApiEnabled)
            .putBoolean("google_home_enabled", next.googleHomeEnabled)
            .putBoolean("google_home_gemini_voice_enabled", next.googleHomeGeminiVoiceEnabled)
            .putString("google_home_source_mode", next.googleHomeSourceMode.ifBlank { "merged" })
            .putBoolean("plugin_auto_sync_enabled", next.pluginAutoSyncEnabled)
            .putBoolean("virtual_android_enabled", next.virtualAndroidEnabled)
            .putString("virtual_android_url", next.virtualAndroidUrl.trimEnd('/'))
            .putString("virtual_android_api_token", next.virtualAndroidApiToken)
            .putBoolean("virtual_android_notifications_enabled", next.virtualAndroidNotificationsEnabled)
            .putString("virtual_android_notification_allowlist", next.virtualAndroidNotificationAllowlist.trim())
            .putInt("virtual_android_poll_interval_seconds", next.virtualAndroidPollIntervalSeconds.coerceIn(15, 600))
            .putBoolean("virtual_android_mail_hub_badge_enabled", next.virtualAndroidMailHubBadgeEnabled)
            .putBoolean("always_on_fleet_bridge", next.alwaysOnFleetBridge)
            .let { LauncherSoundscapeConfig.save(it, next) }
            .let { RecommendationConfig.save(it, next.recommendation) }
            .let { ModularMediaNavConfig.save(it, next.modularNav) }
            .let { DynamicWallpaperConfig.save(it, next.dynamicWallpaper) }
            .apply()
        FaserfLocaleManager.persistFastMode(appContext, next.appLanguage)
        _state.value = next
        EcosystemConfigBootstrap.persistFast(appContext, next)
        EcosystemConfigBootstrap.writeDeltaAsync(prefs, prev, next)
    }

    fun applyJsonPatch(obj: JSONObject) = update { cur -> FaserfRuntimeConfig.applyJsonPatch(cur, obj) }

    fun applyPreset(
        preset: LauncherPreset,
        isTv: Boolean,
        preserveConnections: Boolean = true,
    ) = update { cur ->
        LauncherPresetEngine.applyPreset(cur, preset, isTv = isTv, preserveConnections = preserveConnections)
            .copy(localOverrideKeysJson = ServerBootstrapSyncClient.addOverrideKeys(cur.localOverrideKeysJson, "active_preset"))
    }

    fun markLocalOverride(vararg keys: String) = update { cur ->
        cur.copy(localOverrideKeysJson = ServerBootstrapSyncClient.addOverrideKeys(cur.localOverrideKeysJson, *keys))
    }

    /** Redacted diagnostics snapshot (never exposes secrets). */
    fun redactedSummaryJson(): JSONObject = current.toRedactedSummaryJson()
}
