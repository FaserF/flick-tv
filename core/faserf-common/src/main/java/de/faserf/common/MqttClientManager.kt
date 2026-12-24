package de.faserf.common

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.util.concurrent.ConcurrentHashMap

enum class MqttLinkState { Disconnected, Connecting, Connected, Error }

/**
 * Resilient Paho MQTT client with LWT availability, event-driven reconnect (zero polling spin),
 * ConnectivityManager gating, explicit client teardown, and adaptive keepalive (120s Wi-Fi / 300s cellular).
 */
class MqttClientManager(
    private val configStore: EcosystemConfigStore,
    private val scope: CoroutineScope,
    private val onConnected: suspend () -> Unit = {},
    private val context: Context? = null,
) {
    private val _state = MutableStateFlow(MqttLinkState.Disconnected)
    val state: StateFlow<MqttLinkState> = _state.asStateFlow()

    private val _lastError = MutableStateFlow("")
    val lastError: StateFlow<String> = _lastError.asStateFlow()

    @Volatile private var client: MqttClient? = null
    private var connectJob: Job? = null
    private var wakeSignal = CompletableDeferred<Unit>()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastAuthFailSig: String = ""
    private val handlers = ConcurrentHashMap<String, (topic: String, payload: String) -> Unit>()

    fun registerHandler(topicFilter: String, handler: (topic: String, payload: String) -> Unit) {
        handlers[topicFilter] = handler
        val c = client
        if (c != null && c.isConnected) {
            runCatching { c.subscribe(topicFilter, 1) }
        }
    }

    fun start() {
        registerNetworkObserver()
        connectJob?.cancel()
        connectJob = scope.launch(Dispatchers.IO) {
            var backoffMs = 2_000L
            while (true) {
                val cfg = configStore.current
                if (!cfg.mqttConfigured) {
                    _state.value = MqttLinkState.Disconnected
                    awaitWake(timeoutMs = 60_000L)
                    continue
                }
                if (client?.isConnected == true) {
                    awaitWake(timeoutMs = 120_000L)
                    continue
                }
                if (!isNetworkAvailable()) {
                    _state.value = MqttLinkState.Disconnected
                    awaitWake(timeoutMs = 120_000L)
                    continue
                }
                val sig = "${cfg.mqttHost}:${cfg.mqttPort}:${cfg.mqttUsername}:${cfg.mqttPassword.hashCode()}"
                if (lastAuthFailSig.isNotEmpty() && lastAuthFailSig != sig) {
                    lastAuthFailSig = ""
                    backoffMs = 2_000L
                }
                if (lastAuthFailSig == sig) {
                    awaitWake(timeoutMs = 15 * 60_000L)
                    continue
                }
                val ok = connectOnce(cfg)
                if (ok) {
                    lastAuthFailSig = ""
                    backoffMs = 2_000L
                    awaitWake(timeoutMs = 300_000L)
                } else {
                    awaitWake(timeoutMs = backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(120_000L)
                }
            }
        }
    }

    private fun signalWake() {
        val current = wakeSignal
        if (!current.isCompleted) current.complete(Unit)
    }

    private suspend fun awaitWake(timeoutMs: Long) {
        val next = CompletableDeferred<Unit>()
        wakeSignal = next
        kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { next.await() }
    }

    private fun isNetworkAvailable(): Boolean {
        val ctx = context ?: return true
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun adaptiveKeepAliveSeconds(): Int {
        val ctx = context ?: return KEEPALIVE_WIFI_SEC
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return KEEPALIVE_WIFI_SEC
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return KEEPALIVE_WIFI_SEC
        return if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        ) {
            KEEPALIVE_CELLULAR_SEC
        } else {
            KEEPALIVE_WIFI_SEC
        }
    }

    private fun registerNetworkObserver() {
        val ctx = context ?: return
        if (networkCallback != null) return
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = signalWake()
        }
        networkCallback = cb
        runCatching { cm.registerDefaultNetworkCallback(cb) }
    }

    private fun unregisterNetworkObserver() {
        val cb = networkCallback ?: return
        val cm = context?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        runCatching { cm?.unregisterNetworkCallback(cb) }
        networkCallback = null
    }

    private fun closeExistingClient() {
        val prev = client ?: return
        client = null
        runCatching { if (prev.isConnected) prev.disconnectForcibly(500, 500) }
        runCatching { prev.close() }
    }

    private suspend fun connectOnce(cfg: FaserfRuntimeConfig): Boolean {
        closeExistingClient()
        _state.value = MqttLinkState.Connecting
        val scheme = if (cfg.mqttTls) "ssl" else "tcp"
        val uri = "$scheme://${cfg.mqttHost.trim()}:${cfg.mqttPort}"
        val clientId = "faserf_tv_${cfg.deviceId}"
        val availTopic = HaMqttDiscovery.availabilityTopic(cfg.topicPrefix, cfg.deviceId)
        val keepAlive = adaptiveKeepAliveSeconds()
        return runCatching {
            val c = MqttClient(uri, clientId, MemoryPersistence())
            val opts = MqttConnectOptions().apply {
                isAutomaticReconnect = false
                isCleanSession = true
                connectionTimeout = 10
                keepAliveInterval = keepAlive
                if (cfg.mqttUsername.isNotBlank()) {
                    userName = cfg.mqttUsername
                    password = cfg.mqttPassword.toCharArray()
                }
                setWill(availTopic, "offline".toByteArray(Charsets.UTF_8), 1, true)
            }
            FaserfLogger.i("Mqtt", "Connecting to $uri (keepalive=${keepAlive}s, device=${cfg.deviceId})")
            c.setCallback(object : MqttCallbackExtended {
                override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                    _state.value = MqttLinkState.Connected
                    _lastError.value = ""
                    handlers.keys.forEach { filter -> runCatching { c.subscribe(filter, 1) } }
                    publish(availTopic, "online", qos = 1, retained = true)
                    scope.launch(Dispatchers.IO) { onConnected() }
                }

                override fun connectionLost(cause: Throwable?) {
                    _state.value = MqttLinkState.Error
                    val msg = cause?.message ?: "Connection lost"
                    _lastError.value = msg
                    FaserfLogger.w("Mqtt", "Connection lost: $msg", cause)
                    signalWake()
                }

                override fun messageArrived(topic: String, message: MqttMessage) {
                    val payload = String(message.payload, Charsets.UTF_8)
                    handlers.forEach { (filter, cb) ->
                        if (topicMatches(filter, topic)) cb(topic, payload)
                    }
                }

                override fun deliveryComplete(token: IMqttDeliveryToken?) = Unit
            })
            c.connect(opts)
            client = c
            true
        }.getOrElse { err ->
            _state.value = MqttLinkState.Error
            val msg = err.message ?: "MQTT connect error"
            _lastError.value = msg
            val isAuthError = err.javaClass.simpleName == "MqttSecurityException" ||
                msg.contains("Not authorized", ignoreCase = true)
            if (isAuthError) {
                val sig = "${cfg.mqttHost}:${cfg.mqttPort}:${cfg.mqttUsername}:${cfg.mqttPassword.hashCode()}"
                if (lastAuthFailSig != sig) {
                    lastAuthFailSig = sig
                    FaserfLogger.i("Mqtt", "Broker requires credentials for $uri — pausing retries until credentials change")
                }
            } else {
                FaserfLogger.w("Mqtt", "Connect failed for $uri: $msg", err)
            }
            false
        }
    }

    fun publish(topic: String, payload: String, qos: Int = 1, retained: Boolean = false): Boolean {
        val c = client ?: return false
        if (!c.isConnected) return false
        return runCatching {
            val msg = MqttMessage(payload.toByteArray(Charsets.UTF_8)).apply {
                this.qos = qos
                isRetained = retained
            }
            c.publish(topic, msg)
            true
        }.getOrDefault(false)
    }

    fun stop() {
        unregisterNetworkObserver()
        connectJob?.cancel()
        connectJob = null
        val c = client
        client = null
        if (c != null) {
            val cfg = configStore.current
            if (cfg.mqttConfigured && c.isConnected) {
                runCatching {
                    val avail = HaMqttDiscovery.availabilityTopic(cfg.topicPrefix, cfg.deviceId)
                    c.publish(avail, MqttMessage("offline".toByteArray(Charsets.UTF_8)).apply { qos = 1; isRetained = true })
                }
            }
            runCatching { c.disconnect() }
            runCatching { c.close() }
        }
        _state.value = MqttLinkState.Disconnected
    }

    companion object {
        const val KEEPALIVE_WIFI_SEC = 120
        const val KEEPALIVE_CELLULAR_SEC = 300

        fun topicMatches(filter: String, topic: String): Boolean {
            if (filter == topic) return true
            val f = filter.split('/')
            val t = topic.split('/')
            for (i in f.indices) {
                if (f[i] == "#") return true
                if (i >= t.size) return false
                if (f[i] != "+" && f[i] != t[i]) return false
            }
            return f.size == t.size
        }
    }
}
