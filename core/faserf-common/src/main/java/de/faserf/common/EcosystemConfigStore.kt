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
    private val updateLock = Any()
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
        val prev: FaserfRuntimeConfig
        val next: FaserfRuntimeConfig
        synchronized(updateLock) {
            prev = _state.value
            next = transform(prev)
            if (next == prev) return
            _state.value = next
        }
        FaserfLocaleManager.persistFastMode(appContext, next.appLanguage)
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
