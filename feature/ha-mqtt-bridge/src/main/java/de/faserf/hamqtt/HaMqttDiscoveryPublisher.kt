// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.os.Build
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.HaMqttDiscovery
import de.faserf.common.MqttClientManager
import org.json.JSONObject

/** Publishes Home Assistant MQTT Auto-Discovery payloads for [HaMqttBridgeService]. */
internal object HaMqttDiscoveryPublisher {
    fun publish(context: Context, cfg: FaserfRuntimeConfig, mqtt: MqttClientManager) {
        val base = HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)
        val avail = HaMqttDiscovery.availabilityTopic(cfg.topicPrefix, cfg.deviceId)
        val ver = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
        }.getOrDefault("1.0.0")
        val dev = HaMqttDiscovery.deviceObject(
            cfg.deviceId,
            cfg.deviceName,
            Build.MANUFACTURER,
            Build.MODEL,
            "Android ${Build.VERSION.RELEASE} / Launcher $ver",
            cfg.wolMac.takeIf { it.isNotBlank() },
            cfg.mediaHubUrl.takeIf { it.isNotBlank() },
        )

        fun pub(component: String, key: String, name: String, extra: JSONObject.() -> Unit) {
            val topic = HaMqttDiscovery.configTopic(component, "${cfg.deviceId}_$key", cfg.discoveryPrefix)
            val body = HaMqttDiscovery.entityConfig(cfg.deviceId, key, name, dev, avail, extra)
            mqtt.publish(topic, body.toString(), retained = true)
        }

        pub("notify", "notify", "TV Notification") { put("command_topic", "$base/notify/command") }
        pub("media_player", "media", "TV Media Player") {
            put("state_topic", "$base/media_player/state")
            put("command_topic", "$base/media_player/command")
            put("json_attributes_topic", "$base/media_player/attributes")
        }
        pub("remote", "remote", "TV Remote") {
            put("state_topic", "$base/remote/state")
            put("command_topic", "$base/remote/command")
        }
        listOf(
            "os" to "Android TV OS Update",
            "launcher" to "Launcher Update",
            "smarttube" to "SmartTube Update",
            "play_store" to "Google Play Store Updates",
        ).forEach { (id, label) ->
            pub("update", "update_$id", label) {
                put("state_topic", "$base/update/$id/state")
                put("command_topic", "$base/update/$id/install")
                put("payload_install", "INSTALL")
            }
        }
        pub("text", "home_banner", "Home Screen Banner") {
            put("state_topic", "$base/text/home_banner/state")
            put("command_topic", "$base/text/home_banner/set")
        }
        listOf(
            "check_updates" to "Check Updates",
            "screensaver" to "Start Screensaver",
            "backup" to "Backup Launcher",
            "restore" to "Restore Launcher",
        ).forEach { (k, lbl) ->
            pub("button", k, lbl) { put("command_topic", "$base/button/$k/press") }
        }
        pub("sensor", "foreground_app", "Foreground App") { put("state_topic", "$base/sensor/foreground_app/state") }
        pub("binary_sensor", "local_adb", "Local ADB Loopback") { put("state_topic", "$base/binary_sensor/local_adb/state") }
        pub("binary_sensor", "accessibility", "Accessibility Service") { put("state_topic", "$base/binary_sensor/accessibility/state") }
    }
}
