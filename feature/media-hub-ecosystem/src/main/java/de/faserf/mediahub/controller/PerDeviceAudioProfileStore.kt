// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import org.json.JSONArray
import org.json.JSONObject

enum class AudioOutputRoute(val wireName: String, val label: String) {
    WIRED("wired", "Wired"),
    BLUETOOTH("bluetooth", "Bluetooth"),
    USB_DAC("usb_dac", "USB DAC"),
    HDMI_TV("hdmi_tv", "HDMI / TV"),
    SPEAKER("speaker", "Speaker"),
}

data class PerDeviceAudioProfile(
    val route: AudioOutputRoute,
    val eqGainsDb: List<Float> = List(10) { 0f },
    val lufsTarget: Int = -14,
    val speedRate: Float = 1.0f,
    val pitchSemitones: Float = 0f,
)

/**
 * Persists independent Audio Lab DSP profiles (10-band EQ/AutoEQ, LUFS target, speed, pitch)
 * per connected audio output route, plus pure lossless/spectral badge formatting.
 */
object PerDeviceAudioProfileStore {
    private const val PREFS_NAME = "faserf_audio_device_profiles_v1"

    fun detectActiveRoute(context: Context): AudioOutputRoute {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return AudioOutputRoute.SPEAKER
        val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return when {
            devices.any { it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE } ->
                AudioOutputRoute.USB_DAC
            devices.any { it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET } ->
                AudioOutputRoute.WIRED
            devices.any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
            } -> AudioOutputRoute.BLUETOOTH
            devices.any { it.type == AudioDeviceInfo.TYPE_HDMI || it.type == AudioDeviceInfo.TYPE_HDMI_ARC || it.type == AudioDeviceInfo.TYPE_HDMI_EARC } ->
                AudioOutputRoute.HDMI_TV
            else -> AudioOutputRoute.SPEAKER
        }
    }

    fun saveProfile(context: Context, route: AudioOutputRoute, cfg: AudioLabDspConfig) {
        val arr = JSONArray()
        cfg.bands.take(10).forEach { arr.put(it.gainDb.toDouble()) }
        val json = JSONObject()
            .put("eq", arr)
            .put("lufs", cfg.lufsTarget)
            .put("speed", cfg.speedRate.toDouble())
            .put("pitch", cfg.pitchSemitones.toDouble())
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(route.wireName, json.toString())
            .apply()
    }

    fun loadProfile(context: Context, route: AudioOutputRoute): PerDeviceAudioProfile? {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(route.wireName, null) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            val eqArr = obj.optJSONArray("eq")
            val gains = List(10) { idx -> eqArr?.optDouble(idx, 0.0)?.toFloat() ?: 0f }
            PerDeviceAudioProfile(
                route = route,
                eqGainsDb = gains,
                lufsTarget = obj.optInt("lufs", -14),
                speedRate = obj.optDouble("speed", 1.0).toFloat().coerceIn(0.5f, 2.0f),
                pitchSemitones = obj.optDouble("pitch", 0.0).toFloat().coerceIn(-12f, 12f),
            )
        }.getOrNull()
    }

    /** Formats a live lossless / spectral verification badge string for UI overlays. */
    fun formatSpectralBadge(report: SpectralReport, codecBadge: String): String {
        val base = when (report.verdict) {
            SpectralVerdict.HIGH_RES_VERIFIED -> "Hi-Res Verified"
            SpectralVerdict.LOSSLESS_VERIFIED -> "Lossless Verified"
            SpectralVerdict.UPSAMPLED_LOSSY_WARNING -> "Upsampled Warning"
            SpectralVerdict.UNKNOWN -> when {
                codecBadge.contains("FLAC", true) || codecBadge.contains("ALAC", true) || codecBadge.contains("WAV", true) ->
                    "16-bit Lossless"
                codecBadge.isNotBlank() -> codecBadge
                else -> "Signal Ready"
            }
        }
        return if (report.cutoffHz > 0) "$base · ${report.cutoffHz / 1000} kHz" else "$base · $codecBadge"
    }
}
