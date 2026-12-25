// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import de.faserf.automation.ActionSpec
import de.faserf.automation.ActionStepResult
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.HaMqttDiscovery
import de.faserf.common.MqttClientManager
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * Real Home Assistant REST API & network-wait executor for [AutomationRuntimeBridge].
 * Calls `POST /api/services/{domain}/{service}` and `POST /api/events/{eventType}` directly
 * with numeric/boolean JSON coercion and retry backoff after Airplane Mode disable.
 */
object AutomationHaExecutor {
    private const val TAG = "AutoHaExec"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val httpClient = FaserfHttpPool.client(connectTimeoutMs = 5_000, readTimeoutMs = 15_000)

    internal fun buildServicePayload(targetDevice: String, data: Map<String, String>): JSONObject = JSONObject().apply {
        val entities = targetDevice.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (entities.size == 1) {
            put("entity_id", entities.first())
        } else if (entities.size > 1) {
            put("entity_id", JSONArray(entities))
        }
        data.forEach { (k, raw) ->
            put(k, coerceJsonValue(raw))
        }
    }

    internal fun coerceJsonValue(raw: String): Any {
        val trimmed = raw.trim()
        if (trimmed.equals("true", ignoreCase = true)) return true
        if (trimmed.equals("false", ignoreCase = true)) return false
        trimmed.toIntOrNull()?.let { return it }
        trimmed.toDoubleOrNull()?.let { return it }
        return raw
    }

    suspend fun executeHaServiceCall(
        spec: ActionSpec.HaServiceCall,
        configStore: EcosystemConfigStore?,
        mqttClient: MqttClientManager?,
    ): ActionStepResult {
        if (spec.telegramApprovalRequired) {
            return ActionStepResult("ha:${spec.domain}.${spec.service}", false, "Telegram approval required", gatedByTelegram = true)
        }
        if (spec.domain.isBlank() || spec.service.isBlank()) {
            return ActionStepResult("ha:invalid", false, "Domain/service missing")
        }
        val payload = buildServicePayload(spec.targetDevice, spec.data)
        if (!payload.has("entity_id") && spec.domain !in setOf("notify", "persistent_notification", "homeassistant")) {
            return ActionStepResult("ha:${spec.domain}.${spec.service}", false, "No entity configured")
        }
        val cfg = configStore?.current ?: return ActionStepResult("ha", false, "Config missing")
        val restResult = if (cfg.haUrl.isNotBlank() && cfg.haToken.isNotBlank()) {
            postHaWithRetry(cfg, "/api/services/${spec.domain}/${spec.service}", payload)
        } else null
        val mqttOk = publishMqttMirror(cfg, mqttClient, spec, payload)
        return when {
            restResult?.isSuccess == true -> ActionStepResult("ha:${spec.domain}.${spec.service}", true, "HTTP ${restResult.getOrNull()}")
            restResult != null -> ActionStepResult("ha:${spec.domain}.${spec.service}", mqttOk, restResult.exceptionOrNull()?.message.orEmpty())
            else -> ActionStepResult("ha:${spec.domain}.${spec.service}", mqttOk, if (mqttOk) "mqtt" else "HA not configured")
        }
    }

    suspend fun executeHaEventFire(
        spec: ActionSpec.HaEventFire,
        configStore: EcosystemConfigStore?,
    ): ActionStepResult {
        if (spec.eventType.isBlank()) return ActionStepResult("ha_event", false, "Event type missing")
        val cfg = configStore?.current ?: return ActionStepResult("ha_event", false, "Config missing")
        if (cfg.haUrl.isBlank() || cfg.haToken.isBlank()) {
            return ActionStepResult("ha_event:${spec.eventType}", false, "HA not configured")
        }
        val body = JSONObject().apply {
            spec.data.forEach { (k, v) -> put(k, coerceJsonValue(v)) }
        }
        val res = postHaWithRetry(cfg, "/api/events/${spec.eventType}", body)
        return ActionStepResult(
            "ha_event:${spec.eventType}",
            res.isSuccess,
            if (res.isSuccess) "HTTP ${res.getOrNull()}" else res.exceptionOrNull()?.message.orEmpty(),
        )
    }

    suspend fun executeWaitForNetwork(ctx: Context, spec: ActionSpec.WaitForNetwork): ActionStepResult {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return ActionStepResult("wait_net", false, "ConnectivityManager unavailable")
        val maxMs = spec.timeoutSeconds.coerceIn(1, 60) * 1_000L
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start <= maxMs) {
            val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            val hasNet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            val hasWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            if (hasNet && (!spec.requireWifi || hasWifi)) {
                val waited = System.currentTimeMillis() - start
                return ActionStepResult("wait_net", true, "ready in ${waited}ms")
            }
            delay(500L)
        }
        return ActionStepResult("wait_net", false, "timeout after ${spec.timeoutSeconds}s")
    }

    private suspend fun postHaWithRetry(cfg: FaserfRuntimeConfig, path: String, payload: JSONObject): Result<Int> =
        withContext(Dispatchers.IO) {
            val url = "${cfg.haUrl.trimEnd('/')}$path"
            var lastErr: Throwable? = null
            for (attempt in 1..3) {
                try {
                    val req = Request.Builder()
                        .url(url)
                        .addHeader("Authorization", "Bearer ${cfg.haToken}")
                        .post(payload.toString().toRequestBody(JSON_MEDIA))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            return@withContext Result.success(resp.code)
                        }
                        lastErr = IllegalStateException("HTTP ${resp.code}")
                        if (resp.code in 400..499 && resp.code != 408 && resp.code != 429) {
                            return@withContext Result.failure(lastErr!!)
                        }
                    }
                } catch (io: IOException) {
                    lastErr = io
                    FaserfLogger.d(TAG, "HA POST attempt $attempt failed for $path: ${io.message}")
                }
                if (attempt < 3) delay(attempt * 1_200L)
            }
            Result.failure(lastErr ?: IOException("HA request failed"))
        }

    private fun publishMqttMirror(
        cfg: FaserfRuntimeConfig,
        mqttClient: MqttClientManager?,
        spec: ActionSpec.HaServiceCall,
        payload: JSONObject,
    ): Boolean {
        val mqtt = mqttClient ?: return false
        val base = HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)
        val wrapper = JSONObject()
            .put("domain", spec.domain)
            .put("service", spec.service)
            .put("target", spec.targetDevice)
            .put("data", payload)
            .toString()
        return mqtt.publish("$base/automation/service", wrapper, qos = 1, retained = false)
    }
}
