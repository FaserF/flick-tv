// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import de.faserf.common.FaserfLogger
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
 * HA WebSocket client implementing [RemoteSettingsTransport] (`smarthome_launcher/...`)
 * and answering incoming `settings_schema_get` / `settings_mutate` commands from sibling devices.
 */
class HaRemoteSettingsWsClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .build(),
    private val localSchemaProvider: () -> RemoteSettingsSchema?,
    private val localMutator: (RemoteSettingsMutationRequest) -> RemoteSettingsMutationResponse,
) : RemoteSettingsTransport {
    private val nextId = AtomicInteger(1)
    private val pendingRpc = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
    private val updatesFlow = MutableSharedFlow<RemoteSettingsPushEvent>(extraBufferCapacity = 32)

    @Volatile private var ws: WebSocket? = null
    @Volatile private var haToken: String = ""
    @Volatile private var deviceId: String = ""
    @Volatile private var deviceSecret: String = ""
    @Volatile var isConnected: Boolean = false
        private set

    fun connect(haUrl: String, token: String, devId: String, devSecret: String) {
        if (haUrl.isBlank() || token.isBlank() || devId.isBlank() || devSecret.isBlank()) return
        disconnect()
        val wsUrl = haUrl.trim().trimEnd('/')
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://") + "/api/websocket"
        haToken = token.trim()
        deviceId = devId.trim()
        deviceSecret = devSecret.trim()
        ws = http.newWebSocket(Request.Builder().url(wsUrl).build(), Listener())
    }

    fun disconnect() {
        isConnected = false
        ws?.close(1000, "Closing")
        ws = null
        pendingRpc.values.forEach { it.cancel() }
        pendingRpc.clear()
    }

    fun pushLocalSchemaUpdate(schema: RemoteSettingsSchema) {
        if (!isConnected) return
        val msg = JSONObject()
            .put("id", nextId.getAndIncrement())
            .put("type", "smarthome_launcher/settings_schema_push")
            .put("device_id", deviceId)
            .put("device_secret", deviceSecret)
            .put("revision", schema.revision)
            .put("schema", schema.toJson())
        ws?.send(msg.toString())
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
            val err = resp.optJSONObject("error")?.optString("message") ?: "Remote schema fetch failed"
            throw IllegalStateException(err)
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

    override fun observeUpdates(): Flow<RemoteSettingsPushEvent> = updatesFlow.asSharedFlow()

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

    private fun handleIncomingCommand(socket: WebSocket, ev: JSONObject) {
        val cmd = ev.optString("command")
        val requestId = ev.optString("request_id")
        val data = ev.optJSONObject("data") ?: JSONObject()
        when (cmd) {
            "settings_schema_get" -> {
                val schema = localSchemaProvider()
                val payload = if (schema != null) {
                    JSONObject().put("ok", true).put("schema", schema.toJson())
                } else {
                    JSONObject().put("ok", false).put("error", "Local settings provider unavailable")
                }
                sendSchemaResponse(socket, requestId, payload)
            }
            "settings_mutate" -> {
                val req = RemoteSettingsMutationRequest.fromJson(data)
                val res = localMutator(req)
                sendSchemaResponse(socket, requestId, res.toJson())
            }
        }
    }

    private fun sendSchemaResponse(socket: WebSocket, requestId: String, payload: JSONObject) {
        if (requestId.isBlank()) return
        socket.send(
            JSONObject()
                .put("id", nextId.getAndIncrement())
                .put("type", "smarthome_launcher/settings_schema_response")
                .put("device_id", deviceId)
                .put("device_secret", deviceSecret)
                .put("request_id", requestId)
                .put("payload", payload)
                .toString(),
        )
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
                    isConnected = false
                    webSocket.close(1008, "auth_invalid")
                }
                "result" -> {
                    pendingRpc.remove(msg.optInt("id"))?.complete(msg)
                }
                "event" -> {
                    val ev = msg.optJSONObject("event") ?: return
                    if (ev.optString("event") == RemoteSettingsPushEvent.EVENT_NAME) {
                        updatesFlow.tryEmit(RemoteSettingsPushEvent.fromJson(ev))
                    } else if (ev.optString("type") == "command") {
                        handleIncomingCommand(webSocket, ev)
                    }
                }
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            FaserfLogger.w("HaRemoteSettingsWs", "WS failure: ${t.message}")
            isConnected = false
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            isConnected = false
        }
    }
}
