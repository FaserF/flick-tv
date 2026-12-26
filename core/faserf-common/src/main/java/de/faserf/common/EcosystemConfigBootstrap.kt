// SPDX-License-Identifier: MIT
package de.faserf.common

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** Fast synchronous non-secret boot flags readable without touching Keystore Binder IPC. */
data class EcosystemFastBootstrap(
    val setupCompleted: Boolean = false,
    val agyPluginEnabled: Boolean = false,
    val alwaysOnFleetBridge: Boolean = false,
    val deviceRole: String = "auto",
)

/**
 * Shared Keystore/EncryptedSharedPreferences holder, fast plain-prefs bootstrap mirror,
 * and delta-only async `Dispatchers.IO` writer for [EcosystemConfigStore].
 */
internal object EcosystemConfigBootstrap {
    private const val FAST_PREFS_NAME = "faserf_ecosystem_fast_bootstrap"
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private data class DeltaWrite(
        val prefs: SharedPreferences,
        val prev: FaserfRuntimeConfig,
        val next: FaserfRuntimeConfig,
    )

    private val deltaChannel = Channel<DeltaWrite>(Channel.UNLIMITED)

    init {
        ioScope.launch {
            for (item in deltaChannel) {
                runCatching {
                    val ed = item.prefs.edit()
                    if (writeDeltaToEditor(ed, item.prev, item.next)) {
                        ed.apply()
                    }
                }.onFailure { err ->
                    FaserfLogger.w("EcosystemConfig", "Async delta persist failed: ${err.message}", err)
                }
            }
        }
    }

    @Volatile private var cachedPrefs: SharedPreferences? = null
    @Volatile private var cachedMasterKey: MasterKey? = null
    @Volatile private var cachedStore: EcosystemConfigStore? = null

    fun getOrCreateStore(context: Context): EcosystemConfigStore {
        cachedStore?.let { return it }
        return synchronized(this) {
            cachedStore ?: EcosystemConfigStore(context.applicationContext).also { cachedStore = it }
        }
    }

    fun getOrCreateEncryptedPrefs(context: Context): SharedPreferences {
        cachedPrefs?.let { return it }
        return synchronized(this) {
            cachedPrefs ?: run {
                val appCtx = context.applicationContext
                val prefs = runCatching {
                    val masterKey = cachedMasterKey ?: MasterKey.Builder(appCtx)
                        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                        .build()
                        .also { cachedMasterKey = it }
                    EncryptedSharedPreferences.create(
                        appCtx,
                        "faserf_ecosystem_secure",
                        masterKey,
                        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                    )
                }.getOrElse {
                    appCtx.getSharedPreferences("faserf_ecosystem_fallback", Context.MODE_PRIVATE)
                }
                cachedPrefs = prefs
                prefs
            }
        }
    }

    fun readFast(context: Context): EcosystemFastBootstrap = runCatching {
        val sp = context.applicationContext.getSharedPreferences(FAST_PREFS_NAME, Context.MODE_PRIVATE)
        EcosystemFastBootstrap(
            setupCompleted = sp.getBoolean("setup_completed", false),
            agyPluginEnabled = sp.getBoolean("agy_plugin_enabled", false),
            alwaysOnFleetBridge = sp.getBoolean("always_on_fleet_bridge", false),
            deviceRole = sp.getString("device_role", "auto").orEmpty().ifBlank { "auto" },
        )
    }.getOrDefault(EcosystemFastBootstrap())

    fun persistFast(context: Context, cfg: FaserfRuntimeConfig) {
        val appCtx = context.applicationContext
        runCatching {
            appCtx.getSharedPreferences(FAST_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean("setup_completed", cfg.setupCompleted)
                .putBoolean("agy_plugin_enabled", cfg.agyPluginEnabled)
                .putBoolean("always_on_fleet_bridge", cfg.alwaysOnFleetBridge)
                .putString("device_role", cfg.formFactorOverride.ifBlank { "auto" })
                .apply()
        }
    }

    /** Enqueues a delta-only write onto a single ordered `Dispatchers.IO` channel. */
    fun writeDeltaAsync(
        prefs: SharedPreferences,
        prev: FaserfRuntimeConfig,
        next: FaserfRuntimeConfig,
    ) {
        deltaChannel.trySend(DeltaWrite(prefs, prev, next))
    }

    internal fun writeDeltaToEditor(
        ed: SharedPreferences.Editor,
        prev: FaserfRuntimeConfig,
        next: FaserfRuntimeConfig,
    ): Boolean {
        var dirty = false
        fun s(k: String, o: String, n: String) { if (o != n) { ed.putString(k, n); dirty = true } }
        fun b(k: String, o: Boolean, n: Boolean) { if (o != n) { ed.putBoolean(k, n); dirty = true } }
        fun i(k: String, o: Int, n: Int) { if (o != n) { ed.putInt(k, n); dirty = true } }
        fun f(k: String, o: Float, n: Float) { if (o != n) { ed.putFloat(k, n); dirty = true } }

            s("device_id", prev.deviceId, next.deviceId)
            s("device_name", prev.deviceName, next.deviceName)
            s("topic_prefix", prev.topicPrefix, next.topicPrefix)
            s("discovery_prefix", prev.discoveryPrefix, next.discoveryPrefix)
            s("active_preset", prev.activePreset, next.activePreset)
            b("hide_unavailable_features", prev.hideUnavailableFeatures, next.hideUnavailableFeatures)
            s("local_override_keys_json", prev.localOverrideKeysJson, next.localOverrideKeysJson)
            if (prev.lastServerBootstrapSyncAt != next.lastServerBootstrapSyncAt) { ed.putLong("last_server_bootstrap_sync_at", next.lastServerBootstrapSyncAt); dirty = true }
            s("server_entity_mappings_json", prev.serverEntityMappingsJson, next.serverEntityMappingsJson)
            s("mqtt_host", prev.mqttHost, next.mqttHost)
            i("mqtt_port", prev.mqttPort, next.mqttPort)
            s("mqtt_username", prev.mqttUsername, next.mqttUsername)
            s("mqtt_password", prev.mqttPassword, next.mqttPassword)
            b("mqtt_tls", prev.mqttTls, next.mqttTls)
            s("ha_url", prev.haUrl, next.haUrl.trimEnd('/'))
            s("ha_public_url", prev.haPublicUrl, next.haPublicUrl.trimEnd('/'))
            s("ha_token", prev.haToken, next.haToken)
            s("ha_dashboard_path", prev.haDashboardPath, next.haDashboardPath)
            s("ha_screensaver_path", prev.haScreensaverPath, next.haScreensaverPath)
            b("use_ha_webview_dream", prev.useHaWebViewDream, next.useHaWebViewDream)
            s("spatial_depth_mode", prev.spatialDepthMode, de.faserf.tokens.SpatialDepthMode.fromWire(next.spatialDepthMode).wireValue)
            b("show_notifications", prev.screensaverShowNotifications, next.screensaverShowNotifications)
            b("show_ai_briefing", prev.screensaverShowAiBriefing, next.screensaverShowAiBriefing)
            b("show_appliances", prev.screensaverShowAppliances, next.screensaverShowAppliances)
            b("show_transit", prev.screensaverShowTransit, next.screensaverShowTransit)
            b("show_calendar", prev.screensaverShowCalendar, next.screensaverShowCalendar)
            b("show_news", prev.screensaverShowNews, next.screensaverShowNews)
            b("show_media_picks", prev.screensaverShowMediaPicks, next.screensaverShowMediaPicks)
            b("show_fleet_pill", prev.screensaverShowFleetPill, next.screensaverShowFleetPill)
            b("living_room_chat_privacy", prev.livingRoomChatPrivacy, next.livingRoomChatPrivacy)
            s("media_hub_url", prev.mediaHubUrl, next.mediaHubUrl.trimEnd('/'))
            s("media_hub_public_url", prev.mediaHubPublicUrl, next.mediaHubPublicUrl.trimEnd('/'))
            s("media_hub_token", prev.mediaHubToken, next.mediaHubToken)
            s("hermes_url", prev.hermesUrl, next.hermesUrl.trimEnd('/'))
            s("hermes_token", prev.hermesToken, next.hermesToken)
            s("hermes_hub_url", prev.hermesHubUrl, next.hermesHubUrl.trimEnd('/'))
            b("hermes_hub_enabled", prev.hermesHubEnabled, next.hermesHubEnabled)
            i("idle_fade_seconds", prev.idleFadeSeconds, next.idleFadeSeconds.coerceIn(0, 300))
            s("jellyfin_url", prev.jellyfinUrl, next.jellyfinUrl.trimEnd('/'))
            s("jellyfin_api_key", prev.jellyfinApiKey, next.jellyfinApiKey)
            s("seerr_url", prev.seerrUrl, next.seerrUrl.trimEnd('/'))
            s("seerr_api_key", prev.seerrApiKey, next.seerrApiKey)
            s("seerr_user_override", prev.seerrUserOverride, next.seerrUserOverride)
            b("dynamic_color_enabled", prev.dynamicColorEnabled, next.dynamicColorEnabled)
            s("phone_hotseat_packages", prev.phoneHotseatPackages, next.phoneHotseatPackages)
            s("phone_home_packages", prev.phoneHomePackages, next.phoneHomePackages)
            b("phone_themed_icons", prev.phoneThemedIcons, next.phoneThemedIcons)
            s("paired_tv_device_id", prev.pairedTvDeviceId, next.pairedTvDeviceId)
            b("forward_phone_notifications", prev.forwardPhoneNotificationsToTv, next.forwardPhoneNotificationsToTv)
            s("forwarded_app_allowlist", prev.forwardedAppAllowlist, next.forwardedAppAllowlist)
            b("phone_remote_haptics", prev.phoneRemoteHaptics, next.phoneRemoteHaptics)
            s("smarttube_pkg", prev.smartTubePackage, next.smartTubePackage)
            s("launcher_repo", prev.launcherRepo, next.launcherRepo)
            i("crossfade_s", prev.crossfadeSeconds, next.crossfadeSeconds.coerceIn(0, 12))
            b("dj_mix_enabled", prev.djMixEnabled, next.djMixEnabled)
            b("gapless_preload", prev.gaplessPreload, next.gaplessPreload)
            b("normalize_volume", prev.normalizeVolume, next.normalizeVolume)
            s("local_adb_host", prev.localAdbHost, next.localAdbHost)
            i("local_adb_port", prev.localAdbPort, next.localAdbPort)
            b("local_adb_enabled", prev.localAdbEnabled, next.localAdbEnabled)
            b("auto_backup_enabled", prev.autoBackupEnabled, next.autoBackupEnabled)
            b("launcher_tile_hidden", prev.launcherTileHidden, next.launcherTileHidden)
            b("setup_completed", prev.setupCompleted, next.setupCompleted)
            s("form_factor_override", prev.formFactorOverride, next.formFactorOverride)
            s("app_language", prev.appLanguage, FaserfLocaleManager.normalizeMode(next.appLanguage))
            s("ai_assistant_provider", prev.aiAssistantProvider, next.aiAssistantProvider)
            b("apps_only_mode", prev.appsOnlyMode, next.appsOnlyMode)
            s("omniroute_url", prev.omniRouteUrl, next.omniRouteUrl.trimEnd('/'))
            s("omniroute_api_key", prev.omniRouteApiKey, next.omniRouteApiKey)
            s("omniroute_model", prev.omniRouteModel, next.omniRouteModel.trim().ifBlank { "auto/fast" })
            s("home_row_order", prev.homeRowOrder, next.homeRowOrder)
            b("custom_tv_input_names_enabled", prev.customTvInputNamesEnabled, next.customTvInputNamesEnabled)
            s("custom_tv_input_names_json", prev.customTvInputNamesJson, next.customTvInputNamesJson)
            s("hidden_home_rows", prev.hiddenHomeRows, next.hiddenHomeRows)
            s("tv_home_channels_json", prev.tvHomeChannelsJson, next.tvHomeChannelsJson)
            i("home_top_spacer_dp", prev.homeTopSpacerDp, next.homeTopSpacerDp.coerceIn(48, 340))
            s("jellyfin_client_package", prev.jellyfinClientPackage, next.jellyfinClientPackage)
            s("jellyfin_library_badge_mappings", prev.jellyfinLibraryBadgeMappings, next.jellyfinLibraryBadgeMappings)
            b("tv_media_tab_enabled", prev.tvMediaTabEnabled, next.tvMediaTabEnabled)
            b("tv_home_tab_enabled", prev.tvHomeTabEnabled, next.tvHomeTabEnabled)
            b("tv_hermes_tab_enabled", prev.tvHermesTabEnabled, next.tvHermesTabEnabled)
            b("tv_widgets_tab_enabled", prev.tvWidgetsTabEnabled, next.tvWidgetsTabEnabled)
            s("wol_mac", prev.wolMac, next.wolMac)
            b("media_hub_native_enabled", prev.mediaHubNativeEnabled, next.mediaHubNativeEnabled)
            b("media_hub_tab_enabled", prev.mediaHubTabEnabled, next.mediaHubTabEnabled)
            b("media_hub_icon_enabled", prev.mediaHubIconEnabled, next.mediaHubIconEnabled)
            b("media_hub_mini_player_enabled", prev.mediaHubMiniPlayerEnabled, next.mediaHubMiniPlayerEnabled)
            b("media_hub_screensaver_lyrics_enabled", prev.mediaHubScreensaverLyricsEnabled, next.mediaHubScreensaverLyricsEnabled)
            b("media_hub_cover_ambilight_enabled", prev.mediaHubCoverAmbilightEnabled, next.mediaHubCoverAmbilightEnabled)
            s("media_hub_video_player_mode", prev.mediaHubVideoPlayerMode, FaserfRuntimeConfig.normalizeVideoPlayerMode(next.mediaHubVideoPlayerMode))
            b("hermes_icon_enabled", prev.hermesIconEnabled, next.hermesIconEnabled)
            b("oled_blackout_enabled", prev.oledBlackoutEnabled, next.oledBlackoutEnabled)
            s("audio_transition_style", prev.audioTransitionStyle, next.audioTransitionStyle)
            s("eq_preset_name", prev.eqPresetName, next.eqPresetName)
            b("sponsorblock_enabled", prev.sponsorBlockEnabled, next.sponsorBlockEnabled)
            f("playback_speed", prev.playbackSpeed, next.playbackSpeed.coerceIn(0.5f, 2.0f))
            f("playback_pitch", prev.playbackPitch, next.playbackPitch.coerceIn(0.5f, 2.0f))
            b("skip_silence", prev.skipSilence, next.skipSilence)
            b("shuffle_enabled", prev.shuffleEnabled, next.shuffleEnabled)
            s("repeat_mode", prev.repeatMode, next.repeatMode)
            s("playback_output_mode", prev.playbackOutputMode, next.playbackOutputMode)
            s("omdb_api_key", prev.omdbApiKey, next.omdbApiKey)
            s("mdblist_api_key", prev.mdblistApiKey, next.mdblistApiKey)
            b("cinema_icon_enabled", prev.cinemaIconEnabled, next.cinemaIconEnabled)
            b("video_icon_enabled", prev.videoIconEnabled, next.videoIconEnabled)
            b("shorts_icon_enabled", prev.shortsIconEnabled, next.shortsIconEnabled)
            b("tv_standalone_virtual_apps_enabled", prev.tvStandaloneVirtualAppsEnabled, next.tvStandaloneVirtualAppsEnabled)
            s("video_backend_preference", prev.videoBackendPreference, next.videoBackendPreference.ifBlank { "auto" })
            s("video_settings_json", prev.videoSettingsJson, next.videoSettingsJson.ifBlank { "{}" })
            s("shorts_settings_json", prev.shortsSettingsJson, next.shortsSettingsJson.ifBlank { "{}" })
            s("youtube_oauth_json", prev.youtubeOAuthJson, next.youtubeOAuthJson)
            b("hide_managed_media_icons", prev.hideManagedMediaIcons, next.hideManagedMediaIcons)
            s("morphe_portal_url", prev.morphePortalUrl, next.morphePortalUrl.trimEnd('/'))
            s("morphe_portal_token", prev.morphePortalToken, next.morphePortalToken)
            s("update_channel", prev.updateChannel, next.updateChannel)
            s("update_policy", prev.updatePolicy, next.updatePolicy)
            b("update_wifi_only", prev.updateWifiOnly, next.updateWifiOnly)
            b("update_shizuku_enabled", prev.updateShizukuEnabled, next.updateShizukuEnabled)
            b("update_root_enabled", prev.updateRootEnabled, next.updateRootEnabled)
            b("update_include_ha_fleet", prev.updateIncludeHaFleet, next.updateIncludeHaFleet)
            b("update_show_all_ha_up_to_date", prev.updateShowAllHaUpToDate, next.updateShowAllHaUpToDate)
            s("custom_update_sources_json", prev.customUpdateSourcesJson, next.customUpdateSourcesJson)
            s("dbf_base_url", prev.dbfBaseUrl, next.dbfBaseUrl.trimEnd('/'))
            s("dbf_favorite_stations", prev.dbfFavoriteStations, next.dbfFavoriteStations)
            i("dbf_walk_time_minutes", prev.dbfWalkTimeMinutes, next.dbfWalkTimeMinutes.coerceIn(1, 45))
            b("dbf_auto_location_enabled", prev.dbfAutoLocationEnabled, next.dbfAutoLocationEnabled)
            s("paperless_url", prev.paperlessUrl, next.paperlessUrl.trimEnd('/'))
            s("paperless_token", prev.paperlessToken, next.paperlessToken)
            s("shielddns_url", prev.shieldDnsUrl, next.shieldDnsUrl.trimEnd('/'))
            s("shielddns_token", prev.shieldDnsToken, next.shieldDnsToken)
            s("shielddns_dot_host", prev.shieldDnsDotHost, next.shieldDnsDotHost.trim().lowercase())
            s("aegisbot_url", prev.aegisBotUrl, next.aegisBotUrl.trimEnd('/'))
            s("aegisbot_token", prev.aegisBotToken, next.aegisBotToken)
            s("tailscale_api_url", prev.tailscaleApiUrl, next.tailscaleApiUrl.trimEnd('/'))
            s("tailscale_api_key", prev.tailscaleApiKey, next.tailscaleApiKey)
            b("pixel_ai_prefer_local", prev.pixelAiPreferLocal, next.pixelAiPreferLocal)
            b("omniroute_fallback_enabled", prev.omniRouteFallbackEnabled, next.omniRouteFallbackEnabled)
            b("agy_plugin_enabled", prev.agyPluginEnabled, next.agyPluginEnabled)
            b("agy_skin_mascot_enabled", prev.agySkinMascotEnabled, next.agySkinMascotEnabled)
            b("agy_onboarding_tips_enabled", prev.agyOnboardingTipsEnabled, next.agyOnboardingTipsEnabled)
            b("agy_global_companion_enabled", prev.agyGlobalCompanionEnabled, next.agyGlobalCompanionEnabled)
            b("agy_companion_ai_quips_enabled", prev.agyCompanionAiQuipsEnabled, next.agyCompanionAiQuipsEnabled)
            b("agy_proactive_alerts_enabled", prev.agyProactiveAlertsEnabled, next.agyProactiveAlertsEnabled)
            b("agy_local_android_node_enabled", prev.agyLocalAndroidNodeEnabled, next.agyLocalAndroidNodeEnabled)
            b("streaming_hub_enabled", prev.streamingHubEnabled, next.streamingHubEnabled)
            b("messaging_hub_enabled", prev.messagingHubEnabled, next.messagingHubEnabled)
            b("messaging_tv_privacy_mode", prev.messagingTvPrivacyMode, next.messagingTvPrivacyMode)
            b("app_store_enabled", prev.appStoreEnabled, next.appStoreEnabled)
            b("app_store_gplay_api_enabled", prev.appStoreGplayApiEnabled, next.appStoreGplayApiEnabled)
            b("google_home_enabled", prev.googleHomeEnabled, next.googleHomeEnabled)
            b("google_home_gemini_voice_enabled", prev.googleHomeGeminiVoiceEnabled, next.googleHomeGeminiVoiceEnabled)
            s("google_home_source_mode", prev.googleHomeSourceMode, next.googleHomeSourceMode)
            b("plugin_auto_sync_enabled", prev.pluginAutoSyncEnabled, next.pluginAutoSyncEnabled)
            b("virtual_android_enabled", prev.virtualAndroidEnabled, next.virtualAndroidEnabled)
            s("virtual_android_url", prev.virtualAndroidUrl, next.virtualAndroidUrl.trimEnd('/'))
            s("virtual_android_api_token", prev.virtualAndroidApiToken, next.virtualAndroidApiToken)
            b("virtual_android_notifications_enabled", prev.virtualAndroidNotificationsEnabled, next.virtualAndroidNotificationsEnabled)
            s("virtual_android_notification_allowlist", prev.virtualAndroidNotificationAllowlist, next.virtualAndroidNotificationAllowlist.trim())
            i("virtual_android_poll_interval_seconds", prev.virtualAndroidPollIntervalSeconds, next.virtualAndroidPollIntervalSeconds.coerceIn(15, 600))
            b("virtual_android_mail_hub_badge_enabled", prev.virtualAndroidMailHubBadgeEnabled, next.virtualAndroidMailHubBadgeEnabled)
            b("always_on_fleet_bridge", prev.alwaysOnFleetBridge, next.alwaysOnFleetBridge)
        LauncherSoundscapeConfig.writeDelta(prev, next, ::b, ::i, ::s)
        if (prev.recommendation != next.recommendation) {
            RecommendationConfig.save(ed, next.recommendation)
            dirty = true
        }
        if (prev.modularNav != next.modularNav) {
            ModularMediaNavConfig.save(ed, next.modularNav)
            dirty = true
        }
        DynamicWallpaperConfig.writeDelta(prev.dynamicWallpaper, next.dynamicWallpaper, ::b, ::i, ::s)
        return dirty
    }
}
