package de.faserf.common

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

data class FaserfRuntimeConfig(
    val deviceId: String = "",
    val deviceName: String = "Android TV",
    val topicPrefix: String = "faserf",
    val discoveryPrefix: String = "homeassistant",
    val mqttHost: String = "",
    val mqttPort: Int = 1883,
    val mqttUsername: String = "",
    val mqttPassword: String = "",
    val mqttTls: Boolean = false,
    val haUrl: String = "",
    val haPublicUrl: String = "",
    val haToken: String = "",
    val haDashboardPath: String = "",
    val haScreensaverPath: String = "",
    val useHaWebViewDream: Boolean = true,
    val mediaHubUrl: String = "",
    val mediaHubPublicUrl: String = "",
    val mediaHubToken: String = "",
    val hermesUrl: String = "",
    val hermesToken: String = "",
    val hermesHubUrl: String = "",
    val hermesHubEnabled: Boolean = false,
    val idleFadeSeconds: Int = 12,
    val jellyfinUrl: String = "",
    val jellyfinApiKey: String = "",
    val seerrUrl: String = "",
    val seerrApiKey: String = "",
    val seerrUserOverride: String = "",
    val dynamicColorEnabled: Boolean = true,
    val phoneHotseatPackages: String = "",
    val phoneHomePackages: String = "",
    val phoneThemedIcons: Boolean = false,
    val pairedTvDeviceId: String = "",
    val forwardPhoneNotificationsToTv: Boolean = false,
    val forwardedAppAllowlist: String = "",
    val phoneRemoteHaptics: Boolean = true,
    val smartTubePackage: String = "com.teamsmarttube.videomanager.tv",
    val launcherRepo: String = "FaserF/smarthome-launcher",
    val crossfadeSeconds: Int = 4,
    val djMixEnabled: Boolean = false,
    val gaplessPreload: Boolean = true,
    val normalizeVolume: Boolean = true,
    val localAdbHost: String = "127.0.0.1",
    val localAdbPort: Int = 5555,
    val localAdbEnabled: Boolean = true,
    val autoBackupEnabled: Boolean = true,
    val launcherTileHidden: Boolean = false,
    val setupCompleted: Boolean = false,
    val formFactorOverride: String = "auto",
    val appLanguage: String = FaserfLocaleManager.MODE_SYSTEM,
    val aiAssistantProvider: String = "hermes",
    val appsOnlyMode: Boolean = false,
    val omniRouteUrl: String = "",
    val omniRouteApiKey: String = "",
    val omniRouteModel: String = "auto/fast",
    val homeRowOrder: String = "your_apps,continue_watching,jellyfin_recs,smart_feed,channels",
    val hiddenHomeRows: String = "",
    val homeTopSpacerDp: Int = 220,
    val jellyfinClientPackage: String = "",
    val tvMediaTabEnabled: Boolean = true,
    val tvHomeTabEnabled: Boolean = true,
    val tvHermesTabEnabled: Boolean = true,
    val tvWidgetsTabEnabled: Boolean = true,
    val wolMac: String = "",
    val mediaHubNativeEnabled: Boolean = true,
    val mediaHubTabEnabled: Boolean = true,
    val mediaHubIconEnabled: Boolean = true,
    val mediaHubMiniPlayerEnabled: Boolean = true,
    val mediaHubScreensaverLyricsEnabled: Boolean = true,
    val mediaHubCoverAmbilightEnabled: Boolean = true,
    val mediaHubVideoPlayerMode: String = "auto",
    val hermesIconEnabled: Boolean = true,
    val oledBlackoutEnabled: Boolean = false,
    val audioTransitionStyle: String = "SMART",
    val eqPresetName: String = "Flat",
    val sponsorBlockEnabled: Boolean = true,
    val playbackSpeed: Float = 1.0f,
    val playbackPitch: Float = 1.0f,
    val skipSilence: Boolean = false,
    val shuffleEnabled: Boolean = false,
    val repeatMode: String = "off",
    val playbackOutputMode: String = "local",
    val omdbApiKey: String = "",
    val mdblistApiKey: String = "",
    val cinemaIconEnabled: Boolean = true,
    val videoIconEnabled: Boolean = true,
    val videoBackendPreference: String = "auto",
    val videoSettingsJson: String = "{}",
    val youtubeOAuthJson: String = "",
    val hideManagedMediaIcons: Boolean = true,
    val morphePortalUrl: String = "",
    val morphePortalToken: String = "",
    val updateChannel: String = "stable",
    val updatePolicy: String = "download",
    val updateWifiOnly: Boolean = true,
    val updateShizukuEnabled: Boolean = false,
    val updateRootEnabled: Boolean = false,
    val updateIncludeHaFleet: Boolean = true,
    val updateShowAllHaUpToDate: Boolean = false,
    val customUpdateSourcesJson: String = "",
    val dbfBaseUrl: String = "",
    val dbfFavoriteStations: String = "",
    val dbfWalkTimeMinutes: Int = 5,
    val dbfAutoLocationEnabled: Boolean = true,
    val paperlessUrl: String = "",
    val paperlessToken: String = "",
    val shieldDnsUrl: String = "",
    val shieldDnsToken: String = "",
    val shieldDnsDotHost: String = "",
    val aegisBotUrl: String = "",
    val aegisBotToken: String = "",
    val tailscaleApiUrl: String = "",
    val tailscaleApiKey: String = "",
    val pixelAiPreferLocal: Boolean = true,
    val omniRouteFallbackEnabled: Boolean = false,
    val agyPluginEnabled: Boolean = false,
    val agySkinMascotEnabled: Boolean = true,
    val agyOnboardingTipsEnabled: Boolean = true,
    val agyGlobalCompanionEnabled: Boolean = false,
    val agyCompanionAiQuipsEnabled: Boolean = true,
    val agyProactiveAlertsEnabled: Boolean = true,
    val agyLocalAndroidNodeEnabled: Boolean = true,
    val streamingHubEnabled: Boolean = true,
    val messagingHubEnabled: Boolean = true,
    val messagingTvPrivacyMode: Boolean = true,
    val appStoreEnabled: Boolean = true,
    val appStoreGplayApiEnabled: Boolean = false,
    val googleHomeEnabled: Boolean = true,
    val googleHomeGeminiVoiceEnabled: Boolean = true,
    val googleHomeSourceMode: String = "merged",
    val pluginAutoSyncEnabled: Boolean = true,
    val recommendation: RecommendationSettings = RecommendationSettings(),
    val alwaysOnFleetBridge: Boolean = false,
    val modularNav: ModularMediaNavConfig = ModularMediaNavConfig(),
    val dynamicWallpaper: DynamicWallpaperSettings = DynamicWallpaperSettings(),
) {
    val mqttConfigured: Boolean get() = mqttHost.isNotBlank()
    val haConfigured: Boolean get() = haUrl.isNotBlank()
    val mediaHubConfigured: Boolean get() = mediaHubUrl.isNotBlank()
    val hermesConfigured: Boolean get() = hermesUrl.isNotBlank()
    val morpheConfigured: Boolean get() = morphePortalUrl.isNotBlank()
    val seerrConnected: Boolean get() = seerrUrl.isNotBlank() || mediaHubUrl.isNotBlank()

    companion object {
        val VALID_VIDEO_PLAYER_MODES: List<String> = listOf("auto", "native_media3", "jellyfin_client")
        val VALID_APP_LANGUAGES: List<String> = listOf(
            FaserfLocaleManager.MODE_SYSTEM,
            FaserfLocaleManager.MODE_EN,
            FaserfLocaleManager.MODE_DE,
        )

        fun normalizeVideoPlayerMode(raw: String): String =
            VALID_VIDEO_PLAYER_MODES.firstOrNull { it.equals(raw.trim(), ignoreCase = true) } ?: "auto"

        fun normalizeAppLanguage(raw: String): String = FaserfLocaleManager.normalizeMode(raw)

        fun applyJsonPatch(cur: FaserfRuntimeConfig, obj: JSONObject): FaserfRuntimeConfig =
            EcosystemConfigPatch.apply(cur, obj)
    }
}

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

    private fun load(): FaserfRuntimeConfig = FaserfRuntimeConfig(
        deviceId = prefs.getString("device_id", null)?.takeIf { it.isNotBlank() } ?: defaultDeviceId(),
        deviceName = prefs.getString("device_name", null)?.takeIf { it.isNotBlank() } ?: defaultDeviceName(),
        topicPrefix = prefs.getString("topic_prefix", "faserf") ?: "faserf",
        discoveryPrefix = prefs.getString("discovery_prefix", "homeassistant") ?: "homeassistant",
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
        mediaHubUrl = prefs.getString("media_hub_url", "") ?: "",
        mediaHubPublicUrl = prefs.getString("media_hub_public_url", "") ?: "",
        mediaHubToken = prefs.getString("media_hub_token", "") ?: "",
        hermesUrl = prefs.getString("hermes_url", "") ?: "",
        hermesToken = prefs.getString("hermes_token", "") ?: "",
        hermesHubUrl = prefs.getString("hermes_hub_url", "") ?: "",
        hermesHubEnabled = prefs.getBoolean("hermes_hub_enabled", false),
        idleFadeSeconds = prefs.getInt("idle_fade_seconds", 12).coerceIn(0, 120),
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
        homeRowOrder = prefs.getString("home_row_order", "your_apps,continue_watching,jellyfin_recs,smart_feed,channels").orEmpty().ifBlank { "your_apps,continue_watching,jellyfin_recs,smart_feed,channels" },
        hiddenHomeRows = prefs.getString("hidden_home_rows", "").orEmpty(),
        homeTopSpacerDp = prefs.getInt("home_top_spacer_dp", 220).coerceIn(48, 340),
        jellyfinClientPackage = prefs.getString("jellyfin_client_package", "").orEmpty(),
        tvMediaTabEnabled = prefs.getBoolean("tv_media_tab_enabled", true),
        tvHomeTabEnabled = prefs.getBoolean("tv_home_tab_enabled", true),
        tvHermesTabEnabled = prefs.getBoolean("tv_hermes_tab_enabled", true),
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
        hermesIconEnabled = prefs.getBoolean("hermes_icon_enabled", true),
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
        videoBackendPreference = prefs.getString("video_backend_preference", "auto").orEmpty().ifBlank { "auto" },
        videoSettingsJson = prefs.getString("video_settings_json", "{}").orEmpty().ifBlank { "{}" },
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
        messagingHubEnabled = prefs.getBoolean("messaging_hub_enabled", true),
        messagingTvPrivacyMode = prefs.getBoolean("messaging_tv_privacy_mode", true),
        appStoreEnabled = prefs.getBoolean("app_store_enabled", true),
        appStoreGplayApiEnabled = prefs.getBoolean("app_store_gplay_api_enabled", false),
        googleHomeEnabled = prefs.getBoolean("google_home_enabled", true),
        googleHomeGeminiVoiceEnabled = prefs.getBoolean("google_home_gemini_voice_enabled", true),
        googleHomeSourceMode = prefs.getString("google_home_source_mode", "merged").orEmpty().ifBlank { "merged" },
        pluginAutoSyncEnabled = prefs.getBoolean("plugin_auto_sync_enabled", true),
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
            .putString("media_hub_url", next.mediaHubUrl.trimEnd('/'))
            .putString("media_hub_public_url", next.mediaHubPublicUrl.trimEnd('/'))
            .putString("media_hub_token", next.mediaHubToken)
            .putString("hermes_url", next.hermesUrl.trimEnd('/'))
            .putString("hermes_token", next.hermesToken)
            .putString("hermes_hub_url", next.hermesHubUrl.trimEnd('/'))
            .putBoolean("hermes_hub_enabled", next.hermesHubEnabled)
            .putInt("idle_fade_seconds", next.idleFadeSeconds.coerceIn(0, 120))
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
            .putInt("home_top_spacer_dp", next.homeTopSpacerDp.coerceIn(48, 340))
            .putString("jellyfin_client_package", next.jellyfinClientPackage)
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
            .putString("video_backend_preference", next.videoBackendPreference.ifBlank { "auto" })
            .putString("video_settings_json", next.videoSettingsJson.ifBlank { "{}" })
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
            .putBoolean("always_on_fleet_bridge", next.alwaysOnFleetBridge)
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

    /** Redacted diagnostics snapshot (never exposes secrets). */
    fun redactedSummaryJson(): JSONObject = current.toRedactedSummaryJson()
}
