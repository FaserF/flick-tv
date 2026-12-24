// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import de.faserf.cast.handoff.HandoffTarget
import de.faserf.cast.handoff.LiveActivityRecord
import de.faserf.cast.handoff.TogetherRoomState
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.http.FaserfHttpPool
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject

/**
 * Connects to Media Hub `/api/ws/playback` and exposes REST helpers for `/api/v1/handoff/` (#8).
 */
class ServerHandoffClient(
    private val configStore: EcosystemConfigStore,
    private val deviceTypeProvider: () -> String = { "android" },
    private val roomProvider: () -> String = { "" },
) {
    private val http = FaserfHttpPool.client(connectTimeoutMs = 5_000L, readTimeoutMs = 10_000L)
    private val connected = AtomicBoolean(false)
    @Volatile
    private var socket: WebSocket? = null

    private val _serverTargets = MutableStateFlow<List<HandoffTarget>>(emptyList())
    val serverTargets: StateFlow<List<HandoffTarget>> = _serverTargets.asStateFlow()

    private val _events = MutableSharedFlow<ServerHandoffEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<ServerHandoffEvent> = _events.asSharedFlow()

    private fun baseUrl(): String = configStore.current.mediaHubUrl.trimEnd('/')
    private fun token(): String = configStore.current.mediaHubToken

    fun connectWebSocket() {
        val base = baseUrl()
        if (base.isBlank() || !connected.compareAndSet(false, true)) return
        val wsUrl = base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/api/ws/playback"
        val req = Request.Builder().url(wsUrl).apply {
            if (token().isNotBlank()) header("Authorization", "Bearer ${token()}")
        }.build()
        socket = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                sendRegister(webSocket)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                ServerHandoffJsonParser.parseWsEvent(text)?.let { _events.tryEmit(it) }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                connected.set(false)
                socket = null
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                connected.set(false)
                socket = null
                FaserfLogger.d(TAG, "Playback WS closed: ${t.message}")
            }
        })
    }

    fun disconnectWebSocket() {
        connected.set(false)
        runCatching { socket?.close(1000, "pause") }
        socket = null
    }

    fun reportContext(appId: String, title: String, stateJson: String? = null) {
        val ws = socket ?: return
        val cfg = configStore.current
        val msg = JSONObject()
            .put("type", "report")
            .put("device_id", cfg.deviceId)
            .put("device_name", cfg.deviceName)
            .put("device_type", deviceTypeProvider())
            .put("room", roomProvider())
            .put("active_app", appId)
            .put("title", title)
            .apply { stateJson?.let { put("active_state", it) } }
        runCatching { ws.send(msg.toString()) }
    }

    suspend fun refreshTargets(): List<HandoffTarget> = withContext(Dispatchers.IO) {
        val json = getJson("/api/v1/handoff/targets") ?: return@withContext emptyList()
        val list = ServerHandoffJsonParser.parseTargets(json.optJSONArray("targets"))
        _serverTargets.value = list
        list
    }

    suspend fun sendHandoff(target: HandoffTarget, payload: UniversalHandoffPayload): Result<String> =
        postJsonResult("/api/v1/handoff", buildSendBody(target, payload))

    suspend fun approveHandoff(handoffId: String): Boolean =
        postJsonResult("/api/v1/handoff/$handoffId/approve", JSONObject()).isSuccess

    suspend fun rejectHandoff(handoffId: String): Boolean =
        postJsonResult("/api/v1/handoff/$handoffId/reject", JSONObject()).isSuccess

    suspend fun pullFrom(fromDeviceId: String? = null): Result<String> {
        val cfg = configStore.current
        val body = JSONObject()
            .put("requester_device_id", cfg.deviceId.ifBlank { "launcher-android" })
            .put("requester_device_name", cfg.deviceName)
            .apply { if (!fromDeviceId.isNullOrBlank()) put("source_device_id", fromDeviceId) }
        return postJsonResult("/api/v1/handoff/pull", body)
    }

    suspend fun sendControl(targetId: String, action: String, value: Any? = null): Boolean {
        val body = JSONObject()
            .put("target_id", targetId)
            .put("action", action)
            .apply {
                when (action.lowercase()) {
                    "seek" -> (value as? Number)?.toLong()?.let { put("position_ms", it.coerceAtLeast(0L)) }
                    "volume" -> (value as? Number)?.toDouble()?.let { put("volume", it.coerceIn(0.0, 1.0)) }
                    else -> value?.let { put("value", it) }
                }
            }
        return postJsonResult("/api/v1/handoff/control", body).isSuccess
    }

    suspend fun uploadFile(file: File, fileName: String, mimeType: String): String? = withContext(Dispatchers.IO) {
        val base = baseUrl().ifBlank { return@withContext null }
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, file.asRequestBody(mimeType.toMediaType()))
            .build()
        val req = Request.Builder().url("$base/api/v1/handoff/file").post(multipart).applyAuth().build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val json = JSONObject(resp.body?.string().orEmpty())
                json.optString("download_url").ifBlank { json.optString("url") }.takeIf { it.isNotBlank() }
            }
        }.onFailure { FaserfLogger.w(TAG, "Drop file upload failed: ${it.message}", it) }.getOrNull()
    }

    suspend fun postClipboard(text: String, kind: String = "text"): Boolean = postJsonResult(
        "/api/v1/handoff/clipboard",
        JSONObject()
            .put("content", text)
            .put("text", text)
            .put("kind", kind)
            .put("source_device_id", configStore.current.deviceId)
            .put("source_device", configStore.current.deviceName),
    ).isSuccess

    suspend fun fetchClipboardHistory(limit: Int = 20): List<ClipboardEntry> = withContext(Dispatchers.IO) {
        val json = getJson("/api/v1/handoff/clipboard?limit=$limit") ?: return@withContext emptyList()
        ServerHandoffJsonParser.parseClipboardList(json.optJSONArray("items") ?: json.optJSONArray("entries"))
    }

    suspend fun deleteClipboardEntry(entryId: String): Boolean = delete("/api/v1/handoff/clipboard/$entryId")

    suspend fun fetchLiveActivities(): List<LiveActivityRecord> = withContext(Dispatchers.IO) {
        val json = getJson("/api/v1/handoff/live-activities") ?: return@withContext emptyList()
        ServerHandoffJsonParser.parseLiveActivities(json.optJSONArray("activities") ?: json.optJSONArray("items"))
    }

    suspend fun setProximityRule(room: String, autoSwitch: Boolean, primaryTargetId: String = "default"): Boolean = postJsonResult(
        "/api/v1/handoff/proximity/rules",
        JSONObject().put("room", room).put("primary_target_id", primaryTargetId.ifBlank { "default" }).put("auto_switch", autoSwitch),
    ).isSuccess

    suspend fun reportProximity(room: String, targetId: String? = null): Boolean = postJsonResult(
        "/api/v1/handoff/proximity",
        JSONObject().put("room", room).put("device_id", configStore.current.deviceId)
            .apply { targetId?.let { put("target_id", it) } },
    ).isSuccess

    suspend fun submitPairingPin(protocol: String, targetId: String, pin: String): Result<String> {
        val path = if (protocol.contains("matter", ignoreCase = true)) "matter" else "airplay"
        return postJsonResult(
            "/api/v1/handoff/pair/$path",
            JSONObject().put("target_id", targetId).put("pin", pin),
        )
    }

    suspend fun createTogetherRoom(
        mediaKind: String,
        itemId: String,
        title: String,
        positionMs: Long = 0L,
    ): TogetherRoomState? = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("media_kind", mediaKind)
            .put("item_id", itemId)
            .put("title", title)
            .put("position_ms", positionMs)
            .put("host_device_id", configStore.current.deviceId)
        val raw = postJsonRaw("/api/v1/handoff/together", body) ?: return@withContext null
        ServerHandoffJsonParser.parseTogetherState(raw)
    }

    suspend fun joinTogetherRoom(roomId: String): TogetherRoomState? = withContext(Dispatchers.IO) {
        val body = JSONObject().put("device_id", configStore.current.deviceId)
        val raw = postJsonRaw("/api/v1/handoff/together/$roomId/join", body) ?: return@withContext null
        ServerHandoffJsonParser.parseTogetherState(raw)
    }

    suspend fun syncTogether(roomId: String, positionMs: Long, isPlaying: Boolean): Boolean = postJsonResult(
        "/api/v1/handoff/together/sync",
        JSONObject().put("room_id", roomId).put("position_sec", positionMs / 1000.0).put("playing", isPlaying),
    ).isSuccess

    private fun sendRegister(ws: WebSocket) {
        val cfg = configStore.current
        val msg = JSONObject()
            .put("type", "register")
            .put("device_id", cfg.deviceId)
            .put("device_name", cfg.deviceName)
            .put("device_type", deviceTypeProvider())
            .put("room", roomProvider())
            .put("capabilities", JSONArray(NsdCastDiscovery.DEFAULT_CAPABILITIES.toList()))
        runCatching { ws.send(msg.toString()) }
    }

    private fun buildSendBody(target: HandoffTarget, payload: UniversalHandoffPayload): JSONObject =
        JSONObject()
            .put("target_id", target.id)
            .put("target_name", target.name)
            .put("protocol", target.protocol.name.lowercase())
            .put("kind", payload.kind.name.lowercase())
            .put("title", payload.title)
            .put("subtitle", payload.subtitle)
            .put("stream_url", payload.streamUrl)
            .put("content_type", payload.contentType)
            .put("position_ms", payload.positionMs)
            .put("duration_ms", payload.durationMs)
            .put("is_playing", payload.isPlaying)
            .put("source_device_id", configStore.current.deviceId)
            .put("source_device_name", configStore.current.deviceName)
            .apply {
                payload.itemId?.let { put("item_id", it) }
                payload.videoId?.let { put("video_id", it) }
                payload.virtualAppId?.let { put("virtual_app_id", it) }
                payload.virtualAppRoute?.let { put("virtual_app_route", it) }
                payload.virtualAppStateJson?.let { put("virtual_app_state_json", it) }
                payload.webUrl?.let { put("web_url", it) }
                payload.clipboardText?.let { put("clipboard_text", it) }
                payload.fileTransferUrl?.let { put("file_transfer_url", it) }
                payload.fileName?.let { put("file_name", it) }
                payload.togetherRoomId?.let { put("together_room_id", it) }
                if (payload.multiRoomTargetIds.isNotEmpty()) {
                    put("multi_room_target_ids", JSONArray(payload.multiRoomTargetIds))
                }
            }

    private suspend fun getJson(path: String): JSONObject? = withContext(Dispatchers.IO) {
        val base = baseUrl().ifBlank { return@withContext null }
        val req = Request.Builder().url("$base$path").get().applyAuth().build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" })
            }
        }.onFailure { FaserfLogger.d(TAG, "GET $path failed: ${it.message}") }.getOrNull()
    }

    private suspend fun postJsonResult(path: String, body: JSONObject): Result<String> = withContext(Dispatchers.IO) {
        val base = baseUrl().ifBlank { return@withContext Result.failure(IllegalStateException("Media Hub URL missing")) }
        val req = Request.Builder().url("$base$path").post(body.toString().toRequestBody(JSON_MIME)).applyAuth().build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                resp.body?.string().orEmpty()
            }
        }.onFailure { FaserfLogger.w(TAG, "POST $path failed: ${it.message}", it) }
    }

    private suspend fun postJsonRaw(path: String, body: JSONObject): JSONObject? =
        postJsonResult(path, body).getOrNull()?.let { raw ->
            runCatching { JSONObject(raw.ifBlank { "{}" }) }.getOrNull()
        }

    private suspend fun delete(path: String): Boolean = withContext(Dispatchers.IO) {
        val base = baseUrl().ifBlank { return@withContext false }
        val req = Request.Builder().url("$base$path").delete().applyAuth().build()
        runCatching { http.newCall(req).execute().use { it.isSuccessful } }.getOrDefault(false)
    }

    private fun Request.Builder.applyAuth(): Request.Builder = apply {
        if (token().isNotBlank()) header("Authorization", "Bearer ${token()}")
    }

    companion object {
        private const val TAG = "ServerHandoffClient"
        private val JSON_MIME = "application/json".toMediaType()
    }
}
