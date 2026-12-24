// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.omnidesk

import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Full REST client covering every endpoint of `gamakay-daemon` (`FaserF/OmniDesk`):
 * Keyboards (RGB, Side LED, Win11 LampArray, TFT Screen, Hall-Effect, Keymaps, Profile, Polling),
 * Monitor Adalight WS2812B & Desk Glow, PC Case LEDs, Logitech HID++, and Windows PC Controls.
 */
class OmniDeskClient(
    private val baseUrlProvider: () -> String = { "http://127.0.0.1:${OmniDeskSidecarManager.DEFAULT_PORT}" },
    private val tokenProvider: () -> String = { "" },
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .writeTimeout(4, TimeUnit.SECONDS)
        .build(),
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    @Volatile var lastError: String = ""
        private set

    private fun buildRequest(path: String): Request.Builder {
        val url = baseUrlProvider().trimEnd('/') + path
        val builder = Request.Builder().url(url)
        val token = tokenProvider().trim()
        if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
        return builder
    }

    private suspend fun getJson(path: String): JSONObject? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(buildRequest(path).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    lastError = "GET $path HTTP ${resp.code}"
                    return@use null
                }
                val raw = resp.body?.string().orEmpty()
                if (raw.isBlank()) JSONObject() else JSONObject(raw)
            }
        }.onFailure { err -> lastError = "GET $path: ${err.message}" }.getOrNull()
    }

    private suspend fun getJsonArray(path: String): JSONArray? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(buildRequest(path).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    lastError = "GET $path HTTP ${resp.code}"
                    return@use null
                }
                val raw = resp.body?.string().orEmpty()
                when {
                    raw.trimStart().startsWith("[") -> JSONArray(raw)
                    raw.isBlank() -> JSONArray()
                    else -> JSONObject(raw).optJSONArray("devices") ?: JSONObject(raw).optJSONArray("keyboards") ?: JSONArray()
                }
            }
        }.onFailure { err -> lastError = "GET $path: ${err.message}" }.getOrNull()
    }

    private suspend fun postJson(path: String, body: JSONObject): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val req = buildRequest(path).post(body.toString().toRequestBody(jsonMedia)).build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    lastError = "POST $path HTTP ${resp.code}"
                    DesktopLog.w(TAG) { lastError }
                    false
                } else {
                    lastError = ""
                    true
                }
            }
        }.onFailure { err ->
            lastError = "POST $path: ${err.message}"
            DesktopLog.w(TAG) { lastError }
        }.getOrDefault(false)
    }

    // --- Status & Devices ---
    suspend fun fetchFullStatus(): OmniDeskStatus {
        val status = getJson("/api/status") ?: return OmniDeskStatus(daemonOnline = false)
        val devicesArr = getJsonArray("/api/devices") ?: JSONArray()
        val keyboards = buildList {
            for (i in 0 until devicesArr.length()) {
                devicesArr.optJSONObject(i)?.let(KeyboardDeviceInfo::fromJson)?.let(::add)
            }
        }
        val ambi = getJson("/api/ambilight/status")?.let(MonitorAmbilightStatus::fromJson) ?: MonitorAmbilightStatus()
        val logi = getJson("/api/logitech/status")?.let(LogitechMouseStatus::fromJson) ?: LogitechMouseStatus()
        val pc = status.optJSONObject("pc")?.let(WindowsPcTelemetry::fromJson) ?: WindowsPcTelemetry()
        return OmniDeskStatus(
            daemonOnline = true,
            lightingMode = OmniDeskLightingMode.fromId(status.optString("lighting_mode")),
            activeProfile = status.optInt("active_profile", 0),
            pollingHz = status.optInt("polling_hz", 8000),
            keyboards = keyboards,
            ambilight = ambi,
            logitech = logi,
            pc = pc,
        )
    }

    suspend fun listSerialPorts(): List<String> {
        val arr = getJsonArray("/api/serial_ports") ?: return emptyList()
        return buildList { for (i in 0 until arr.length()) add(arr.optString(i)) }.filter { it.isNotBlank() }
    }

    // --- Keyboard Lighting, Profile, Polling, Hall Effect & TFT Screen ---
    suspend fun setLightingSource(mode: OmniDeskLightingMode): Boolean =
        postJson("/api/lighting/source", JSONObject().put("mode", mode.id))

    suspend fun setMainLight(effect: String, colorHex: String, brightness: Int, speed: Int = 3): Boolean =
        postJson("/api/lighting/main", JSONObject().put("effect", effect).put("color", colorHex).put("brightness", brightness.coerceIn(0, 100)).put("speed", speed))

    suspend fun setSideLight(effect: String, colorHex: String, brightness: Int): Boolean =
        postJson("/api/lighting/side", JSONObject().put("effect", effect).put("color", colorHex).put("brightness", brightness.coerceIn(0, 100)))

    suspend fun setZoneOverlay(overlayId: Int, zone: String, colorHex: String, effect: String = "pulse", ttlSec: Int = 10): Boolean =
        postJson("/api/lighting/overlay", JSONObject().put("overlay_id", overlayId).put("zone", zone).put("color", colorHex).put("effect", effect).put("ttl_sec", ttlSec))

    suspend fun toggleAllLights(on: Boolean): Boolean =
        postJson("/api/lighting/toggle_all", JSONObject().put("on", on))

    suspend fun setProfile(profileIndex: Int): Boolean =
        postJson("/api/profile", JSONObject().put("profile", profileIndex.coerceIn(0, 3)))

    suspend fun setPollingRate(hz: Int): Boolean =
        postJson("/api/polling", JSONObject().put("hz", hz))

    suspend fun setHallEffectConfig(cfg: HallEffectConfig): Boolean =
        postJson("/api/he/config", cfg.toJson())

    suspend fun bindKeyAction(profile: Int, fnLayer: Boolean, matrixSlot: Int, actionJson: JSONObject): Boolean =
        postJson("/api/keymap/bind", JSONObject().put("profile", profile).put("fn_layer", fnLayer).put("matrix_slot", matrixSlot).put("assignment", actionJson))

    suspend fun pushScreenCard(title: String, message: String, accentHex: String = "#38BDF8", ttlSec: Int = 15): Boolean =
        postJson("/api/screen/card", JSONObject().put("title", title).put("message", message).put("color", accentHex).put("ttl_sec", ttlSec))

    suspend fun setScreenLiveCard(theme: String, orientation: String = "normal"): Boolean =
        postJson("/api/screen/live_card", JSONObject().put("theme", theme).put("orientation", orientation))

    suspend fun syncScreenClock(): Boolean = postJson("/api/screen/sync_clock", JSONObject())
    suspend fun resetScreenClock(): Boolean = postJson("/api/screen/reset_clock", JSONObject())
    suspend fun setScreenDateFormat(format: String): Boolean =
        postJson("/api/screen/date_format", JSONObject().put("format", format))

    // --- Monitor Adalight WS2812B & Desk Glow ---
    suspend fun setMonitorAmbilightPower(power: Boolean): Boolean =
        postJson("/api/ambilight/power", JSONObject().put("power", power))

    suspend fun setMonitorAmbilightMode(mode: String): Boolean =
        postJson("/api/ambilight/mode", JSONObject().put("mode", mode))

    suspend fun setMonitorDeskGlow(enabled: Boolean): Boolean =
        postJson("/api/ambilight/desk_glow", JSONObject().put("enabled", enabled))

    suspend fun setMonitorAmbilightTuning(brightness: Int? = null, gamma: Float? = null, smoothness: Int? = null, blackBarRemoval: Boolean? = null): Boolean =
        postJson("/api/ambilight/tuning", JSONObject().apply {
            brightness?.let { put("brightness", it.coerceIn(0, 100)) }
            gamma?.let { put("gamma", it.toDouble()) }
            smoothness?.let { put("smoothness", it.coerceIn(0, 100)) }
            blackBarRemoval?.let { put("black_bar_removal", it) }
        })

    suspend fun setMonitorAmbilightColor(colorHex: String, brightness: Int? = null): Boolean =
        postJson("/api/ambilight/color", JSONObject().put("color", colorHex).apply { brightness?.let { put("brightness", it) } })

    suspend fun setMonitorAmbilightStandby(mode: String, colorHex: String, brightness: Int): Boolean =
        postJson("/api/ambilight/standby", JSONObject().put("mode", mode).put("color", colorHex).put("brightness", brightness.coerceIn(0, 100)))

    suspend fun setMonitorAmbilightSchedule(daylightAuto: Boolean): Boolean =
        postJson("/api/ambilight/schedule", JSONObject().put("daylight_auto_schedule", daylightAuto))

    suspend fun identifyMonitorStrip(): Boolean = postJson("/api/ambilight/identify", JSONObject())
    suspend fun notifyMonitorStrip(colorHex: String, durationSec: Int = 3, topOnly: Boolean = false): Boolean =
        postJson("/api/ambilight/notify", JSONObject().put("color", colorHex).put("duration_sec", durationSec).put("top_only", topOnly))

    // --- Logitech HID++ ---
    suspend fun setLogitechDpi(dpi: Int): Boolean =
        postJson("/api/logitech/dpi", JSONObject().put("dpi", dpi.coerceIn(200, 4000)))

    suspend fun setLogitechSmartShift(mode: String, sensitivity: Int? = null): Boolean =
        postJson("/api/logitech/smartshift", JSONObject().put("mode", mode).apply { sensitivity?.let { put("sensitivity", it) } })

    suspend fun setLogitechScrollInversion(inverted: Boolean): Boolean =
        postJson("/api/logitech/scroll_inversion", JSONObject().put("inverted", inverted))

    suspend fun setLogitechLed(on: Boolean, colorHex: String = "#00E5FF", brightness: Int = 100): Boolean =
        postJson("/api/logitech/led", JSONObject().put("on", on).put("color", colorHex).put("brightness", brightness.coerceIn(0, 100)))

    // --- Windows PC Case LEDs & Power/Media Actions ---
    suspend fun setPcCaseLight(power: Boolean, colorHex: String? = null, sync: Boolean? = null): Boolean =
        postJson("/api/pc/case_light", JSONObject().put("power", power).apply {
            colorHex?.let { put("color", it) }
            sync?.let { put("sync", it) }
        })

    suspend fun sendPcAction(action: String): Boolean {
        if (postJson("/api/pc/action", JSONObject().put("action", action))) return true
        return executeFallbackPcAction(action)
    }

    private fun executeFallbackPcAction(action: String): Boolean {
        val os = System.getProperty("os.name").orEmpty()
        if (!os.startsWith("Windows", ignoreCase = true)) return false
        return runCatching {
            val cmd = when (action.lowercase()) {
                "lock" -> listOf("rundll32.exe", "user32.dll,LockWorkStation")
                "sleep" -> listOf("rundll32.exe", "powrprof.dll,SetSuspendState", "0,1,0")
                "restart" -> listOf("shutdown", "/r", "/t", "5")
                "shutdown" -> listOf("shutdown", "/s", "/t", "5")
                else -> return false
            }
            ProcessBuilder(cmd).start()
            true
        }.onFailure { err -> DesktopLog.w(TAG, err) { "Fallback PC action '$action' failed" } }.getOrDefault(false)
    }

    companion object {
        private const val TAG = "OmniDeskClient"
    }
}
