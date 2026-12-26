package de.faserf.desktop.companion

import de.faserf.desktop.DesktopLog
import de.faserf.remotesettings.RemoteDeviceDescriptor
import de.faserf.remotesettings.RemoteSettingsMutationRequest
import de.faserf.remotesettings.RemoteSettingsMutationResponse
import de.faserf.remotesettings.RemoteSettingsPushEvent
import de.faserf.remotesettings.RemoteSettingsSchema
import de.faserf.remotesettings.RemoteSettingsTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Outbound Home Assistant WebSocket client for Windows Desktop speaking `smarthome_launcher` (protocol 2)
 * and implementing [RemoteSettingsTransport] for live cross-device settings.
 */
class DesktopHaSyncClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .build(),
    private val onConnectedChanged: (Boolean) -> Unit = {},
    private val onSynergyEvent: (eventType: String, payload: JSONObject) -> Unit = { _, _ -> },
    private val onNotifyCommand: (payload: JSONObject) -> Unit = {},
    private val localSchemaProvider: () -> RemoteSettingsSchema? = { null },
    private val localMutator: (RemoteSettingsMutationRequest) -> RemoteSettingsMutationResponse? = { null },
) : RemoteSettingsTransport {
    private val nextId = AtomicInteger(1)
    private val pendingRpc = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
    private val remoteUpdates = MutableSharedFlow<RemoteSettingsPushEvent>(extraBufferCapacity = 32)
    @Volatile private var ws: WebSocket? = null
    @Volatile private var deviceId: String = ""
    @Volatile private var deviceSecret: String = ""
    @Volatile private var haToken: String = ""
    @Volatile var isConnected: Boolean = false
        private set

    fun connect(haUrl: String, token: String, devId: String, devSecret: String) {
        disconnect()
        val wsUrl = haUrl.trim().trimEnd('/')
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://") + "/api/websocket"
        haToken = token
        deviceId = devId
        deviceSecret = devSecret
        val req = Request.Builder().url(wsUrl).build()
        ws = http.newWebSocket(req, Listener())
    }

    fun disconnect() {
        isConnected = false
        ws?.close(1000, "Closing")
        ws = null
        pendingRpc.values.forEach { it.cancel() }
        pendingRpc.clear()
        onConnectedChanged(false)
    }

    fun pushSettingsSchemaUpdate(schema: RemoteSettingsSchema) {
        sendJson(
            JSONObject()
                .put("id", nextId.getAndIncrement())
                .put("type", "smarthome_launcher/settings_schema_push")
                .put("device_id", deviceId)
                .put("device_secret", deviceSecret)
                .put("revision", schema.revision)
                .put("schema", schema.toJson()),
        )
    }

    override suspend fun listDevices(): Result<List<RemoteDeviceDescriptor>> = runCatching {
        val resp = sendRpc(
            JSONObject()
                .put("type", "smarthome_launcher/fleet_devices")
                .put("device_id", deviceId)
                .put("device_secret", deviceSecret),
        )
        val arr = resp.optJSONObject("result")?.optJSONArray("devices") ?: JSONArray()
        buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { add(RemoteDeviceDescriptor.fromJson(it)) }
            }
        }
    }

    override suspend fun fetchSchema(deviceId: String): Result<RemoteSettingsSchema> = runCatching {
        val resp = sendRpc(
            JSONObject()
                .put("type", "smarthome_launcher/remote_settings_get")
                .put("device_id", this.deviceId)
                .put("device_secret", deviceSecret)
                .put("target_device_id", deviceId),
        )
        if (!resp.optBoolean("success", false)) {
            throw IllegalStateException(
                resp.optJSONObject("error")?.optString("message") ?: "Remote schema fetch failed",
            )
        }
        val schemaJson = resp.optJSONObject("result")?.optJSONObject("schema")
            ?: throw IllegalStateException("Missing schema payload")
        RemoteSettingsSchema.fromJson(schemaJson)
    }

    override suspend fun mutate(request: RemoteSettingsMutationRequest): Result<RemoteSettingsMutationResponse> =
        runCatching {
            val resp = sendRpc(
                JSONObject()
                    .put("type", "smarthome_launcher/remote_settings_mutate")
                    .put("device_id", deviceId)
                    .put("device_secret", deviceSecret)
                    .put("target_device_id", request.targetDeviceId)
                    .put("mutation", request.toJson()),
                timeoutMs = 12_000L,
            )
            val resultJson = resp.optJSONObject("result")
                ?: throw IllegalStateException(
                    resp.optJSONObject("error")?.optString("message") ?: "Mutation failed",
                )
            RemoteSettingsMutationResponse.fromJson(resultJson)
        }

    override fun observeUpdates(): Flow<RemoteSettingsPushEvent> = remoteUpdates.asSharedFlow()

    private suspend fun sendRpc(payload: JSONObject, timeoutMs: Long = 10_000L): JSONObject {
        val socket = ws ?: throw IllegalStateException("Home Assistant WebSocket not connected")
        if (!isConnected) throw IllegalStateException("Home Assistant WebSocket authenticating")
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<JSONObject>()
        pendingRpc[id] = deferred
        socket.send(payload.put("id", id).toString())
        return try {
            withTimeout(timeoutMs) { deferred.await() }
        } finally {
            pendingRpc.remove(id)
        }
    }

    private fun sendSchemaResponse(requestId: String, payload: JSONObject) {
        if (requestId.isBlank()) return
        sendJson(
            JSONObject()
                .put("id", nextId.getAndIncrement())
                .put("type", "smarthome_launcher/settings_schema_response")
                .put("device_id", deviceId)
                .put("device_secret", deviceSecret)
                .put("request_id", requestId)
                .put("payload", payload),
        )
    }

    fun pushUpdatesSnapshot(updates: JSONArray) {
        sendJson(
            JSONObject()
                .put("id", nextId.getAndIncrement())
                .put("type", "smarthome_launcher/updates_snapshot")
                .put("device_id", deviceId)
                .put("device_secret", deviceSecret)
                .put("updates", updates),
        )
    }

    fun pushUpdateProgress(itemId: String, inProgress: Boolean, percent: Int? = null) {
        val msg = JSONObject()
            .put("id", nextId.getAndIncrement())
            .put("type", "smarthome_launcher/update_progress")
            .put("device_id", deviceId)
            .put("device_secret", deviceSecret)
            .put("item_id", itemId)
            .put("in_progress", inProgress)
        if (percent != null) msg.put("percent", percent)
        sendJson(msg)
    }

    fun sendCommandResult(requestId: String, success: Boolean, error: String? = null) {
        val msg = JSONObject()
            .put("id", nextId.getAndIncrement())
            .put("type", "smarthome_launcher/result")
            .put("device_id", deviceId)
            .put("device_secret", deviceSecret)
            .put("request_id", requestId)
            .put("success", success)
        if (!error.isNullOrBlank()) msg.put("error", error)
        sendJson(msg)
    }

    private fun sendJson(obj: JSONObject) {
        ws?.send(obj.toString())
    }

    private inner class Listener : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
            when (msg.optString("type")) {
                "auth_required" -> {
                    webSocket.send(JSONObject().put("type", "auth").put("access_token", haToken).toString())
                }
                "auth_ok" -> {
                    isConnected = true
                    onConnectedChanged(true)
                    webSocket.send(
                        JSONObject()
                            .put("id", nextId.getAndIncrement())
                            .put("type", "smarthome_launcher/connect")
                            .put("device_id", deviceId)
                            .put("device_secret", deviceSecret)
                            .put("protocol", 2)
                            .toString(),
                    )
                }
                "auth_invalid" -> {
                    DesktopLog.w(TAG) { "Home Assistant rejected Desktop token" }
                    isConnected = false
                    onConnectedChanged(false)
                    webSocket.close(1008, "auth_invalid")
                }
                "result" -> {
                    pendingRpc.remove(msg.optInt("id"))?.complete(msg)
                }
                "event" -> {
                    val ev = msg.optJSONObject("event") ?: return
                    if (ev.optString("event") == RemoteSettingsPushEvent.EVENT_NAME) {
                        remoteUpdates.tryEmit(RemoteSettingsPushEvent.fromJson(ev))
                        return
                    }
                    val evType = ev.optString("event_type")
                    if (evType == "hermes_incoming_call" || evType == "hermes_call_ended" || evType == "wellbeing_sync") {
                        onSynergyEvent(evType, ev.optJSONObject("data") ?: JSONObject())
                        return
                    }
                    val cmd = ev.optString("command").ifBlank { ev.optJSONObject("data")?.optString("command").orEmpty() }
                    val requestId = ev.optString("request_id").ifBlank { ev.optJSONObject("data")?.optString("request_id").orEmpty() }
                    if (cmd == "settings_schema_get") {
                        val schema = localSchemaProvider()
                        val payload = if (schema != null) {
                            JSONObject().put("ok", true).put("schema", schema.toJson())
                        } else {
                            JSONObject().put("ok", false).put("error", "Local settings provider unavailable")
                        }
                        sendSchemaResponse(requestId, payload)
                        return
                    }
                    if (cmd == "settings_mutate") {
                        val reqData = ev.optJSONObject("data") ?: JSONObject()
                        val res = localMutator(RemoteSettingsMutationRequest.fromJson(reqData))
                            ?: RemoteSettingsMutationResponse(
                                ok = false,
                                requestId = requestId,
                                targetDeviceId = deviceId,
                                entryId = reqData.optString("entryId"),
                                error = "Local settings mutator unavailable",
                            )
                        sendSchemaResponse(requestId, res.toJson())
                        return
                    }
                    if (cmd == "notify") {
                        val rawData = ev.optJSONObject("data")
                        val notifyPayload = rawData?.optJSONObject("data") ?: rawData ?: ev
                        val requestId = ev.optString("request_id").ifBlank { rawData?.optString("request_id").orEmpty() }
                        runCatching {
                            val env = de.faserf.notify.NotificationEnvelope.fromJson(notifyPayload)
                            de.faserf.desktop.windows.LauncherWindowsSupport.showNotificationEnvelope(env)
                        }
                        runCatching { onNotifyCommand(notifyPayload) }
                        if (requestId.isNotBlank()) {
                            sendCommandResult(requestId, success = true)
                        }
                    }
                }
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            DesktopLog.w(TAG, t) { "Desktop HA WS failure" }
            onConnectedChanged(false)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            onConnectedChanged(false)
        }
    }

    private companion object {
        const val TAG = "DesktopHaSyncClient"
    }
}
