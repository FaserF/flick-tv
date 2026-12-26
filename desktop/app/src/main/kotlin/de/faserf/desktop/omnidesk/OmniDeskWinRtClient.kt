// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.omnidesk

import de.faserf.desktop.DesktopLog
import de.faserf.desktop.windows.SmtcMetadata
import de.faserf.desktop.windows.WindowsToastBridge
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** WinRT `UISettings` snapshot returned by `omnidesk-daemon` `/api/v1/winrt/ui-settings`. */
data class WinRtUiSettingsSnapshot(
    val supported: Boolean = false,
    val accentHex: String = "#38BDF8",
    val isDarkMode: Boolean = true,
    val animationsEnabled: Boolean = true,
    val advancedEffectsEnabled: Boolean = true,
)

/** Result of a Windows Hello `UserConsentVerifier` check. */
data class WindowsHelloResult(
    val verified: Boolean,
    val status: String,
)

/**
 * Typed client for `omnidesk-daemon` `/api/v1/winrt/*` endpoints.
 *
 * Also implements [WindowsToastBridge.WinRtToastTransport] so [WindowsToastBridge] uses
 * low-latency WinRT COM toast activation when the sidecar is online and gracefully falls back
 * to PowerShell otherwise.
 */
class OmniDeskWinRtClient(
    private val baseUrlProvider: () -> String = { "http://127.0.0.1:${OmniDeskSidecarManager.DEFAULT_PORT}" },
    private val tokenProvider: () -> String = { "" },
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(2500, TimeUnit.MILLISECONDS)
        .writeTimeout(2500, TimeUnit.MILLISECONDS)
        .build(),
) : WindowsToastBridge.WinRtToastTransport {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun request(path: String): Request.Builder {
        val b = Request.Builder().url(baseUrlProvider().trimEnd('/') + path)
        val token = tokenProvider().trim()
        if (token.isNotBlank()) b.header("Authorization", "Bearer $token")
        return b
    }

    /** Publishes playback metadata & status to native Windows SMTC. */
    fun updateSmtc(meta: SmtcMetadata): Boolean {
        val payload = JSONObject()
            .put("title", meta.title)
            .put("artist", meta.artist)
            .put("album", meta.album)
            .put("status", meta.status.name.lowercase())
            .put("position_ms", meta.positionMs)
            .put("duration_ms", meta.durationMs)
        return postOk("/api/v1/winrt/smtc", payload)
    }

    /** Reads WinRT `UISettings` (accent color, theme, animations, transparency). */
    fun fetchUiSettings(): WinRtUiSettingsSnapshot? = runCatching {
        http.newCall(request("/api/v1/winrt/ui-settings").get().build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val obj = JSONObject(resp.body?.string().orEmpty())
            WinRtUiSettingsSnapshot(
                supported = obj.optBoolean("supported", false),
                accentHex = obj.optString("accent_hex", "#38BDF8"),
                isDarkMode = obj.optBoolean("is_dark_mode", true),
                animationsEnabled = obj.optBoolean("animations_enabled", true),
                advancedEffectsEnabled = obj.optBoolean("advanced_effects_enabled", true),
            )
        }
    }.getOrNull()

    /** Prompts Windows Hello (`UserConsentVerifier`) for sensitive action confirmation. */
    fun verifyWindowsHello(message: String = "Confirm this action with Windows Hello"): WindowsHelloResult =
        runCatching {
            val payload = JSONObject().put("message", message)
            val req = request("/api/v1/winrt/hello/verify")
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use WindowsHelloResult(false, "http_${resp.code}")
                val obj = JSONObject(resp.body?.string().orEmpty())
                WindowsHelloResult(
                    verified = obj.optBoolean("verified", false),
                    status = obj.optString("status", "unknown"),
                )
            }
        }.getOrElse { err ->
            DesktopLog.d(TAG) { "Windows Hello verify unavailable: ${err.message}" }
            WindowsHelloResult(false, "offline")
        }

    override fun sendToastXml(
        toastXml: String,
        appUserModelId: String,
        tag: String,
        group: String,
        suppressPopup: Boolean,
        expirationSeconds: Int?,
    ): Boolean {
        val payload = JSONObject()
            .put("xml", toastXml)
            .put("app_user_model_id", appUserModelId)
            .put("tag", tag)
            .put("group", group)
            .put("suppress_popup", suppressPopup)
        if (expirationSeconds != null) payload.put("expiration_seconds", expirationSeconds)
        return postOk("/api/v1/winrt/toast", payload)
    }

    override fun updateProgress(
        tag: String,
        group: String,
        progress: Double,
        statusText: String,
        valueText: String,
    ): Boolean {
        val payload = JSONObject()
            .put("tag", tag)
            .put("group", group)
            .put("progress", progress)
            .put("status_text", statusText)
            .put("value_text", valueText)
        return postOk("/api/v1/winrt/toast/progress", payload)
    }

    override fun removeToast(tag: String, group: String, appUserModelId: String): Boolean = runCatching {
        val encTag = URLEncoder.encode(tag, Charsets.UTF_8)
        val encGroup = URLEncoder.encode(group, Charsets.UTF_8)
        val encAumid = URLEncoder.encode(appUserModelId, Charsets.UTF_8)
        val req = request("/api/v1/winrt/toast/$encTag?group=$encGroup&app_user_model_id=$encAumid")
            .delete()
            .build()
        http.newCall(req).execute().use { resp ->
            resp.isSuccessful && JSONObject(resp.body?.string().orEmpty()).optBoolean("ok", false)
        }
    }.getOrDefault(false)

    private fun postOk(path: String, body: JSONObject): Boolean = runCatching {
        val req = request(path).post(body.toString().toRequestBody(jsonMedia)).build()
        http.newCall(req).execute().use { resp ->
            resp.isSuccessful && JSONObject(resp.body?.string().orEmpty()).optBoolean("ok", false)
        }
    }.getOrDefault(false)

    private companion object {
        const val TAG = "OmniDeskWinRtClient"
    }
}
