// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.omnidesk

import org.json.JSONArray
import org.json.JSONObject

/** Active lighting owner mode on supported OmniDesk keyboards (e.g. GamaKay TK75 HE V2). */
enum class OmniDeskLightingMode(val id: String, val label: String) {
    WIN11_LAMPARRAY("win11_lamparray", "Win11 Dynamic Lighting"),
    WIN_ACCENT("win_accent", "Windows Accent"),
    SCREEN_AMBILIGHT("screen_ambilight", "Screen Ambilight"),
    AUDIO_RHYTHM("audio_rhythm", "Audio Rhythm"),
    HARDWARE("hardware", "Onboard Firmware"),
    ;

    companion object {
        fun fromId(raw: String?): OmniDeskLightingMode =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: WIN11_LAMPARRAY
    }
}

data class KeyboardDeviceInfo(
    val id: String,
    val modelName: String,
    val firmwareVersion: String = "",
    val connectionMode: String = "",
    val online: Boolean = false,
    val batteryPct: Int? = null,
    val hasRgb: Boolean = true,
    val hasScreen: Boolean = false,
    val hasHallEffect: Boolean = false,
    val hasSideLed: Boolean = false,
    val hasRotaryKnob: Boolean = false,
    val layout: String = "ISO-DE",
) {
    companion object {
        fun fromJson(obj: JSONObject): KeyboardDeviceInfo = KeyboardDeviceInfo(
            id = obj.optString("id"),
            modelName = obj.optString("model_name", "Keyboard"),
            firmwareVersion = obj.optString("firmware_version"),
            connectionMode = obj.optString("connection_mode"),
            online = obj.optBoolean("online", false),
            batteryPct = if (obj.has("battery_pct") && !obj.isNull("battery_pct")) obj.optInt("battery_pct") else null,
            hasRgb = obj.optBoolean("has_rgb", true),
            hasScreen = obj.optBoolean("has_screen", false),
            hasHallEffect = obj.optBoolean("has_hall_effect", false),
            hasSideLed = obj.optBoolean("has_side_led", false),
            hasRotaryKnob = obj.optBoolean("has_rotary_knob", false),
            layout = obj.optString("layout", "ISO-DE"),
        )
    }
}

data class MonitorAmbilightStatus(
    val power: Boolean = false,
    val mode: String = "ambilight",
    val brightness: Int = 80,
    val gamma: Float = 2.2f,
    val smoothness: Int = 50,
    val deskGlow: Boolean = true,
    val blackBarRemoval: Boolean = false,
    val caseSync: Boolean = true,
    val casePower: Boolean = true,
    val standbyMode: String = "off",
    val standbyColor: String = "#FFFFFF",
    val standbyBrightness: Int = 20,
    val daylightAutoSchedule: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("power", power)
        .put("mode", mode)
        .put("brightness", brightness)
        .put("gamma", gamma.toDouble())
        .put("smoothness", smoothness)
        .put("desk_glow", deskGlow)
        .put("black_bar_removal", blackBarRemoval)
        .put("case_sync", caseSync)
        .put("case_power", casePower)
        .put("standby_mode", standbyMode)
        .put("standby_color", standbyColor)
        .put("standby_brightness", standbyBrightness)
        .put("daylight_auto_schedule", daylightAutoSchedule)

    companion object {
        fun fromJson(obj: JSONObject): MonitorAmbilightStatus = MonitorAmbilightStatus(
            power = obj.optBoolean("power", false),
            mode = obj.optString("mode", "ambilight"),
            brightness = obj.optInt("brightness", 80),
            gamma = obj.optDouble("gamma", 2.2).toFloat(),
            smoothness = obj.optInt("smoothness", 50),
            deskGlow = obj.optBoolean("desk_glow", true),
            blackBarRemoval = obj.optBoolean("black_bar_removal", false),
            caseSync = obj.optBoolean("case_sync", true),
            casePower = obj.optBoolean("case_power", true),
            standbyMode = obj.optString("standby_mode", "off"),
            standbyColor = obj.optString("standby_color", "#FFFFFF"),
            standbyBrightness = obj.optInt("standby_brightness", 20),
            daylightAutoSchedule = obj.optBoolean("daylight_auto_schedule", false),
        )
    }
}

data class LogitechMouseStatus(
    val name: String = "Logitech Mouse",
    val online: Boolean = false,
    val batteryPct: Int = 0,
    val isCharging: Boolean = false,
    val currentDpi: Int = 1000,
    val minDpi: Int = 200,
    val maxDpi: Int = 4000,
    val smartShiftMode: String = "Ratchet",
    val smartShiftSensitivity: Int = 10,
    val scrollInverted: Boolean = false,
    val ledOn: Boolean = false,
    val ledColor: String = "#00E5FF",
    val ledRgbSupported: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("name", name)
        .put("online", online)
        .put("battery_pct", batteryPct)
        .put("is_charging", isCharging)
        .put("current_dpi", currentDpi)
        .put("smartshift_mode", smartShiftMode)
        .put("smartshift_sensitivity", smartShiftSensitivity)
        .put("scroll_inverted", scrollInverted)
        .put("led_on", ledOn)
        .put("led_color", ledColor)
        .put("led_rgb_supported", ledRgbSupported)

    companion object {
        fun fromJson(obj: JSONObject): LogitechMouseStatus = LogitechMouseStatus(
            name = obj.optString("name", "Logitech Mouse"),
            online = obj.optBoolean("online", false),
            batteryPct = obj.optInt("battery_pct", 0),
            isCharging = obj.optBoolean("is_charging", false),
            currentDpi = obj.optInt("current_dpi", 1000),
            minDpi = obj.optInt("min_dpi", 200),
            maxDpi = obj.optInt("max_dpi", 4000),
            smartShiftMode = obj.optString("smartshift_mode", "Ratchet"),
            smartShiftSensitivity = obj.optInt("smartshift_sensitivity", 10),
            scrollInverted = obj.optBoolean("scroll_inverted", false),
            ledOn = obj.optBoolean("led_on", false),
            ledColor = obj.optString("led_color", "#00E5FF"),
            ledRgbSupported = obj.optBoolean("led_rgb_supported", false),
        )
    }
}

data class WindowsPcTelemetry(
    val cpuUsagePct: Float = 0f,
    val ramUsagePct: Float = 0f,
    val diskFreeGb: Float = 0f,
    val gpuTempC: Float? = null,
    val gpuPowerW: Float? = null,
    val activeWindow: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("cpu_usage_pct", cpuUsagePct.toDouble())
        .put("ram_usage_pct", ramUsagePct.toDouble())
        .put("disk_free_gb", diskFreeGb.toDouble())
        .put("active_window", activeWindow)
        .apply {
            gpuTempC?.let { put("gpu_temp_c", it.toDouble()) }
            gpuPowerW?.let { put("gpu_power_w", it.toDouble()) }
        }

    companion object {
        fun fromJson(obj: JSONObject): WindowsPcTelemetry = WindowsPcTelemetry(
            cpuUsagePct = obj.optDouble("cpu_usage_pct", 0.0).toFloat(),
            ramUsagePct = obj.optDouble("ram_usage_pct", 0.0).toFloat(),
            diskFreeGb = obj.optDouble("disk_free_gb", 0.0).toFloat(),
            gpuTempC = if (obj.has("gpu_temp_c") && !obj.isNull("gpu_temp_c")) obj.optDouble("gpu_temp_c").toFloat() else null,
            gpuPowerW = if (obj.has("gpu_power_w") && !obj.isNull("gpu_power_w")) obj.optDouble("gpu_power_w").toFloat() else null,
            activeWindow = obj.optString("active_window", ""),
        )
    }
}

data class HallEffectConfig(
    val actuationMm: Float = 1.6f,
    val rapidTriggerEnabled: Boolean = false,
    val rapidTriggerPressMm: Float = 0.2f,
    val rapidTriggerReleaseMm: Float = 0.2f,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("actuation_mm", actuationMm.toDouble())
        .put("rapid_trigger", rapidTriggerEnabled)
        .put("press_mm", rapidTriggerPressMm.toDouble())
        .put("release_mm", rapidTriggerReleaseMm.toDouble())
}

data class OmniDeskStatus(
    val daemonOnline: Boolean = false,
    val lightingMode: OmniDeskLightingMode = OmniDeskLightingMode.WIN11_LAMPARRAY,
    val activeProfile: Int = 0,
    val pollingHz: Int = 8000,
    val keyboards: List<KeyboardDeviceInfo> = emptyList(),
    val ambilight: MonitorAmbilightStatus = MonitorAmbilightStatus(),
    val logitech: LogitechMouseStatus = LogitechMouseStatus(),
    val pc: WindowsPcTelemetry = WindowsPcTelemetry(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("daemon_online", daemonOnline)
        .put("lighting_mode", lightingMode.id)
        .put("active_profile", activeProfile)
        .put("polling_hz", pollingHz)
        .put("ambilight", ambilight.toJson())
        .put("logitech", logitech.toJson())
        .put("pc", pc.toJson())
        .put(
            "keyboards",
            JSONArray().apply {
                keyboards.forEach { k ->
                    put(
                        JSONObject()
                            .put("id", k.id)
                            .put("model_name", k.modelName)
                            .put("online", k.online)
                            .put("battery_pct", k.batteryPct)
                            .put("has_screen", k.hasScreen)
                            .put("has_hall_effect", k.hasHallEffect),
                    )
                }
            },
        )
}
