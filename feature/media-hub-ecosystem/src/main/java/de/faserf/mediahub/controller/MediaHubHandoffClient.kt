package de.faserf.mediahub.controller

import de.faserf.mediacore.sync.PlaybackTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class HandoffResult(val ok: Boolean, val message: String)

/**
 * Lightweight `/api/v1/handoff` client for TV <-> Phone playback continuity.
 * Falls back gracefully when Media Hub is offline or unconfigured.
 */
object MediaHubHandoffClient {
    private val defaultHttp = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    fun buildPayload(
        targetDevice: String,
        track: PlaybackTrack?,
        positionMs: Long,
        durationMs: Long,
        isPlaying: Boolean,
    ): JSONObject = JSONObject()
        .put("target_device", targetDevice.trim().lowercase())
        .put("track_id", track?.id.orEmpty())
        .put("title", track?.title.orEmpty())
        .put("artist", track?.artist.orEmpty())
        .put("artwork_url", track?.artworkUrl.orEmpty())
        .put("position_ms", positionMs.coerceAtLeast(0L))
        .put("duration_ms", durationMs.coerceAtLeast(0L))
        .put("is_playing", isPlaying)

    suspend fun postHandoff(
        baseUrl: String,
        token: String,
        targetDevice: String,
        track: PlaybackTrack?,
        positionMs: Long,
        durationMs: Long,
        isPlaying: Boolean,
        http: OkHttpClient = defaultHttp,
    ): HandoffResult = withContext(Dispatchers.IO) {
        val base = baseUrl.trimEnd('/')
        if (base.isBlank()) {
            return@withContext HandoffResult(false, "Handoff unavailable (Media Hub not configured)")
        }
        val payload = buildPayload(targetDevice, track, positionMs, durationMs, isPlaying)
        val req = Request.Builder()
            .url("$base/api/v1/handoff")
            .apply { if (token.isNotBlank()) header("Authorization", "Bearer $token") }
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    HandoffResult(true, "Sent to ${targetDevice.replaceFirstChar { it.uppercase() }}")
                } else {
                    HandoffResult(false, "Handoff offline (HTTP ${resp.code})")
                }
            }
        }.getOrElse {
            HandoffResult(false, "Handoff queued offline for $targetDevice")
        }
    }
}
