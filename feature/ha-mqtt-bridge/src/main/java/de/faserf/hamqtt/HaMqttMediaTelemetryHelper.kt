// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import android.content.Context
import android.media.AudioManager
import android.os.PowerManager
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.HaMqttDiscovery
import de.faserf.common.MqttClientManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reactive media telemetry publisher & `play_media` command handler extracted from
 * [HaMqttBridgeService] to keep the service strictly under 450 lines while pushing
 * live attributes immediately on playback changes (matching `ha-smarthome-launcher`).
 */
class HaMqttMediaTelemetryHelper(
    private val context: Context,
    private val configStore: EcosystemConfigStore,
    private val mqtt: MqttClientManager,
    private val audio: AudioManager,
    private val scope: CoroutineScope,
    private val foregroundPackageProvider: () -> String,
    private val appPackagesProvider: () -> List<String>,
    private val adbConnectedProvider: () -> Boolean,
    private val launchPackage: (String) -> Unit,
    private val openDeepLink: (String) -> Unit,
) {
    @Volatile
    private var lastSignature: String = ""

    fun startReactiveObserver() {
        scope.launch {
            LauncherNotificationListenerService.media
                .distinctUntilChanged { old, new ->
                    old.state == new.state &&
                        old.title == new.title &&
                        old.artist == new.artist &&
                        old.album == new.album &&
                        old.durationMs == new.durationMs &&
                        old.packageName == new.packageName &&
                        old.artworkUri == new.artworkUri &&
                        (old.positionMs / 5_000L) == (new.positionMs / 5_000L)
                }
                .collect {
                    publishTelemetry()
                }
        }
    }

    fun buildAttributesJson(
        snap: ActiveMediaSnapshot,
        fg: String,
        vol: Float,
        wolMac: String,
        sourceList: List<String>,
    ): JSONObject {
        val mediaSource = resolveMediaSource(snap.packageName, fg)
        val visualMode = if (snap.packageName.contains("cinema", true) || snap.packageName.contains("video", true)) "video" else if (snap.isActive) "audio" else "ambient"
        return JSONObject()
            .put("media_title", snap.title)
            .put("media_artist", snap.artist)
            .put("media_album_name", snap.album)
            .put("media_duration", (snap.durationMs / 1000.0))
            .put("media_position", (snap.positionMs / 1000.0))
            .put("entity_picture", snap.artworkUri)
            .put("media_source", mediaSource)
            .put("visual_mode", visualMode)
            .put("routine_studio_ready", true)
            .put("source", fg)
            .put("volume_level", vol)
            .put("wol_mac", wolMac)
            .put("source_list", JSONArray(sourceList))
    }

    fun publishTelemetry() {
        val cfg = configStore.current
        if (!cfg.mqttConfigured) return
        val base = HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)
        val snap = LauncherNotificationListenerService.media.value
        val fg = foregroundPackageProvider()
        val powerOn = (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
        val maxVol = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val vol = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol
        val sig = "${powerOn}|${snap.state}|${snap.title}|${snap.artist}|${snap.album}|${snap.positionMs / 1000L}|$fg|$vol"
        if (sig == lastSignature) return
        lastSignature = sig

        mqtt.publish("$base/media_player/state", if (!powerOn) "standby" else snap.state, retained = true)
        mqtt.publish("$base/remote/state", if (powerOn) "ON" else "OFF", retained = true)
        mqtt.publish("$base/sensor/foreground_app/state", fg.ifBlank { context.packageName }, retained = true)
        mqtt.publish("$base/binary_sensor/local_adb/state", if (adbConnectedProvider()) "ON" else "OFF", retained = true)
        mqtt.publish("$base/binary_sensor/accessibility/state", if (LauncherAccessibilityService.instance != null) "ON" else "OFF", retained = true)
        val attrs = buildAttributesJson(snap, fg, vol, cfg.wolMac, appPackagesProvider())
        mqtt.publish("$base/media_player/attributes", attrs.toString(), retained = true)
    }

    fun handleMediaCommand(raw: String) {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject().put("action", raw)
        when (val action = obj.optString("action").lowercase()) {
            "play", "pause", "stop", "next", "previous", "play_pause", "seek" ->
                LauncherNotificationListenerService.sendTransportCommand(context, action, obj.optLong("position_ms", 0L))
            "play_media" -> handlePlayMedia(obj)
            "volume_up" -> if (de.faserf.hamqtt.companion.VolumeInputDebouncer.shouldAllow("VOLUME_UP")) audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
            "volume_down" -> if (de.faserf.hamqtt.companion.VolumeInputDebouncer.shouldAllow("VOLUME_DOWN")) audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
            "mute" -> if (de.faserf.hamqtt.companion.VolumeInputDebouncer.shouldAllow("MUTE")) audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            "unmute" -> if (de.faserf.hamqtt.companion.VolumeInputDebouncer.shouldAllow("MUTE")) audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            "volume_set" -> {
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val target = (obj.optDouble("volume", 0.5).coerceIn(0.0, 1.0) * max).toInt()
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            }
            "select_source" -> launchPackage(obj.optString("source"))
        }
        lastSignature = ""
        publishTelemetry()
    }

    private fun handlePlayMedia(obj: JSONObject) {
        val contentId = obj.optString("media_content_id").ifBlank { obj.optString("url") }.trim()
        val contentType = obj.optString("media_content_type").trim().lowercase()
        if (contentId.isBlank()) return
        val deepLink = when {
            contentId.startsWith("faserf-app://") || contentId.startsWith("http://") || contentId.startsWith("https://") -> contentId
            contentType == "movie" || contentType == "tvshow" || contentType == "episode" || contentType == "cinema" ->
                "faserf-app://cinema/play?id=$contentId"
            contentType == "video" || contentType == "youtube" ->
                "faserf-app://video/play?videoId=$contentId"
            contentType == "music" || contentType == "audio" || contentType == "track" ->
                "faserf-app://music?trackId=$contentId"
            else -> "faserf-app://media"
        }
        openDeepLink(deepLink)
    }

    companion object {
        fun resolveMediaSource(packageName: String, foregroundPkg: String): String {
            val probe = packageName.ifBlank { foregroundPkg }.lowercase()
            return when {
                probe.contains("spotify") -> "spotify"
                probe.contains("youtube.tvmusic") || probe.contains("music") -> "music"
                probe.contains("cinema") || probe.contains("jellyfin") -> "cinema"
                probe.contains("video") || probe.contains("youtube") || probe.contains("smarttube") -> "video"
                probe.isBlank() -> "idle"
                else -> probe.substringAfterLast('.')
            }
        }
    }
}
