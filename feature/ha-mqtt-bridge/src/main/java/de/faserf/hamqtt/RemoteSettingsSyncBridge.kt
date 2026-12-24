// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.MqttClientManager
import de.faserf.common.RecommendationConfig
import de.faserf.common.TuningConfig
import de.faserf.common.TuningConfigStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

data class RemoteDeviceSettingsSnapshot(
    val deviceId: String,
    val deviceName: String,
    val platform: String,
    val updatedAtMs: Long,
    val settings: Map<String, Any>,
)

/**
 * Publishes secret-redacted settings snapshots over HA MQTT and applies strictly
 * whitelisted non-secret remote config patches across sibling Launchers.
 */
class RemoteSettingsSyncBridge(
    private val configStore: EcosystemConfigStore,
    private val mqtt: MqttClientManager,
    private val tuningStore: TuningConfigStore? = null,
    private val onExportPhonePrefs: (() -> JSONObject?)? = null,
    private val onApplyPhonePrefs: ((JSONObject) -> Unit)? = null,
) {
    private val snapshots = mutableMapOf<String, RemoteDeviceSettingsSnapshot>()
    private val _remoteDevices = MutableStateFlow<List<RemoteDeviceSettingsSnapshot>>(emptyList())
    val remoteDevices: StateFlow<List<RemoteDeviceSettingsSnapshot>> = _remoteDevices.asStateFlow()

    fun registerMqttHandlers() {
        val cfg = configStore.current
        val prefix = cfg.topicPrefix
        mqtt.registerHandler("$prefix/+/config/snapshot") { topic, payload ->
            val sender = topic.split('/').getOrNull(1) ?: return@registerHandler
            if (sender == configStore.current.deviceId) return@registerHandler
            runCatching {
                val obj = JSONObject(payload)
                val map = mutableMapOf<String, Any>()
                obj.keys().forEach { k ->
                    if (k in ALLOWED_REMOTE_KEYS) obj.opt(k)?.let { map[k] = it }
                }
                val snap = RemoteDeviceSettingsSnapshot(
                    deviceId = sender,
                    deviceName = obj.optString("device_name", sender),
                    platform = obj.optString("platform", "android"),
                    updatedAtMs = obj.optLong("updated_at_ms", System.currentTimeMillis()),
                    settings = map,
                )
                synchronized(snapshots) {
                    snapshots[sender] = snap
                    _remoteDevices.value = snapshots.values.sortedBy { it.deviceName.lowercase() }
                }
            }
        }
        mqtt.registerHandler("$prefix/${cfg.deviceId}/config/patch") { _, payload ->
            runCatching {
                val filtered = filterSafePatch(JSONObject(payload))
                if (filtered.length() > 0) {
                    configStore.applyJsonPatch(filtered)
                    applyTuningPatch(filtered)
                    if (ALLOWED_PHONE_KEYS.any { filtered.has(it) }) {
                        onApplyPhonePrefs?.invoke(filtered)
                    }
                    publishLocalSnapshot()
                }
            }
        }
    }

    private fun applyTuningPatch(filtered: JSONObject) {
        val store = tuningStore ?: return
        val hasTuning = ALLOWED_TUNING_KEYS.any { filtered.has(it) }
        if (!hasTuning) return
        store.update { cur ->
            var next = cur
            if (filtered.has("ambilight_room_profile")) {
                next = next.copy(ambilightRoomProfile = filtered.optString("ambilight_room_profile", cur.ambilightRoomProfile))
            }
            if (filtered.has("ambilight_whole_entities")) {
                next = next.copy(ambilightWholeEntities = filtered.optString("ambilight_whole_entities", cur.ambilightWholeEntities))
            }
            if (filtered.has("ambilight_lamps_json")) {
                next = next.copy(ambilightLampsJson = filtered.optString("ambilight_lamps_json", cur.ambilightLampsJson))
            }
            next
        }
    }

    fun publishLocalSnapshot(platform: String = "android") {
        val c = configStore.current
        val safe = buildRedactedSnapshot(c, platform, tuningStore?.current, onExportPhonePrefs?.invoke())
        mqtt.publish("${c.topicPrefix}/${c.deviceId}/config/snapshot", safe.toString(), retained = true)
    }

    fun sendRemotePatch(targetDeviceId: String, patch: JSONObject) {
        val safe = filterSafePatch(patch)
        if (safe.length() == 0) return
        val c = configStore.current
        mqtt.publish("${c.topicPrefix}/$targetDeviceId/config/patch", safe.toString(), retained = false)
    }

    companion object {
        val ALLOWED_REMOTE_KEYS: Set<String> = setOf(
            "dynamic_color_enabled",
            "apps_only_mode",
            "form_factor_override",
            "local_adb_enabled",
            "phone_remote_haptics",
            "forward_phone_notifications",
            "media_hub_native_enabled",
            "media_hub_tab_enabled",
            "media_hub_mini_player_enabled",
            "media_hub_screensaver_lyrics_enabled",
            "media_hub_cover_ambilight_enabled",
            "media_hub_video_player_mode",
            "sponsorblock_enabled",
            "gapless_preload",
            "normalize_volume",
            "crossfade_s",
            "dj_mix_enabled",
            "ai_assistant_provider",
            "hermes_hub_enabled",
            "auto_backup_enabled",
            "update_channel",
            "update_policy",
            "update_wifi_only",
            "update_shizuku_enabled",
            "update_root_enabled",
            "update_include_ha_fleet",
            "update_show_all_ha_up_to_date",
            "ambilight_room_profile",
            "ambilight_whole_entities",
            "ambilight_lamps_json",
            "app_language",
            "phone_hotseat_packages",
            "phone_home_packages",
            "phone_themed_icons",
            "phone_auto_dpi_grid",
            "phone_grid_cols",
            "phone_grid_rows",
            "phone_dock_slots",
            "phone_compact_margins",
            "phone_one_hand_reachability",
            "phone_icon_shape",
            "phone_icon_scale",
            "phone_home_labels",
            "phone_drawer_labels",
            "phone_notif_dots",
            "phone_hybrid_dock",
            "phone_swipe_down",
            "phone_double_tap",
            "phone_qsb_voice",
            "phone_qsb_qr",
            "phone_qsb_ai",
            "streaming_hub_enabled",
            "messaging_hub_enabled",
            "messaging_tv_privacy_mode",
            "app_store_enabled",
            "app_store_gplay_api_enabled",
            "google_home_enabled",
            "google_home_gemini_voice_enabled",
            "google_home_source_mode",
            "plugin_auto_sync_enabled",
        )

        val ALLOWED_TUNING_KEYS: Set<String> = setOf(
            "ambilight_room_profile",
            "ambilight_whole_entities",
            "ambilight_lamps_json",
            "app_language",
            "phone_hotseat_packages",
            "phone_home_packages",
            "phone_themed_icons",
            "phone_auto_dpi_grid",
            "phone_grid_cols",
            "phone_grid_rows",
            "phone_dock_slots",
            "phone_compact_margins",
            "phone_one_hand_reachability",
            "phone_icon_shape",
            "phone_icon_scale",
            "phone_home_labels",
            "phone_drawer_labels",
            "phone_notif_dots",
            "phone_hybrid_dock",
            "phone_swipe_down",
            "phone_double_tap",
            "phone_qsb_voice",
            "phone_qsb_qr",
            "phone_qsb_ai",
            "streaming_hub_enabled",
            "messaging_hub_enabled",
            "messaging_tv_privacy_mode",
            "app_store_enabled",
            "app_store_gplay_api_enabled",
            "google_home_enabled",
            "google_home_gemini_voice_enabled",
            "google_home_source_mode",
            "plugin_auto_sync_enabled",
        ) + RecommendationConfig.KEYS

        val ALLOWED_PHONE_KEYS: Set<String> = setOf(
            "phone_auto_dpi_grid",
            "phone_grid_cols",
            "phone_grid_rows",
            "phone_dock_slots",
            "phone_compact_margins",
            "phone_one_hand_reachability",
            "phone_icon_shape",
            "phone_themed_icons",
            "phone_icon_scale",
            "phone_home_labels",
            "phone_drawer_labels",
            "phone_notif_dots",
            "phone_hybrid_dock",
            "phone_swipe_down",
            "phone_double_tap",
            "phone_qsb_voice",
            "phone_qsb_qr",
            "phone_qsb_ai",
            "streaming_hub_enabled",
            "messaging_hub_enabled",
            "messaging_tv_privacy_mode",
            "app_store_enabled",
            "app_store_gplay_api_enabled",
            "google_home_enabled",
            "google_home_gemini_voice_enabled",
            "google_home_source_mode",
            "plugin_auto_sync_enabled",
        )

        @Volatile
        var phonePrefsExporter: (() -> JSONObject?)? = null

        @Volatile
        var phonePrefsApplier: ((JSONObject) -> Unit)? = null

        fun filterSafePatch(raw: JSONObject): JSONObject = JSONObject().apply {
            raw.keys().forEach { key ->
                if (key in ALLOWED_REMOTE_KEYS) put(key, raw.opt(key))
            }
        }

        fun buildRedactedSnapshot(
            c: FaserfRuntimeConfig,
            platform: String,
            tuning: TuningConfig? = null,
            phonePrefs: JSONObject? = null,
        ): JSONObject = JSONObject().apply {
            put("device_id", c.deviceId)
            put("device_name", c.deviceName)
            put("platform", platform)
            put("updated_at_ms", System.currentTimeMillis())
            put("app_language", c.appLanguage)
            put("phone_hotseat_packages", c.phoneHotseatPackages)
            put("phone_home_packages", c.phoneHomePackages)
            put("phone_themed_icons", c.phoneThemedIcons)
            put("dynamic_color_enabled", c.dynamicColorEnabled)
            put("apps_only_mode", c.appsOnlyMode)
            put("form_factor_override", c.formFactorOverride)
            put("local_adb_enabled", c.localAdbEnabled)
            put("phone_remote_haptics", c.phoneRemoteHaptics)
            put("forward_phone_notifications", c.forwardPhoneNotificationsToTv)
            put("media_hub_native_enabled", c.mediaHubNativeEnabled)
            put("media_hub_tab_enabled", c.mediaHubTabEnabled)
            put("media_hub_mini_player_enabled", c.mediaHubMiniPlayerEnabled)
            put("media_hub_screensaver_lyrics_enabled", c.mediaHubScreensaverLyricsEnabled)
            put("media_hub_cover_ambilight_enabled", c.mediaHubCoverAmbilightEnabled)
            put("media_hub_video_player_mode", c.mediaHubVideoPlayerMode)
            put("sponsorblock_enabled", c.sponsorBlockEnabled)
            put("gapless_preload", c.gaplessPreload)
            put("normalize_volume", c.normalizeVolume)
            put("crossfade_s", c.crossfadeSeconds)
            put("dj_mix_enabled", c.djMixEnabled)
            put("ai_assistant_provider", c.aiAssistantProvider)
            put("hermes_hub_enabled", c.hermesHubEnabled)
            put("auto_backup_enabled", c.autoBackupEnabled)
            put("update_channel", c.updateChannel)
            put("update_policy", c.updatePolicy)
            put("update_wifi_only", c.updateWifiOnly)
            put("update_shizuku_enabled", c.updateShizukuEnabled)
            put("update_root_enabled", c.updateRootEnabled)
            put("update_include_ha_fleet", c.updateIncludeHaFleet)
            put("update_show_all_ha_up_to_date", c.updateShowAllHaUpToDate)
            if (tuning != null) {
                put("ambilight_room_profile", tuning.ambilightRoomProfile)
                put("ambilight_whole_entities", tuning.ambilightWholeEntities)
                put("ambilight_lamps_json", tuning.ambilightLampsJson)
            }
            if (phonePrefs != null) {
                ALLOWED_PHONE_KEYS.forEach { key ->
                    if (phonePrefs.has(key)) put(key, phonePrefs.opt(key))
                }
            }
            RecommendationConfig.putIntoJson(c.recommendation, this)
        }
    }
}
