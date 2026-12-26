// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.phonelink

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Dual-Path energy-adaptive Phone Link foreground service:
 * - Always exposes direct LAN/Tailscale P2P server (`_faserf-link._tcp.`, :8766)
 * - Maintains outbound Hub WebSocket on Wi-Fi / Charging / VPN / TV Ethernet
 * - Falls back to zero-wake HTTP webhook POST when discharging away from home
 */
class PhoneLinkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .pingInterval(30, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private lateinit var config: PhoneLinkConfigStore
    private lateinit var lanServer: PhoneLinkLanServer
    @Volatile private var activeWs: WebSocket? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        config = PhoneLinkConfigStore(this)
        lanServer = PhoneLinkLanServer(this, config)
        ensureChannel()
        startSafeForeground(withMediaProjection = false)
        lanServer.start()
        PhoneLinkScreenStreamer.setFrameListener { sessionId, frameB64, protected ->
            sendHubFrame(sessionId, frameB64, protected)
        }
        scope.launch {
            PhoneLinkEventBus.events.collect { evt ->
                if (evt.type == "screen_frame") return@collect
                pushEvent(evt)
            }
        }
        scope.launch { transportLoop() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        runCatching { startSafeForeground(withMediaProjection = false) }.onFailure { err ->
            FaserfLogger.w(TAG, "startForeground failed in onStartCommand: ${err.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (instance === this) instance = null
        PhoneLinkScreenStreamer.stop()
        PhoneLinkScreenStreamer.setFrameListener(null)
        runCatching { activeWs?.close(1000, "Service stopping") }
        lanServer.stop()
        scope.cancel()
        super.onDestroy()
    }

    private fun startSafeForeground(withMediaProjection: Boolean) {
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val type = if (withMediaProjection && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            }
            runCatching { startForeground(NOTIF_ID, notif, type) }.onFailure { err ->
                FaserfLogger.w(TAG, "startForeground type=$type deferred: ${err.message}")
                runCatching { startForeground(NOTIF_ID, notif) }
            }
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun ensureChannel() {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(CHANNEL_ID, "Phone Link", NotificationManager.IMPORTANCE_LOW)
        mgr.createNotificationChannel(ch)
    }

    private fun buildNotification(): Notification {
        val isDe = de.faserf.hamqtt.NotificationUxHelpers.isGermanLocale()
        val openPi = de.faserf.hamqtt.NotificationUxHelpers.deepLinkIntent(this, "faserf-app://settings", NOTIF_ID)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(de.faserf.hamqtt.NotificationUxHelpers.resolveSmallIcon(this))
            .setContentTitle(if (isDe) "Phone Link aktiv" else "Phone Link active")
            .setSubText("Sync & Hub")
            .setContentText(if (isDe) "Direkter LAN- & Hub-Sync aktiviert" else "Direct LAN & Hub sync enabled")
            .setContentIntent(openPi)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    private suspend fun transportLoop() {
        while (scope.isActive) {
            val hubUrl = config.hubUrl
            val telemetry = PhoneLinkRpcDispatcher.collectTelemetry(this)
            val shouldKeepWs = hubUrl.isNotBlank() && (
                telemetry.optBoolean("charging") ||
                    telemetry.optBoolean("at_home") ||
                    telemetry.optString("network_type") in setOf("vpn", "ethernet", "wifi")
                )
            if (shouldKeepWs && activeWs == null) {
                connectHubWebSocket(hubUrl)
                PhoneLinkEventBus.updateStatus { it.copy(lastMode = "hub_ws") }
            } else if (!shouldKeepWs && activeWs != null) {
                activeWs?.close(1000, "battery_saver")
                activeWs = null
                PhoneLinkEventBus.updateStatus { it.copy(hubConnected = false, lastMode = "battery_webhook") }
            }
            delay(30_000L)
        }
    }

    private fun connectHubWebSocket(hubUrl: String) {
        val wsBase = hubUrl
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://")
        val token = config.hubToken
        val wsUrl = "$wsBase/api/v1/mobile/link?device_id=${config.deviceId}" +
            if (token.isNotBlank()) "&token=$token" else ""
        val req = Request.Builder().url(wsUrl).build()
        activeWs = client.newWebSocket(
            req,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    PhoneLinkEventBus.updateStatus { it.copy(hubConnected = true) }
                    webSocket.send(
                        JSONObject()
                            .put("type", "telemetry_report")
                            .put("data", PhoneLinkRpcDispatcher.collectTelemetry(this@PhoneLinkService))
                            .toString(),
                    )
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val json = runCatching { JSONObject(text) }.getOrNull() ?: return
                    val method = json.optString("method")
                    val id = json.optString("id")
                    if (method.isBlank() || method in setOf("hello.ack", "pong", "telemetry.ack")) return
                    val params = json.optJSONObject("params") ?: JSONObject()
                    val result = PhoneLinkRpcDispatcher.dispatch(this@PhoneLinkService, method, params, config)
                    if (id.isNotBlank()) {
                        webSocket.send(JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result).toString())
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (activeWs === webSocket) activeWs = null
                    PhoneLinkEventBus.updateStatus { it.copy(hubConnected = false) }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (activeWs === webSocket) activeWs = null
                    PhoneLinkEventBus.updateStatus { it.copy(hubConnected = false) }
                    FaserfLogger.d(TAG, "Hub WS disconnected: ${t.message}")
                }
            },
        )
    }

    private fun pushEvent(evt: PhoneLinkEvent) {
        val ws = activeWs
        val payload = JSONObject().put("type", evt.type).put("data", evt.data).put("device_id", config.deviceId)
        if (ws != null) {
            ws.send(payload.toString())
            return
        }
        val hubUrl = config.hubUrl
        if (hubUrl.isBlank()) return
        val reqBuilder = Request.Builder()
            .url("$hubUrl/api/v1/mobile/webhook")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
        if (config.hubToken.isNotBlank()) {
            reqBuilder.addHeader("X-Mobile-Token", config.hubToken)
        }
        runCatching { client.newCall(reqBuilder.build()).execute().close() }
    }

    private fun sendHubFrame(sessionId: String, frameB64: String, protected: Boolean) {
        val hubUrl = config.hubUrl
        if (hubUrl.isBlank() || sessionId.isBlank() || sessionId == "lan") return
        val body = JSONObject()
            .put("session_id", sessionId)
            .put("signal_type", "fallback_frame")
            .put("payload", JSONObject().put("frame_b64", frameB64).put("mime", "image/webp").put("protected", protected))
        val req = Request.Builder()
            .url("$hubUrl/api/v1/remote/webrtc/signal")
            .addHeader("Authorization", "Bearer ${config.hubToken}")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        runCatching { client.newCall(req).execute().close() }
    }

    companion object {
        private const val TAG = "PhoneLinkService"
        private const val CHANNEL_ID = "faserf_phone_link"
        private const val NOTIF_ID = 4402

        @Volatile private var instance: PhoneLinkService? = null

        fun start(context: Context) {
            if (instance != null) return
            runCatching {
                val intent = Intent(context, PhoneLinkService::class.java)
                context.startForegroundService(intent)
            }.onFailure { err ->
                FaserfLogger.w(TAG, "Deferred PhoneLinkService start: ${err.message}")
            }
        }

        fun promoteMediaProjectionAndAttach(context: Context, resultCode: Int, data: Intent) {
            instance?.startSafeForeground(withMediaProjection = true)
            PhoneLinkScreenStreamer.attachProjection(context, resultCode, data)
        }
    }
}
