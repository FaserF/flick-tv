package de.faserf.desktop.companion

import de.faserf.desktop.DesktopLog
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Outbound Home Assistant WebSocket client for Windows Desktop speaking `smarthome_launcher` (protocol 2).
 */
class DesktopHaSyncClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .build(),
    private val onConnectedChanged: (Boolean) -> Unit = {},
    private val onSynergyEvent: (eventType: String, payload: JSONObject) -> Unit = { _, _ -> },
    private val onNotifyCommand: (payload: JSONObject) -> Unit = {},
) {
    private val nextId = AtomicInteger(1)
    @Volatile private var ws: WebSocket? = null
    @Volatile private var deviceId: String = ""
    @Volatile private var deviceSecret: String = ""
    @Volatile private var haToken: String = ""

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
        ws?.close(1000, "Closing")
        ws = null
        onConnectedChanged(false)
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
                    onConnectedChanged(false)
                    webSocket.close(1008, "auth_invalid")
                }
                "event" -> {
                    val ev = msg.optJSONObject("event") ?: return
                    val evType = ev.optString("event_type")
                    if (evType == "hermes_incoming_call" || evType == "hermes_call_ended" || evType == "wellbeing_sync") {
                        onSynergyEvent(evType, ev.optJSONObject("data") ?: JSONObject())
                        return
                    }
                    val cmd = ev.optString("command").ifBlank { ev.optJSONObject("data")?.optString("command").orEmpty() }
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
