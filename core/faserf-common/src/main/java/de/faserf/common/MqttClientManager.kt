package de.faserf.common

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
 * Resilient Paho MQTT client with LWT availability, automatic reconnect,
 * dynamic subscription registry, and QoS-safe publishing.
 */
class MqttClientManager(
    private val configStore: EcosystemConfigStore,
    private val scope: CoroutineScope,
    private val onConnected: suspend () -> Unit = {},
) {
    private val _state = MutableStateFlow(MqttLinkState.Disconnected)
    val state: StateFlow<MqttLinkState> = _state.asStateFlow()

    private val _lastError = MutableStateFlow("")
    val lastError: StateFlow<String> = _lastError.asStateFlow()

    private var client: MqttClient? = null
    private var connectJob: Job? = null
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
        connectJob?.cancel()
        connectJob = scope.launch(Dispatchers.IO) {
            var backoffMs = 2_000L
            while (true) {
                val cfg = configStore.current
                if (!cfg.mqttConfigured) {
                    _state.value = MqttLinkState.Disconnected
                    delay(5_000L)
                    continue
                }
                if (client?.isConnected == true) {
                    delay(10_000L)
                    continue
                }
                val sig = "${cfg.mqttHost}:${cfg.mqttPort}:${cfg.mqttUsername}:${cfg.mqttPassword.hashCode()}"
                if (lastAuthFailSig.isNotEmpty() && lastAuthFailSig != sig) {
                    lastAuthFailSig = ""
                    backoffMs = 2_000L
                }
                val ok = connectOnce(cfg)
                if (ok) {
                    lastAuthFailSig = ""
                    backoffMs = 2_000L
                    delay(10_000L)
                } else if (lastAuthFailSig == sig) {
                    // Wait 15 minutes on rejected credentials (or until config changes).
                    var waited = 0L
                    while (waited < 15 * 60_000L) {
                        delay(5_000L)
                        waited += 5_000L
                        val cur = configStore.current
                        val curSig = "${cur.mqttHost}:${cur.mqttPort}:${cur.mqttUsername}:${cur.mqttPassword.hashCode()}"
                        if (curSig != sig || !cur.mqttConfigured) break
                    }
                } else {
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(60_000L)
                }
            }
        }
    }

    private suspend fun connectOnce(cfg: FaserfRuntimeConfig): Boolean {
        _state.value = MqttLinkState.Connecting
        val scheme = if (cfg.mqttTls) "ssl" else "tcp"
        val uri = "$scheme://${cfg.mqttHost.trim()}:${cfg.mqttPort}"
        val clientId = "faserf_tv_${cfg.deviceId}"
        val availTopic = HaMqttDiscovery.availabilityTopic(cfg.topicPrefix, cfg.deviceId)
        return runCatching {
            val c = MqttClient(uri, clientId, MemoryPersistence())
            val opts = MqttConnectOptions().apply {
                isAutomaticReconnect = true
                isCleanSession = true
                connectionTimeout = 10
                keepAliveInterval = 30
                if (cfg.mqttUsername.isNotBlank()) {
                    userName = cfg.mqttUsername
                    password = cfg.mqttPassword.toCharArray()
                }
                setWill(availTopic, "offline".toByteArray(Charsets.UTF_8), 1, true)
            }
            FaserfLogger.i("Mqtt", "Connecting to $uri (auth=${cfg.mqttUsername.isNotBlank()}, device=${cfg.deviceId})")
            c.setCallback(object : MqttCallbackExtended {
                override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                    _state.value = MqttLinkState.Connected
                    _lastError.value = ""
                    FaserfLogger.i("Mqtt", "Connected to $serverURI (reconnect=$reconnect, handlers=${handlers.size})")
                    handlers.keys.forEach { filter -> runCatching { c.subscribe(filter, 1) } }
                    publish(availTopic, "online", qos = 1, retained = true)
                    scope.launch(Dispatchers.IO) { onConnected() }
                }

                override fun connectionLost(cause: Throwable?) {
                    _state.value = MqttLinkState.Error
                    val msg = cause?.message ?: "Connection lost"
                    _lastError.value = msg
                    FaserfLogger.w("Mqtt", "Connection lost: $msg", cause)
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
                    FaserfLogger.i("Mqtt", "Broker requires credentials for $uri — pausing retries until MQTT credentials are configured")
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
        connectJob?.cancel()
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
