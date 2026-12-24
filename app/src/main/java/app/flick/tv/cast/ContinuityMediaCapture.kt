// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

data class ContinuitySessionState(
    val active: Boolean = false,
    val mode: String = "",
    val sessionId: String = "",
    val signalingUrl: String = "",
    val targetDeviceId: String? = null,
    val message: String = "",
)

/**
 * Signaling hook for Continuity Camera / Wireless Mic (`mode=continuity_camera|continuity_mic`)
 * via server `webrtc_remote`, plus live Voice/Call transfer (`/api/calls/{cid}/transfer`).
 */
class ContinuityMediaCapture(
    private val configStore: EcosystemConfigStore,
) {
    private val http = FaserfHttpPool.client(connectTimeoutMs = 4_000L, readTimeoutMs = 8_000L)
    private val _session = MutableStateFlow(ContinuitySessionState())
    val session: StateFlow<ContinuitySessionState> = _session.asStateFlow()

    suspend fun startSession(
        mode: String,
        targetDeviceId: String? = null,
    ): Result<ContinuitySessionState> = withContext(Dispatchers.IO) {
        val normalizedMode = when (mode.trim().lowercase()) {
            MODE_MIC, "mic", "wireless_mic" -> MODE_MIC
            else -> MODE_CAMERA
        }
        val cfg = configStore.current
        val base = cfg.hermesHubUrl.ifBlank { cfg.mediaHubUrl }.trimEnd('/')
        if (base.isBlank()) {
            val local = ContinuitySessionState(
                active = true,
                mode = normalizedMode,
                sessionId = "local-${System.currentTimeMillis()}",
                targetDeviceId = targetDeviceId,
                message = "Hub URL not configured; local preview ready",
            )
            _session.value = local
            return@withContext Result.success(local)
        }
        val payload = JSONObject()
            .put("mode", normalizedMode)
            .put("source_device_id", cfg.deviceId)
            .put("source_device_name", cfg.deviceName)
            .apply { targetDeviceId?.let { put("target_device_id", it) } }
        val token = cfg.hermesToken.ifBlank { cfg.mediaHubToken }
        val reqBuilder = Request.Builder()
            .url("$base/api/webrtc/sessions")
            .post(payload.toString().toRequestBody(JSON_MIME))
        if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer $token")
        runCatching {
            http.newCall(reqBuilder.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("WebRTC signaling HTTP ${resp.code}")
                }
                val json = if (raw.isNotBlank()) JSONObject(raw) else JSONObject()
                val state = ContinuitySessionState(
                    active = true,
                    mode = normalizedMode,
                    sessionId = json.optString("session_id").ifBlank { "rtc-${System.currentTimeMillis()}" },
                    signalingUrl = json.optString("ws_url").ifBlank { "$base/api/webrtc/ws?mode=$normalizedMode" },
                    targetDeviceId = targetDeviceId,
                    message = if (normalizedMode == MODE_MIC) "Wireless mic active" else "Continuity camera active",
                )
                _session.value = state
                state
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Continuity media start failed ($normalizedMode): ${err.message}", err)
            _session.value = ContinuitySessionState(active = false, mode = normalizedMode, message = err.message ?: "Failed")
        }
    }

    fun stopSession() {
        _session.value = ContinuitySessionState()
    }

    suspend fun transferVoiceCall(
        callId: String,
        targetDeviceId: String,
        mode: String = "audio",
    ): Result<String> = withContext(Dispatchers.IO) {
        val cfg = configStore.current
        val base = cfg.hermesHubUrl.ifBlank { cfg.mediaHubUrl }.trimEnd('/')
        if (base.isBlank()) return@withContext Result.failure(IllegalStateException("Hub URL missing"))
        val token = cfg.hermesToken.ifBlank { cfg.mediaHubToken }
        val body = JSONObject()
            .put("target_device_id", targetDeviceId)
            .put("source_device_id", cfg.deviceId)
            .put("mode", mode)
        val reqBuilder = Request.Builder()
            .url("$base/api/calls/$callId/transfer")
            .post(body.toString().toRequestBody(JSON_MIME))
        if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer $token")
        runCatching {
            http.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("Call transfer HTTP ${resp.code}")
                "Call transferred"
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Call transfer failed for $callId: ${err.message}", err)
        }
    }

    companion object {
        private const val TAG = "ContinuityMedia"
        const val MODE_CAMERA = "continuity_camera"
        const val MODE_MIC = "continuity_mic"
        private val JSON_MIME = "application/json".toMediaType()
    }
}
