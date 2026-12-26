// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.relay

import de.faserf.desktop.DesktopLog
import de.faserf.googlehome.GoogleHomeCommand
import de.faserf.googlehome.GoogleHomeRelayProtocol
import de.faserf.googlehome.GoogleHomeSnapshot
import de.faserf.messaginghub.core.ConversationThread
import de.faserf.messaginghub.core.MarkReadCommand
import de.faserf.messaginghub.core.MessagingPrivacyPolicy
import de.faserf.messaginghub.core.MessagingRelayProtocol
import de.faserf.messaginghub.core.MessengerApp
import de.faserf.messaginghub.core.ReplyCommand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.util.UUID

/** Active transport backing [DesktopRelayClient]. */
enum class RelayTransportStatus {
    DISCONNECTED,
    MQTT,
    HUB_REST_WS,
}

/**
 * Dual-transport cross-device relay client:
 * 1. Primary: Home Assistant MQTT broker via [DesktopMqttWireClient] (`<prefix>/synergy/#`).
 * 2. Fallback: Hermes Hub REST/WS (`/api/v1/relay/publish`, `/api/v1/relay/state`, `/api/v1/relay/ws`).
 *
 * Inbound messaging threads are persisted inside [DesktopEncryptedRingBuffer] (max 50 items).
 */
class DesktopRelayClient(
    private val ringBuffer: DesktopEncryptedRingBuffer = DesktopEncryptedRingBuffer(),
    private val http: OkHttpClient = OkHttpClient(),
    private val deviceId: String = "windows-desktop",
    private val privacyPolicyProvider: () -> MessagingPrivacyPolicy = { MessagingPrivacyPolicy(isTvDevice = false) },
    private val onSwitchCraftRelay: ((String, JSONObject) -> JSONObject)? = null,
) : Closeable {
    private val mqtt = DesktopMqttWireClient(
        onMessage = { topic, payload -> handleIncoming(topic, payload) },
        onStateChanged = { up ->
            if (up) _transportStatus.value = RelayTransportStatus.MQTT
            else if (hubWs == null) _transportStatus.value = RelayTransportStatus.DISCONNECTED
        },
    )
    private val _transportStatus = MutableStateFlow(RelayTransportStatus.DISCONNECTED)
    val transportStatus: StateFlow<RelayTransportStatus> = _transportStatus.asStateFlow()

    private val _messagingThreads = MutableStateFlow<List<ConversationThread>>(emptyList())
    val messagingThreads: StateFlow<List<ConversationThread>> = _messagingThreads.asStateFlow()

    private val _googleHomeSnapshot = MutableStateFlow(GoogleHomeSnapshot())
    val googleHomeSnapshot: StateFlow<GoogleHomeSnapshot> = _googleHomeSnapshot.asStateFlow()

    @Volatile private var hubBaseUrl: String = ""
    @Volatile private var hubBearerToken: String = ""
    @Volatile private var topicPrefix: String = "homeassistant"
    @Volatile private var hubWs: WebSocket? = null

    init {
        restoreFromRingBuffer()
    }

    /** Connects MQTT first; falls back to Hermes Hub WS/REST if MQTT is unconfigured or unreachable. */
    suspend fun connect(
        mqttConfig: DesktopMqttConfig,
        hubUrl: String = "",
        hubToken: String = "",
    ): RelayTransportStatus = withContext(Dispatchers.IO) {
        topicPrefix = mqttConfig.topicPrefix.trim().trim('/').ifEmpty { "homeassistant" }
        hubBaseUrl = hubUrl.trim().trimEnd('/')
        hubBearerToken = hubToken.trim()

        val subs = listOf(
            "$topicPrefix/synergy/messaging/#",
            "$topicPrefix/synergy/googlehome/#",
            "$topicPrefix/synergy/appstore/#",
            "$topicPrefix/synergy/switchcraft_relay/#",
        )
        if (mqttConfig.isConfigured && mqtt.connect(mqttConfig, subs)) {
            disconnectHubWs()
            _transportStatus.value = RelayTransportStatus.MQTT
            return@withContext RelayTransportStatus.MQTT
        }
        if (hubBaseUrl.isNotBlank()) {
            connectHubFallback()
            fetchHubSnapshot()
            _transportStatus.value = RelayTransportStatus.HUB_REST_WS
            return@withContext RelayTransportStatus.HUB_REST_WS
        }
        _transportStatus.value = RelayTransportStatus.DISCONNECTED
        RelayTransportStatus.DISCONNECTED
    }

    /** Publishes a topic/payload via MQTT if connected, otherwise via Hermes Hub REST fallback. */
    suspend fun publish(topic: String, payload: String): Result<String> = withContext(Dispatchers.IO) {
        if (mqtt.isConnected && mqtt.publish(topic, payload)) {
            return@withContext Result.success("mqtt")
        }
        val base = hubBaseUrl
        if (base.isBlank()) {
            return@withContext Result.failure(IOException("No relay transport connected"))
        }
        runCatching {
            val body = JSONObject().put("topic", topic).put("payload", payload).toString()
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url("$base/api/v1/relay/publish").post(body).apply {
                if (hubBearerToken.isNotBlank()) header("Authorization", "Bearer $hubBearerToken")
            }.build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Relay HTTP ${resp.code}")
                "hub_rest"
            }
        }
    }

    suspend fun sendMessagingReply(threadId: String, app: MessengerApp, text: String): Result<String> {
        val cmd = ReplyCommand(UUID.randomUUID().toString(), deviceId, threadId, app, text, System.currentTimeMillis())
        val topic = "$topicPrefix/synergy/${MessagingRelayProtocol.RELAY_NAMESPACE}/${MessagingRelayProtocol.SUBTOPIC_REPLY_CMD}"
        return publish(topic, MessagingRelayProtocol.encodeReplyCommand(cmd))
    }

    suspend fun sendMessagingMarkRead(threadId: String, app: MessengerApp): Result<String> {
        val cmd = MarkReadCommand(UUID.randomUUID().toString(), deviceId, threadId, app, System.currentTimeMillis())
        val topic = "$topicPrefix/synergy/${MessagingRelayProtocol.RELAY_NAMESPACE}/${MessagingRelayProtocol.SUBTOPIC_MARK_READ_CMD}"
        return publish(topic, MessagingRelayProtocol.encodeMarkReadCommand(cmd))
    }

    suspend fun sendGoogleHomeCommand(command: GoogleHomeCommand): Result<String> {
        val topic = "$topicPrefix/synergy/${GoogleHomeRelayProtocol.NAMESPACE}/${GoogleHomeRelayProtocol.SUBTOPIC_COMMAND_REQ}"
        return publish(topic, GoogleHomeRelayProtocol.encodeCommand(command, senderId = deviceId))
    }

    suspend fun triggerGoogleHomeAutomation(automationId: String): Result<String> {
        val topic = "$topicPrefix/synergy/${GoogleHomeRelayProtocol.NAMESPACE}/${GoogleHomeRelayProtocol.SUBTOPIC_AUTOMATION_REQ}"
        val body = JSONObject().put("automationId", automationId).put("senderId", deviceId).put("ts", System.currentTimeMillis()).toString()
        return publish(topic, body)
    }

    suspend fun sendRemoteInstall(targetDeviceId: String, payloadJson: String): Result<String> {
        val topic = "$topicPrefix/synergy/appstore/install"
        val envelope = runCatching { JSONObject(payloadJson).put("target_device_id", targetDeviceId).toString() }
            .getOrDefault(payloadJson)
        return publish(topic, envelope)
    }

    /** Processes an inbound relay packet (used by MQTT, Hub WS, and tests). */
    fun handleIncoming(topic: String, payload: String) {
        when {
            topic.contains("/synergy/messaging/inbox_sync") -> {
                val decoded = MessagingRelayProtocol.decodeInboxSync(payload, privacyPolicyProvider()) ?: return
                _messagingThreads.value = decoded.threads
                ringBuffer.append(
                    RelayBufferEntry(
                        id = "messaging:inbox_sync:${decoded.sourceDeviceId}",
                        topic = topic,
                        payloadJson = payload,
                        timestampMs = decoded.timestampMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                    ),
                )
            }
            topic.contains("/synergy/googlehome/state_sync") -> {
                GoogleHomeRelayProtocol.decodeSnapshot(payload).onSuccess { snap ->
                    _googleHomeSnapshot.value = snap
                }.onFailure { err ->
                    DesktopLog.w(TAG, err) { "Malformed googlehome state_sync payload" }
                }
            }
            topic.contains("/synergy/switchcraft_relay") -> {
                val handler = onSwitchCraftRelay ?: return
                val req = runCatching { JSONObject(payload) }.getOrNull() ?: return
                val action = req.optString("action").ifBlank { topic.substringAfterLast('/') }
                val args = req.optJSONObject("payload") ?: req
                val res = handler(action, args)
                req.optString("request_id").takeIf { it.isNotBlank() }?.let { res.put("request_id", it) }
                if (mqtt.isConnected) {
                    mqtt.publish("$topicPrefix/synergy/switchcraft_relay/response", res.toString())
                }
            }
        }
    }

    private fun restoreFromRingBuffer() {
        val latest = ringBuffer.list().firstOrNull { it.topic.contains("/synergy/messaging/inbox_sync") } ?: return
        val decoded = MessagingRelayProtocol.decodeInboxSync(latest.payloadJson, privacyPolicyProvider()) ?: return
        _messagingThreads.value = decoded.threads
    }

    private fun connectHubFallback() {
        disconnectHubWs()
        val wsUrl = hubBaseUrl.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/api/v1/relay/ws"
        val req = Request.Builder().url(wsUrl).apply {
            if (hubBearerToken.isNotBlank()) header("Authorization", "Bearer $hubBearerToken")
        }.build()
        hubWs = http.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val obj = runCatching { JSONObject(text) }.getOrNull() ?: return
                val topic = obj.optString("topic")
                val payload = obj.optString("payload")
                if (topic.isNotBlank() && payload.isNotBlank()) handleIncoming(topic, payload)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                DesktopLog.d(TAG) { "Hub relay WebSocket unavailable; REST fallback remains active: ${t.message}" }
            }
        })
    }

    private fun fetchHubSnapshot() {
        val req = Request.Builder().url("$hubBaseUrl/api/v1/relay/state").get().apply {
            if (hubBearerToken.isNotBlank()) header("Authorization", "Bearer $hubBearerToken")
        }.build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return
                val json = JSONObject(resp.body?.string().orEmpty())
                val arr = json.optJSONArray("events") ?: return
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val topic = item.optString("topic")
                    val payload = item.optString("payload")
                    if (topic.isNotBlank() && payload.isNotBlank()) handleIncoming(topic, payload)
                }
            }
        }.onFailure { err ->
            DesktopLog.d(TAG) { "Hub relay state fetch skipped: ${err.message}" }
        }
    }

    private fun disconnectHubWs() {
        hubWs?.close(1000, "Closing")
        hubWs = null
    }

    override fun close() {
        disconnectHubWs()
        mqtt.close()
        _transportStatus.value = RelayTransportStatus.DISCONNECTED
    }

    companion object {
        private const val TAG = "DesktopRelayClient"
    }
}
