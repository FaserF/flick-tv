// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import de.faserf.common.FaserfLogger
import de.faserf.mesh.DeviceMeshTransport
import de.faserf.mesh.MeshActivityState
import de.faserf.mesh.MeshClipboardItem
import de.faserf.mesh.MeshConnectCommand
import de.faserf.mesh.MeshDevice
import de.faserf.mesh.MeshEvent
import de.faserf.mesh.MeshFleetSnapshot
import de.faserf.mesh.MeshHandoffAck
import de.faserf.mesh.MeshHandoffEnvelope
import de.faserf.mesh.MeshTogetherRoom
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
    var onIncomingConnectCommand: ((MeshConnectCommand) -> MeshHandoffAck)? = null,
    var onIncomingHandoff: ((MeshHandoffEnvelope) -> MeshHandoffAck)? = null,
    var onIncomingPullRequest: ((requesterId: String) -> MeshHandoffEnvelope?)? = null,
) : RemoteSettingsTransport, DeviceMeshTransport {
    private val nextId = AtomicInteger(1)
    private val pendingRpc = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
    private val updatesFlow = MutableSharedFlow<RemoteSettingsPushEvent>(extraBufferCapacity = 32)
    private val meshEventsFlow = MutableSharedFlow<MeshEvent>(extraBufferCapacity = 64)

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

    override suspend fun fetchFleetState(): Result<MeshFleetSnapshot> = runCatching {
        val resp = sendRpc(
            JSONObject()
                .put("type", "smarthome_launcher/mesh_fleet_state")
                .put("device_id", deviceId)
                .put("device_secret", deviceSecret),
        )
        val res = resp.optJSONObject("result") ?: JSONObject()
        val devArr = res.optJSONArray("devices") ?: JSONArray()
        val clipArr = res.optJSONArray("clipboard") ?: JSONArray()
        val roomArr = res.optJSONArray("togetherRooms") ?: JSONArray()
        MeshFleetSnapshot(
            devices = buildList { for (i in 0 until devArr.length()) devArr.optJSONObject(i)?.let { add(MeshDevice.fromJson(it)) } },
            clipboard = buildList { for (i in 0 until clipArr.length()) clipArr.optJSONObject(i)?.let { add(MeshClipboardItem.fromJson(it)) } },
            togetherRooms = buildList { for (i in 0 until roomArr.length()) roomArr.optJSONObject(i)?.let { add(MeshTogetherRoom.fromJson(it)) } },
        )
    }

    override suspend fun reportActivity(activity: MeshActivityState): Result<Unit> = runCatching {
        sendRpc(
            JSONObject()
                .put("type", "smarthome_launcher/mesh_activity_report")
                .put("device_id", deviceId)
                .put("device_secret", deviceSecret)
                .put("activity", activity.toJson()),
        )
    }

    override suspend fun sendConnectCommand(command: MeshConnectCommand): Result<MeshHandoffAck> = runCatching {
        val resp = sendRpc(
            JSONObject()
                .put("type", "smarthome_launcher/mesh_connect_command")
                .put("device_id", deviceId)
                .put("device_secret", deviceSecret)
                .put("target_device_id", command.targetDeviceId)
                .put("command", command.toJson()),
        )
        MeshHandoffAck.fromJson(resp.optJSONObject("result") ?: JSONObject())
    }

    override suspend fun dispatchHandoff(envelope: MeshHandoffEnvelope): Result<MeshHandoffAck> = runCatching {
        val resp = sendRpc(
            JSONObject()
                .put("type", "smarthome_launcher/mesh_handoff_dispatch")
                .put("device_id", deviceId)
                .put("device_secret", deviceSecret)
                .put("target_device_id", envelope.targetDeviceId)
                .put("envelope", envelope.toJson()),
        )
        MeshHandoffAck.fromJson(resp.optJSONObject("result") ?: JSONObject())
    }

    override suspend fun pullFromDevice(sourceDeviceId: String): Result<MeshHandoffEnvelope?> = runCatching {
        val resp = sendRpc(
            JSONObject()
                .put("type", "smarthome_launcher/mesh_handoff_pull")
                .put("device_id", deviceId)
                .put("device_secret", deviceSecret)
                .put("source_device_id", sourceDeviceId),
        )
        resp.optJSONObject("result")?.optJSONObject("envelope")?.let(MeshHandoffEnvelope::fromJson)
    }

    override suspend fun pushClipboard(item: MeshClipboardItem): Result<Unit> = runCatching {
        sendRpc(
            JSONObject()
                .put("type", "smarthome_launcher/mesh_clipboard_push")
                .put("device_id", deviceId)
                .put("device_secret", deviceSecret)
                .put("item", item.toJson()),
        )
    }

    override suspend fun togetherAction(action: String, room: MeshTogetherRoom): Result<MeshTogetherRoom?> = runCatching {
        val resp = sendRpc(
            JSONObject()
                .put("type", "smarthome_launcher/mesh_together_action")
                .put("device_id", deviceId)
                .put("device_secret", deviceSecret)
                .put("action", action)
                .put("room", room.toJson()),
        )
        resp.optJSONObject("result")?.optJSONObject("room")?.let(MeshTogetherRoom::fromJson)
    }

    override fun observeEvents(): Flow<MeshEvent> = meshEventsFlow.asSharedFlow()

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

    private fun sendMeshAck(socket: WebSocket, requestId: String, payload: JSONObject) {
        if (requestId.isBlank()) return
        socket.send(
            JSONObject()
                .put("id", nextId.getAndIncrement())
                .put("type", "smarthome_launcher/mesh_handoff_ack")
                .put("device_id", deviceId)
                .put("device_secret", deviceSecret)
                .put("request_id", requestId)
                .put("payload", payload)
                .toString(),
        )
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
                    } else if (ev.optString("type") == "mesh_activity_updated") {
                        val act = ev.optJSONObject("activity") ?: return
                        meshEventsFlow.tryEmit(MeshEvent.ActivityUpdated(ev.optString("deviceId"), MeshActivityState.fromJson(act)))
                    } else if (ev.optString("type") == "mesh_clipboard_updated") {
                        val item = ev.optJSONObject("item") ?: return
                        meshEventsFlow.tryEmit(MeshEvent.ClipboardUpdated(MeshClipboardItem.fromJson(item)))
                    } else if (ev.optString("type") == "mesh_together_updated") {
                        meshEventsFlow.tryEmit(MeshEvent.TogetherUpdated(ev.optJSONObject("room")?.let(MeshTogetherRoom::fromJson)))
                    } else if (ev.optString("type") == "mesh_connect_command") {
                        val reqId = ev.optString("request_id")
                        val cmd = MeshConnectCommand.fromJson(ev.optJSONObject("data") ?: JSONObject())
                        val ack = onIncomingConnectCommand?.invoke(cmd)
                            ?: MeshHandoffAck(cmd.requestId, deviceId, ok = false, message = "Mesh handler unavailable")
                        sendMeshAck(webSocket, reqId, ack.toJson())
                    } else if (ev.optString("type") == "mesh_handoff_dispatch") {
                        val reqId = ev.optString("request_id")
                        val env = MeshHandoffEnvelope.fromJson(ev.optJSONObject("data") ?: JSONObject())
                        val ack = onIncomingHandoff?.invoke(env)
                            ?: MeshHandoffAck(env.handoffId, deviceId, ok = false, message = "Handoff handler unavailable")
                        sendMeshAck(webSocket, reqId, ack.toJson())
                    } else if (ev.optString("type") == "mesh_handoff_pull") {
                        val reqId = ev.optString("request_id")
                        val requester = ev.optJSONObject("data")?.optString("requesterDeviceId").orEmpty()
                        val env = onIncomingPullRequest?.invoke(requester)
                        sendMeshAck(webSocket, reqId, JSONObject().put("ok", env != null).apply { env?.let { put("envelope", it.toJson()) } })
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
