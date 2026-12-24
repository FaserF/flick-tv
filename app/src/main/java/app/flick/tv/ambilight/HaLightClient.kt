package app.flick.tv.ambilight

import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class LightSnapshot(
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
 * Lightweight Home Assistant REST client dedicated to Ambilight light reads, batched `turn_on`,
 * and lossless snapshot restoration. Uses a single-thread dispatcher so HA calls stay strictly ordered.
 */
class HaLightClient(private val configStore: EcosystemConfigStore) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val singleThread = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ambilight-ha").apply { isDaemon = true }
    }
    private val dispatcher = singleThread.asCoroutineDispatcher()
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .writeTimeout(6, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var lastTimeoutWarnMs: Long = 0L

    @Volatile
    var lastError: String = ""
        private set

    private fun auth(): Pair<String, String>? {
        val cfg = configStore.current
        val base = cfg.haUrl.trimEnd('/')
        val token = cfg.haToken.trim()
        if (base.isBlank() || token.isBlank()) {
            lastError = "Home Assistant URL or token missing"
            return null
        }
        return base to token
    }

    suspend fun getState(entityId: String, quiet404: Boolean = false): LightSnapshot? = withContext(dispatcher) {
        val (base, token) = auth() ?: return@withContext null
        runCatching {
            val req = Request.Builder()
                .url("$base/api/states/$entityId")
                .header("Authorization", "Bearer $token")
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    lastError = "GET $entityId HTTP ${resp.code}"
                    if (resp.code == 404 && (quiet404 || entityId.contains("_segment_"))) {
                        FaserfLogger.d("Ambilight", lastError)
                    } else {
                        FaserfLogger.w("Ambilight", lastError)
                    }
                    return@use null
                }
                val obj = JSONObject(resp.body?.string().orEmpty())
                val state = obj.optString("state")
                val attrs = obj.optJSONObject("attributes") ?: JSONObject()
                val rgb = attrs.optJSONArray("rgb_color")?.takeIf { it.length() >= 3 }?.let {
                    RgbColor(it.optInt(0), it.optInt(1), it.optInt(2))
                }
                val hs = attrs.optJSONArray("hs_color")?.takeIf { it.length() >= 2 }?.let {
                    HsColor(it.optDouble(0).toFloat(), it.optDouble(1).toFloat())
                }
                LightSnapshot(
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
        }.onFailure { err ->
            lastError = "GET $entityId error: ${err.message}"
            if (quiet404 || entityId.contains("_segment_")) {
                FaserfLogger.d("Ambilight", lastError)
            } else {
                logRateLimitedWarn(lastError)
            }
        }.getOrNull()
    }

    /** Sends `light.turn_on` with color and optional brightness_pct atomically. */
    suspend fun setColor(
        entities: List<String>,
        color: RgbColor,
        transitionSeconds: Double? = null,
        brightnessPct: Int? = null,
    ): Boolean = withContext(dispatcher) {
        if (entities.isEmpty()) return@withContext true
        val payload = JSONObject().apply {
            put("entity_id", JSONArray(entities))
            put("rgb_color", JSONArray(listOf(color.r.coerceIn(0, 255), color.g.coerceIn(0, 255), color.b.coerceIn(0, 255))))
            brightnessPct?.let { put("brightness_pct", it.coerceIn(1, 100)) }
            if (transitionSeconds != null && transitionSeconds > 0.0) put("transition", transitionSeconds)
        }
        postTurnOn(payload)
    }

    suspend fun restore(snapshot: LightSnapshot): Boolean = withContext(dispatcher) {
        if (!snapshot.isOn) {
            return@withContext postService(
                "light",
                "turn_off",
                JSONObject().put("entity_id", snapshot.entityId).put("transition", 1.5),
            )
        }
        val payload = JSONObject().apply {
            put("entity_id", snapshot.entityId)
            snapshot.brightness?.let { put("brightness", it.coerceIn(1, 255)) }
            when {
                !snapshot.effect.isNullOrBlank() -> put("effect", snapshot.effect)
                snapshot.colorMode == "color_temp" && snapshot.colorTempKelvin != null ->
                    put("color_temp_kelvin", snapshot.colorTempKelvin)
                snapshot.rgbColor != null -> put(
                    "rgb_color",
                    JSONArray(listOf(snapshot.rgbColor.r, snapshot.rgbColor.g, snapshot.rgbColor.b)),
                )
                snapshot.hsColor != null -> put(
                    "hs_color",
                    JSONArray(listOf(snapshot.hsColor.hue.toDouble(), snapshot.hsColor.saturation.toDouble())),
                )
                snapshot.colorTempKelvin != null -> put("color_temp_kelvin", snapshot.colorTempKelvin)
            }
        }
        postTurnOn(payload)
    }

    private fun postTurnOn(payload: JSONObject): Boolean = postService("light", "turn_on", payload)

    /** Sets Adaptive Lighting manual_control so HA never overwrites Launcher/user colors. */
    suspend fun setAdaptiveLightingManualControl(
        switchEntity: String,
        lights: List<String>,
        manualControl: Boolean,
    ): Boolean = withContext(dispatcher) {
        if (switchEntity.isBlank() || lights.isEmpty()) return@withContext true
        val payload = JSONObject().apply {
            put("entity_id", switchEntity)
            put("lights", JSONArray(lights))
            put("manual_control", manualControl)
        }
        postService("adaptive_lighting", "set_manual_control", payload)
    }

    /** Sends an explicit `light.turn_on` with optional brightness (%), RGB, or Kelvin color temperature. */
    suspend fun setLightState(
        entityId: String,
        brightnessPct: Int? = null,
        rgb: RgbColor? = null,
        colorTempKelvin: Int? = null,
        transitionSeconds: Double? = null,
    ): Boolean = withContext(dispatcher) {
        val payload = JSONObject().apply {
            put("entity_id", entityId)
            brightnessPct?.let { put("brightness_pct", it.coerceIn(1, 100)) }
            when {
                colorTempKelvin != null -> put("color_temp_kelvin", colorTempKelvin.coerceIn(2000, 6500))
                rgb != null -> put(
                    "rgb_color",
                    JSONArray(listOf(rgb.r.coerceIn(0, 255), rgb.g.coerceIn(0, 255), rgb.b.coerceIn(0, 255))),
                )
            }
            if (transitionSeconds != null && transitionSeconds > 0.0) put("transition", transitionSeconds)
        }
        postService("light", "turn_on", payload)
    }

    /** Turns a HA light off with optional transition. */
    suspend fun turnOffLight(entityId: String, transitionSeconds: Double? = null): Boolean = withContext(dispatcher) {
        val payload = JSONObject().apply {
            put("entity_id", entityId)
            if (transitionSeconds != null && transitionSeconds > 0.0) put("transition", transitionSeconds)
        }
        postService("light", "turn_off", payload)
    }

    /** Sets `input_boolean.<id>` safely (quietly ignored if helper does not exist). */
    suspend fun setInputBoolean(entityId: String, turnOn: Boolean): Boolean = withContext(dispatcher) {
        if (entityId.isBlank()) return@withContext true
        postService("input_boolean", if (turnOn) "turn_on" else "turn_off", JSONObject().put("entity_id", entityId))
    }

    /** Queries HA `binary_sensor.dark_outside`, falling back to local evening/night hours. */
    suspend fun isDarkOutside(): Boolean = withContext(dispatcher) {
        val (base, token) = auth() ?: return@withContext isEveningFallback()
        runCatching {
            val req = Request.Builder()
                .url("$base/api/states/binary_sensor.dark_outside")
                .header("Authorization", "Bearer $token")
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use isEveningFallback()
                JSONObject(resp.body?.string().orEmpty()).optString("state").equals("on", ignoreCase = true)
            }
        }.getOrElse { isEveningFallback() }
    }

    /** Queries HA sleep mode helper, falling back to local late-night hours (22:30..06:00). */
    suspend fun isSleepModeActive(): Boolean = withContext(dispatcher) {
        val (base, token) = auth() ?: return@withContext isNightFallback()
        runCatching {
            val req = Request.Builder()
                .url("$base/api/states/input_boolean.sleep_mode_active")
                .header("Authorization", "Bearer $token")
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use isNightFallback()
                val on = JSONObject(resp.body?.string().orEmpty()).optString("state").equals("on", ignoreCase = true)
                on || isNightFallback()
            }
        }.getOrElse { isNightFallback() }
    }

    private fun isEveningFallback(): Boolean {
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return hour >= 18 || hour < 7
    }

    private fun isNightFallback(): Boolean {
        val cal = java.util.Calendar.getInstance()
        return de.faserf.ambilight.DynamicBrightnessEngine.isNightHour(
            cal.get(java.util.Calendar.HOUR_OF_DAY),
            cal.get(java.util.Calendar.MINUTE),
        )
    }

    /** Turns a HA switch entity on/off. */
    suspend fun setSwitch(entityId: String, turnOn: Boolean): Boolean = withContext(dispatcher) {
        val payload = JSONObject().apply { put("entity_id", entityId) }
        postService("switch", if (turnOn) "turn_on" else "turn_off", payload)
    }

    /** Invokes `script.apply_smart_lighting_context` on Home Assistant. */
    suspend fun callLightingContext(
        room: String,
        mode: String,
        transitionSeconds: Int = 3,
        forceOverride: Boolean = true,
    ): Boolean = withContext(dispatcher) {
        val payload = JSONObject().apply {
            put("room", room)
            put("mode", mode)
            put("transition", transitionSeconds)
            put("force_override", forceOverride)
        }
        postService("script", "apply_smart_lighting_context", payload)
    }

    private fun postService(domain: String, service: String, payload: JSONObject): Boolean {
        val (base, token) = auth() ?: return false
        return runCatching {
            val req = Request.Builder()
                .url("$base/api/services/$domain/$service")
                .header("Authorization", "Bearer $token")
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    lastError = "POST $domain.$service HTTP ${resp.code}"
                    FaserfLogger.w("Ambilight", "$lastError body=${resp.body?.string()?.take(160)}")
                    false
                } else {
                    lastError = ""
                    true
                }
            }
        }.onFailure { err ->
            lastError = "POST $domain.$service error: ${err.message}"
            logRateLimitedWarn(lastError)
        }.getOrDefault(false)
    }

    private fun logRateLimitedWarn(msg: String) {
        val now = System.currentTimeMillis()
        if (now - lastTimeoutWarnMs >= 5 * 60_000L) {
            lastTimeoutWarnMs = now
            FaserfLogger.w("Ambilight", msg)
        } else {
            FaserfLogger.d("Ambilight", msg)
        }
    }

    fun close() {
        runCatching { singleThread.shutdown() }
    }
}
