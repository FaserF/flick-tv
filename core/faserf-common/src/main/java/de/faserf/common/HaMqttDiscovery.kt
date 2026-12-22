package de.faserf.common

import org.json.JSONArray
import org.json.JSONObject

/**
 * Shared HA MQTT Auto-Discovery topic & payload builder matching
 * `repo-template` v8 `shared/ecosystem/mqtt-discovery-spec.json`.
 */
object HaMqttDiscovery {
    fun baseTopic(topicPrefix: String, deviceId: String): String {
        val prefix = topicPrefix.trim().trim('/').ifEmpty { "faserf" }
        return "$prefix/device/$deviceId"
    }

    fun availabilityTopic(topicPrefix: String, deviceId: String): String =
        "${baseTopic(topicPrefix, deviceId)}/availability"

    fun configTopic(component: String, objectId: String, discoveryPrefix: String = "homeassistant"): String {
        val prefix = discoveryPrefix.trim().trim('/').ifEmpty { "homeassistant" }
        return "$prefix/$component/$objectId/config"
    }

    fun deviceObject(
        deviceId: String,
        name: String,
        manufacturer: String,
        model: String,
        swVersion: String,
        macAddress: String? = null,
        configurationUrl: String? = null,
    ): JSONObject = JSONObject().apply {
        put("identifiers", JSONArray().put(deviceId))
        put("name", name)
        put("manufacturer", manufacturer)
        put("model", model)
        put("sw_version", swVersion)
        if (!macAddress.isNullOrBlank()) {
            put("connections", JSONArray().put(JSONArray().put("mac").put(macAddress.lowercase())))
        }
        if (!configurationUrl.isNullOrBlank()) {
            put("configuration_url", configurationUrl)
        }
    }

    fun entityConfig(
        deviceId: String,
        entityKey: String,
        name: String,
        device: JSONObject,
        availabilityTopic: String,
        extra: JSONObject.() -> Unit,
    ): JSONObject = JSONObject().apply {
        put("name", name)
        put("unique_id", "${deviceId}_$entityKey")
        put("availability_topic", availabilityTopic)
        put("payload_available", "online")
        put("payload_not_available", "offline")
        put("device", device)
        extra()
    }
}
