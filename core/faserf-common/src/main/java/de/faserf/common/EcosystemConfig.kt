package de.faserf.common

import android.content.Context
import android.content.SharedPreferences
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
    val plezyPackage: String = "com.edde746.plezy",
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
    val tvWidgetsTabEnabled: Boolean = false,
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
) {
    val mqttConfigured: Boolean get() = mqttHost.isNotBlank()
    val haConfigured: Boolean get() = haUrl.isNotBlank()
    val mediaHubConfigured: Boolean get() = mediaHubUrl.isNotBlank()
    val hermesConfigured: Boolean get() = hermesUrl.isNotBlank()
    val morpheConfigured: Boolean get() = morphePortalUrl.isNotBlank()
    val seerrConnected: Boolean get() = seerrUrl.isNotBlank() || mediaHubUrl.isNotBlank()

    companion object {
        val VALID_VIDEO_PLAYER_MODES: List<String> = listOf("auto", "native_media3", "jellyfin_client")
        fun normalizeVideoPlayerMode(raw: String): String = VALID_VIDEO_PLAYER_MODES.firstOrNull { it.equals(raw.trim(), ignoreCase = true) } ?: "auto"

        fun applyJsonPatch(cur: FaserfRuntimeConfig, obj: JSONObject): FaserfRuntimeConfig = cur.copy(
            deviceId = obj.optString("device_id", cur.deviceId).ifBlank { cur.deviceId },
            deviceName = obj.optString("device_name", cur.deviceName).ifBlank { cur.deviceName },
            topicPrefix = obj.optString("topic_prefix", cur.topicPrefix).ifBlank { cur.topicPrefix },
            discoveryPrefix = obj.optString("discovery_prefix", cur.discoveryPrefix).ifBlank { cur.discoveryPrefix },
            mqttHost = obj.optString("mqtt_host", cur.mqttHost),
            mqttPort = obj.optInt("mqtt_port", cur.mqttPort),
            mqttUsername = obj.optString("mqtt_username", cur.mqttUsername),
            mqttPassword = obj.optString("mqtt_password", cur.mqttPassword),
            mqttTls = obj.optBoolean("mqtt_tls", cur.mqttTls),
            haUrl = obj.optString("ha_url", cur.haUrl),
            haPublicUrl = obj.optString("ha_public_url", cur.haPublicUrl),
            haToken = obj.optString("ha_token", cur.haToken),
            haDashboardPath = obj.optString("ha_dashboard_path", cur.haDashboardPath),
            haScreensaverPath = obj.optString("ha_screensaver_path", cur.haScreensaverPath),
            useHaWebViewDream = obj.optBoolean("use_ha_webview_dream", cur.useHaWebViewDream),
            mediaHubUrl = obj.optString("media_hub_url", cur.mediaHubUrl),
            mediaHubPublicUrl = obj.optString("media_hub_public_url", cur.mediaHubPublicUrl),
            mediaHubToken = obj.optString("media_hub_token", cur.mediaHubToken),
            hermesUrl = obj.optString("hermes_url", cur.hermesUrl),
            hermesToken = obj.optString("hermes_token", cur.hermesToken),
            hermesHubUrl = obj.optString("hermes_hub_url", cur.hermesHubUrl),
            hermesHubEnabled = obj.optBoolean("hermes_hub_enabled", cur.hermesHubEnabled),
            idleFadeSeconds = obj.optInt("idle_fade_seconds", cur.idleFadeSeconds).coerceIn(0, 120),
            jellyfinUrl = obj.optString("jellyfin_url", cur.jellyfinUrl),
            jellyfinApiKey = obj.optString("jellyfin_api_key", cur.jellyfinApiKey),
            seerrUrl = obj.optString("seerr_url", cur.seerrUrl),
            seerrApiKey = obj.optString("seerr_api_key", cur.seerrApiKey),
            seerrUserOverride = obj.optString("seerr_user_override", cur.seerrUserOverride),
            dynamicColorEnabled = obj.optBoolean("dynamic_color_enabled", cur.dynamicColorEnabled),
            phoneHotseatPackages = obj.optString("phone_hotseat_packages", cur.phoneHotseatPackages),
            phoneHomePackages = obj.optString("phone_home_packages", cur.phoneHomePackages),
            phoneThemedIcons = obj.optBoolean("phone_themed_icons", cur.phoneThemedIcons),
            pairedTvDeviceId = obj.optString("paired_tv_device_id", cur.pairedTvDeviceId),
            forwardPhoneNotificationsToTv = obj.optBoolean("forward_phone_notifications", cur.forwardPhoneNotificationsToTv),
            forwardedAppAllowlist = obj.optString("forwarded_app_allowlist", cur.forwardedAppAllowlist),
            phoneRemoteHaptics = obj.optBoolean("phone_remote_haptics", cur.phoneRemoteHaptics),
            crossfadeSeconds = obj.optInt("crossfade_s", cur.crossfadeSeconds).coerceIn(0, 12),
            djMixEnabled = obj.optBoolean("dj_mix_enabled", cur.djMixEnabled),
            gaplessPreload = obj.optBoolean("gapless_preload", cur.gaplessPreload),
            normalizeVolume = obj.optBoolean("normalize_volume", cur.normalizeVolume),
            localAdbHost = obj.optString("local_adb_host", cur.localAdbHost),
            localAdbPort = obj.optInt("local_adb_port", cur.localAdbPort),
            localAdbEnabled = obj.optBoolean("local_adb_enabled", cur.localAdbEnabled),
            autoBackupEnabled = obj.optBoolean("auto_backup_enabled", cur.autoBackupEnabled),
            launcherTileHidden = obj.optBoolean("launcher_tile_hidden", cur.launcherTileHidden),
            setupCompleted = obj.optBoolean("setup_completed", cur.setupCompleted),
            formFactorOverride = obj.optString("form_factor_override", cur.formFactorOverride).ifBlank { cur.formFactorOverride },
            appLanguage = if (obj.has("app_language")) FaserfLocaleManager.normalizeMode(obj.optString("app_language", cur.appLanguage)) else cur.appLanguage,
            aiAssistantProvider = obj.optString("ai_assistant_provider", cur.aiAssistantProvider).ifBlank { cur.aiAssistantProvider },
            appsOnlyMode = obj.optBoolean("apps_only_mode", cur.appsOnlyMode),
            omniRouteUrl = obj.optString("omniroute_url", cur.omniRouteUrl),
            omniRouteApiKey = obj.optString("omniroute_api_key", cur.omniRouteApiKey),
            omniRouteModel = obj.optString("omniroute_model", cur.omniRouteModel).trim().ifBlank { cur.omniRouteModel.ifBlank { "auto/fast" } },
            homeRowOrder = obj.optString("home_row_order", cur.homeRowOrder).ifBlank { cur.homeRowOrder },
            hiddenHomeRows = obj.optString("hidden_home_rows", cur.hiddenHomeRows),
            homeTopSpacerDp = obj.optInt("home_top_spacer_dp", cur.homeTopSpacerDp).coerceIn(48, 340),
            jellyfinClientPackage = obj.optString("jellyfin_client_package", cur.jellyfinClientPackage),
            tvWidgetsTabEnabled = obj.optBoolean("tv_widgets_tab_enabled", cur.tvWidgetsTabEnabled),
            wolMac = obj.optString("wol_mac", cur.wolMac),
            mediaHubNativeEnabled = obj.optBoolean("media_hub_native_enabled", cur.mediaHubNativeEnabled),
            mediaHubTabEnabled = obj.optBoolean("media_hub_tab_enabled", cur.mediaHubTabEnabled),
            mediaHubIconEnabled = obj.optBoolean("media_hub_icon_enabled", cur.mediaHubIconEnabled),
            mediaHubMiniPlayerEnabled = obj.optBoolean("media_hub_mini_player_enabled", cur.mediaHubMiniPlayerEnabled),
            mediaHubScreensaverLyricsEnabled = obj.optBoolean("media_hub_screensaver_lyrics_enabled", cur.mediaHubScreensaverLyricsEnabled),
            mediaHubCoverAmbilightEnabled = obj.optBoolean("media_hub_cover_ambilight_enabled", cur.mediaHubCoverAmbilightEnabled),
            mediaHubVideoPlayerMode = if (obj.has("media_hub_video_player_mode")) {
                normalizeVideoPlayerMode(obj.optString("media_hub_video_player_mode", cur.mediaHubVideoPlayerMode))
            } else {
                cur.mediaHubVideoPlayerMode
            },
            hermesIconEnabled = obj.optBoolean("hermes_icon_enabled", cur.hermesIconEnabled),
            oledBlackoutEnabled = obj.optBoolean("oled_blackout_enabled", cur.oledBlackoutEnabled),
            audioTransitionStyle = obj.optString("audio_transition_style", cur.audioTransitionStyle).ifBlank { cur.audioTransitionStyle },
            eqPresetName = obj.optString("eq_preset_name", cur.eqPresetName).ifBlank { cur.eqPresetName },
            sponsorBlockEnabled = obj.optBoolean("sponsorblock_enabled", cur.sponsorBlockEnabled),
            playbackSpeed = obj.optDouble("playback_speed", cur.playbackSpeed.toDouble()).toFloat().coerceIn(0.5f, 2.0f),
            playbackPitch = obj.optDouble("playback_pitch", cur.playbackPitch.toDouble()).toFloat().coerceIn(0.5f, 2.0f),
            skipSilence = obj.optBoolean("skip_silence", cur.skipSilence),
            shuffleEnabled = obj.optBoolean("shuffle_enabled", cur.shuffleEnabled),
            repeatMode = obj.optString("repeat_mode", cur.repeatMode).ifBlank { cur.repeatMode },
            playbackOutputMode = obj.optString("playback_output_mode", cur.playbackOutputMode).ifBlank { cur.playbackOutputMode },
            omdbApiKey = obj.optString("omdb_api_key", cur.omdbApiKey),
            mdblistApiKey = obj.optString("mdblist_api_key", cur.mdblistApiKey),
            morphePortalUrl = obj.optString("morphe_portal_url", cur.morphePortalUrl),
            morphePortalToken = obj.optString("morphe_portal_token", cur.morphePortalToken),
            updateChannel = obj.optString("update_channel", cur.updateChannel).ifBlank { cur.updateChannel },
            updatePolicy = obj.optString("update_policy", cur.updatePolicy).ifBlank { cur.updatePolicy },
            updateWifiOnly = obj.optBoolean("update_wifi_only", cur.updateWifiOnly),
            updateShizukuEnabled = obj.optBoolean("update_shizuku_enabled", cur.updateShizukuEnabled),
            updateRootEnabled = obj.optBoolean("update_root_enabled", cur.updateRootEnabled),
            updateIncludeHaFleet = obj.optBoolean("update_include_ha_fleet", cur.updateIncludeHaFleet),
            updateShowAllHaUpToDate = obj.optBoolean("update_show_all_ha_up_to_date", cur.updateShowAllHaUpToDate),
            customUpdateSourcesJson = obj.optString("custom_update_sources_json", cur.customUpdateSourcesJson),
        )
    }
}

class EcosystemConfigStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = createEncryptedPrefs(appContext)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<FaserfRuntimeConfig> = _state.asStateFlow()

    val current: FaserfRuntimeConfig get() = _state.value

    private fun createEncryptedPrefs(ctx: Context): SharedPreferences = runCatching {
        val masterKey = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(ctx, "faserf_ecosystem_secure", masterKey, EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV, EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    }.getOrElse {
        ctx.getSharedPreferences("faserf_ecosystem_fallback", Context.MODE_PRIVATE)
    }

    private fun defaultDeviceId(): String {
        val raw = runCatching { Settings.Secure.getString(appContext.contentResolver, Settings.Secure.ANDROID_ID) }.getOrNull().orEmpty()
        val safe = raw.replace(Regex("[^a-zA-Z0-9_-]"), "").take(16)
        return if (safe.isNotBlank()) "tv_$safe" else "tv_launcher"
    }

    private fun load(): FaserfRuntimeConfig = FaserfRuntimeConfig(
        deviceId = prefs.getString("device_id", null)?.takeIf { it.isNotBlank() } ?: defaultDeviceId(),
        deviceName = prefs.getString("device_name", "Android TV") ?: "Android TV",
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
        plezyPackage = prefs.getString("plezy_pkg", "com.edde746.plezy") ?: "com.edde746.plezy",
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
        tvWidgetsTabEnabled = prefs.getBoolean("tv_widgets_tab_enabled", false),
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
    )

    fun update(transform: (FaserfRuntimeConfig) -> FaserfRuntimeConfig) {
        val next = transform(_state.value)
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
            .putString("plezy_pkg", next.plezyPackage)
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
            .apply()
        FaserfLocaleManager.persistFastMode(appContext, next.appLanguage)
        _state.value = next
    }

    fun applyJsonPatch(obj: JSONObject) = update { cur -> FaserfRuntimeConfig.applyJsonPatch(cur, obj) }

    /** Redacted diagnostics snapshot (never exposes secrets). */
    fun redactedSummaryJson(): JSONObject = JSONObject().apply {
        val c = current
        put("device_id", c.deviceId)
        put("device_name", c.deviceName)
        put("mqtt_configured", c.mqttConfigured)
        put("mqtt_host", c.mqttHost)
        put("mqtt_port", c.mqttPort)
        put("ha_configured", c.haConfigured)
        put("ha_url", c.haUrl)
        put("ha_public_url", c.haPublicUrl)
        put("media_hub_configured", c.mediaHubConfigured)
        put("media_hub_url", c.mediaHubUrl)
        put("media_hub_public_url", c.mediaHubPublicUrl)
        put("hermes_configured", c.hermesConfigured)
        put("jellyfin_configured", c.jellyfinUrl.isNotBlank())
        put("seerr_configured", c.seerrConnected)
        put("seerr_user_override", c.seerrUserOverride)
        put("dynamic_color_enabled", c.dynamicColorEnabled)
        put("paired_tv_device_id", c.pairedTvDeviceId)
        put("forward_phone_notifications", c.forwardPhoneNotificationsToTv)
        put("local_adb_enabled", c.localAdbEnabled)
        put("use_ha_webview_dream", c.useHaWebViewDream)
        put("launcher_tile_hidden", c.launcherTileHidden)
        put("form_factor_override", c.formFactorOverride)
        put("ai_assistant_provider", c.aiAssistantProvider)
        put("apps_only_mode", c.appsOnlyMode)
        put("omniroute_configured", c.omniRouteUrl.isNotBlank())
        put("omniroute_model", c.omniRouteModel)
        put("home_row_order", c.homeRowOrder)
        put("home_top_spacer_dp", c.homeTopSpacerDp)
        put("jellyfin_client_package", c.jellyfinClientPackage)
        put("tv_widgets_tab_enabled", c.tvWidgetsTabEnabled)
        put("wol_mac", c.wolMac)
        put("media_hub_native_enabled", c.mediaHubNativeEnabled)
        put("media_hub_tab_enabled", c.mediaHubTabEnabled)
        put("media_hub_icon_enabled", c.mediaHubIconEnabled)
        put("media_hub_mini_player_enabled", c.mediaHubMiniPlayerEnabled)
        put("media_hub_screensaver_lyrics_enabled", c.mediaHubScreensaverLyricsEnabled)
        put("media_hub_cover_ambilight_enabled", c.mediaHubCoverAmbilightEnabled)
        put("media_hub_video_player_mode", c.mediaHubVideoPlayerMode)
        put("hermes_icon_enabled", c.hermesIconEnabled)
        put("oled_blackout_enabled", c.oledBlackoutEnabled)
        put("audio_transition_style", c.audioTransitionStyle)
        put("eq_preset_name", c.eqPresetName)
        put("sponsorblock_enabled", c.sponsorBlockEnabled)
        put("playback_speed", c.playbackSpeed.toDouble())
        put("playback_pitch", c.playbackPitch.toDouble())
        put("skip_silence", c.skipSilence)
        put("shuffle_enabled", c.shuffleEnabled)
        put("repeat_mode", c.repeatMode)
        put("playback_output_mode", c.playbackOutputMode)
        put("omdb_configured", c.omdbApiKey.isNotBlank())
        put("mdblist_configured", c.mdblistApiKey.isNotBlank())
    }
}
