// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.ambilight

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.time.LocalTime
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class HaLightSnapshot(
    val entityId: String,
    val isOn: Boolean,
    val colorMode: String = "",
    val effect: String? = null,
    val brightness: Int? = null,
    val colorTempKelvin: Int? = null,
    val rgbColor: RgbColor? = null,
    val hsColor: HsColor? = null,
)

/**
 * Pure-JVM Home Assistant REST client shared by Android TV and Windows Desktop Ambilight engines.
 * Uses a single-thread dispatcher so state snapshots, color/brightness writes, and restores stay ordered.
 */
class SpatialHaLightClient(
    private val authProvider: () -> Pair<String, String>?,
    private val http: OkHttpClient = sharedHttpClient,
    private val onWarn: (String) -> Unit = {},
) : Closeable {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "spatial-ha-light").apply { isDaemon = true }
    }
    private val dispatcher = executor.asCoroutineDispatcher()

    @Volatile
    var lastError: String = ""
        private set

    private fun resolveAuth(): Pair<String, String>? {
        val pair = authProvider() ?: run {
            lastError = "Home Assistant URL or token missing"
            return null
        }
        val base = pair.first.trim().trimEnd('/')
        val token = pair.second.trim()
        if (base.isBlank() || token.isBlank()) {
            lastError = "Home Assistant URL or token missing"
            return null
        }
        return base to token
    }

    suspend fun getEntityState(entityId: String, quiet404: Boolean = false): JSONObject? = withContext(dispatcher) {
        val (base, token) = resolveAuth() ?: return@withContext null
        runCatching {
            val req = Request.Builder()
                .url("$base/api/states/$entityId")
                .header("Authorization", "Bearer $token")
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    lastError = "GET $entityId HTTP ${resp.code}"
                    if (!(resp.code == 404 && quiet404)) onWarn(lastError)
                    return@use null
                }
                JSONObject(resp.body?.string().orEmpty())
            }
        }.onFailure { err ->
            lastError = "GET $entityId error: ${err.message}"
            if (!quiet404) onWarn(lastError)
        }.getOrNull()
    }

    suspend fun getLightState(entityId: String, quiet404: Boolean = false): HaLightSnapshot? {
        val obj = getEntityState(entityId, quiet404) ?: return null
        val state = obj.optString("state")
        val attrs = obj.optJSONObject("attributes") ?: JSONObject()
        val rgb = attrs.optJSONArray("rgb_color")?.takeIf { it.length() >= 3 }?.let {
            RgbColor(it.optInt(0), it.optInt(1), it.optInt(2))
        }
        val hs = attrs.optJSONArray("hs_color")?.takeIf { it.length() >= 2 }?.let {
            HsColor(it.optDouble(0).toFloat(), it.optDouble(1).toFloat())
        }
        return HaLightSnapshot(
            entityId = entityId,
            isOn = state.equals("on", ignoreCase = true),
            colorMode = attrs.optString("color_mode"),
            effect = attrs.optString("effect").takeIf { it.isNotBlank() && it != "null" },
            brightness = if (attrs.has("brightness") && !attrs.isNull("brightness")) attrs.optInt("brightness") else null,
            colorTempKelvin = if (attrs.has("color_temp_kelvin") && !attrs.isNull("color_temp_kelvin")) {
                attrs.optInt("color_temp_kelvin")
            } else null,
            rgbColor = rgb,
            hsColor = hs,
        )
    }

    /** Atomically updates RGB color and optional brightness_pct on one light entity. */
    suspend fun setColorAndBrightness(
        entityId: String,
        rgb: RgbColor,
        brightnessPct: Int? = null,
        transitionSeconds: Double? = null,
    ): Boolean = withContext(dispatcher) {
        val payload = JSONObject().apply {
            put("entity_id", entityId)
            put("rgb_color", JSONArray(listOf(rgb.r.coerceIn(0, 255), rgb.g.coerceIn(0, 255), rgb.b.coerceIn(0, 255))))
            brightnessPct?.let { put("brightness_pct", it.coerceIn(1, 100)) }
            if (transitionSeconds != null && transitionSeconds > 0.0) put("transition", transitionSeconds)
        }
        postService("light", "turn_on", payload)
    }

    suspend fun turnOffLight(entityId: String, transitionSeconds: Double? = 1.0): Boolean = withContext(dispatcher) {
        val payload = JSONObject().apply {
            put("entity_id", entityId)
            if (transitionSeconds != null && transitionSeconds > 0.0) put("transition", transitionSeconds)
        }
        postService("light", "turn_off", payload)
    }

    suspend fun restore(snapshot: HaLightSnapshot): Boolean = withContext(dispatcher) {
        if (!snapshot.isOn) {
            return@withContext postService("light", "turn_off", JSONObject().put("entity_id", snapshot.entityId).put("transition", 1.5))
        }
        val payload = JSONObject().apply {
            put("entity_id", snapshot.entityId)
            snapshot.brightness?.let { put("brightness", it.coerceIn(1, 255)) }
            when {
                !snapshot.effect.isNullOrBlank() -> put("effect", snapshot.effect)
                snapshot.colorMode == "color_temp" && snapshot.colorTempKelvin != null ->
                    put("color_temp_kelvin", snapshot.colorTempKelvin)
                snapshot.rgbColor != null -> put("rgb_color", JSONArray(listOf(snapshot.rgbColor.r, snapshot.rgbColor.g, snapshot.rgbColor.b)))
                snapshot.hsColor != null -> put("hs_color", JSONArray(listOf(snapshot.hsColor.hue.toDouble(), snapshot.hsColor.saturation.toDouble())))
                snapshot.colorTempKelvin != null -> put("color_temp_kelvin", snapshot.colorTempKelvin)
            }
        }
        postService("light", "turn_on", payload)
    }

    suspend fun setAdaptiveLightingManualControl(
        switchEntity: String,
        lights: List<String>,
        manualControl: Boolean,
    ): Boolean = withContext(dispatcher) {
        if (switchEntity.isBlank() || lights.isEmpty()) return@withContext true
        val payload = JSONObject()
            .put("entity_id", switchEntity)
            .put("lights", JSONArray(lights))
            .put("manual_control", manualControl)
        postService("adaptive_lighting", "set_manual_control", payload, quietError = true)
    }

    /** Sets `input_boolean.<id>` safely (quietly ignored if helper does not exist on the HA server). */
    suspend fun setInputBoolean(entityId: String, turnOn: Boolean): Boolean = withContext(dispatcher) {
        if (entityId.isBlank()) return@withContext true
        val service = if (turnOn) "turn_on" else "turn_off"
        postService("input_boolean", service, JSONObject().put("entity_id", entityId), quietError = true)
    }

    /** Queries a configurable HA darkness binary sensor, falling back to local evening/night hours. */
    suspend fun isDarkOutside(entityId: String = DEFAULT_DARK_SENSOR_ENTITY): Boolean {
        val obj = if (entityId.isNotBlank()) getEntityState(entityId, quiet404 = true) else null
        if (obj != null) return obj.optString("state").equals("on", ignoreCase = true)
        val now = LocalTime.now()
        return now.hour >= 18 || now.hour < 7
    }

    /** Queries a configurable HA sleep mode helper, falling back to local late-night hours. */
    suspend fun isSleepModeActive(entityId: String = DEFAULT_SLEEP_MODE_ENTITY): Boolean {
        val obj = if (entityId.isNotBlank()) getEntityState(entityId, quiet404 = true) else null
        if (obj != null && obj.optString("state").equals("on", ignoreCase = true)) return true
        val now = LocalTime.now()
        return DynamicBrightnessEngine.isNightHour(now.hour, now.minute)
    }

    companion object {
        const val DEFAULT_DARK_SENSOR_ENTITY = "binary_sensor.outdoor_dark"
        const val DEFAULT_SLEEP_MODE_ENTITY = "input_boolean.sleep_mode"
    }

    private fun postService(domain: String, service: String, payload: JSONObject, quietError: Boolean = false): Boolean {
        val (base, token) = resolveAuth() ?: return false
        return runCatching {
            val req = Request.Builder()
                .url("$base/api/services/$domain/$service")
                .header("Authorization", "Bearer $token")
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    lastError = "POST $domain.$service HTTP ${resp.code}"
                    if (!quietError) onWarn(lastError)
                    false
                } else {
                    lastError = ""
                    true
                }
            }
        }.onFailure { err ->
            lastError = "POST $domain.$service error: ${err.message}"
            if (!quietError) onWarn(lastError)
        }.getOrDefault(false)
    }

    override fun close() {
        executor.shutdownNow()
    }

    companion object {
        val sharedBaseHttp: OkHttpClient by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
            OkHttpClient.Builder()
                .connectionPool(okhttp3.ConnectionPool(4, 5, TimeUnit.MINUTES))
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(6, TimeUnit.SECONDS)
                .writeTimeout(6, TimeUnit.SECONDS)
                .build()
        }

        val sharedHttpClient: OkHttpClient get() = sharedBaseHttp
    }
}
