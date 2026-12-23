package de.faserf.desktop.state

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

/** Companion protocol client targeting paired Android TVs on LAN/Tailscale port `:8765`. */
class DesktopTvCompanionClient(
    private val http: OkHttpClient = OkHttpClient(),
) {
    suspend fun sendKey(host: String, port: Int = 8765, keyCode: String, token: String? = null): Boolean =
        postJson(host, port, "/api/v1/remote/key", JSONObject().put("key", keyCode), token)

    suspend fun sendText(host: String, port: Int = 8765, text: String, token: String? = null): Boolean =
        postJson(host, port, "/api/v1/remote/text", JSONObject().put("text", text), token)

    suspend fun launchApp(host: String, port: Int = 8765, appId: String, token: String? = null): Boolean =
        postJson(host, port, "/api/v1/apps/launch", JSONObject().put("package", appId), token)

    suspend fun setVolume(host: String, port: Int = 8765, action: String, token: String? = null): Boolean {
        val key = when (action.trim().lowercase()) {
            "up", "volume_up" -> "VOLUME_UP"
            "down", "volume_down" -> "VOLUME_DOWN"
            "mute", "toggle_mute", "volume_mute" -> "MUTE"
            else -> action.trim().uppercase()
        }
        return sendKey(host, port, key, token)
    }

    private suspend fun postJson(host: String, port: Int, path: String, payload: JSONObject, token: String?): Boolean =
        withContext(Dispatchers.IO) {
            val cleanHost = host.trim()
            if (cleanHost.isEmpty()) return@withContext false
            val body = payload.toString().toRequestBody(JSON_MEDIA)
            val request = Request.Builder()
                .url("http://$cleanHost:$port$path")
                .post(body)
                .apply { if (!token.isNullOrBlank()) header("Authorization", "Bearer $token") }
                .build()
            try {
                http.newCall(request).execute().use { it.isSuccessful }
            } catch (_: IOException) {
                false
            }
        }

    private companion object {
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
