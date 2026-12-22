package de.faserf.common

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class DiscoveredService(
    val service: String,
    val instanceId: String,
    val version: String,
    val baseUrl: String,
    val capabilities: List<String>,
    val authModes: List<String>,
    val bootstrapApi: String = "",
    val backupApi: String = "",
)

/**
 * Mutual service discovery over MQTT retained topics (`{prefix}/discovery/#`)
 * with Android `NsdManager` mDNS fallback (`_faserf-media._tcp.`, `_faserf-hermes._tcp.`).
 */
class MutualDiscoveryClient(
    private val context: Context,
    private val configStore: EcosystemConfigStore,
    private val mqtt: MqttClientManager,
) {
    private val _services = MutableStateFlow<Map<String, DiscoveredService>>(emptyMap())
    val services: StateFlow<Map<String, DiscoveredService>> = _services.asStateFlow()

    private val nsd by lazy { context.getSystemService(Context.NSD_SERVICE) as? NsdManager }
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()

    fun start() {
        val prefix = configStore.current.topicPrefix.trim('/').ifEmpty { "faserf" }
        mqtt.registerHandler("$prefix/discovery/#") { topic, payload ->
            handleMqttAnnouncement(topic, payload)
        }
        startMdns(MDNS_MEDIA_HUB, "media_hub")
        startMdns(MDNS_HERMES, "hermes")
    }

    private fun handleMqttAnnouncement(topic: String, payload: String) {
        if (topic.endsWith("/pair_request")) return
        val parsed = parseAnnouncement(payload) ?: return
        val key = "${parsed.service}:${parsed.instanceId}"
        _services.value = _services.value + (key to parsed)
        if (parsed.service == "media_hub" && configStore.current.mediaHubUrl.isBlank()) {
            configStore.update { it.copy(mediaHubUrl = parsed.baseUrl) }
        }
        if (parsed.service == "hermes" && configStore.current.hermesUrl.isBlank()) {
            configStore.update { it.copy(hermesUrl = parsed.baseUrl) }
        }
    }

    private fun startMdns(serviceType: String, logicalService: String) {
        val mgr = nsd ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String?) = Unit
            override fun onDiscoveryStopped(serviceType: String?) = Unit
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
            override fun onServiceLost(serviceInfo: NsdServiceInfo?) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                runCatching {
                    mgr.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo?, errorCode: Int) = Unit
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val host = info.host?.hostAddress ?: return
                            val url = "http://$host:${info.port}"
                            val disc = DiscoveredService(
                                service = logicalService,
                                instanceId = info.serviceName ?: host,
                                version = "mdns",
                                baseUrl = url,
                                capabilities = listOf(logicalService),
                                authModes = listOf("oidc_pkce", "tv_qr_pairing"),
                            )
                            val key = "${disc.service}:${disc.instanceId}"
                            _services.value = _services.value + (key to disc)
                            if (logicalService == "media_hub" && configStore.current.mediaHubUrl.isBlank()) {
                                configStore.update { it.copy(mediaHubUrl = url) }
                            }
                        }
                    })
                }
            }
        }
        runCatching {
            mgr.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
            listeners.add(listener)
        }
    }

    fun stop() {
        val mgr = nsd ?: return
        listeners.forEach { runCatching { mgr.stopServiceDiscovery(it) } }
        listeners.clear()
    }

    companion object {
        const val MDNS_MEDIA_HUB = "_faserf-media._tcp."
        const val MDNS_HERMES = "_faserf-hermes._tcp."

        fun parseAnnouncement(raw: String): DiscoveredService? = runCatching {
            val obj = JSONObject(raw)
            val baseUrl = obj.optString("base_url").trim().trimEnd('/')
            val service = obj.optString("service").trim()
            if (baseUrl.isBlank() || service.isBlank()) return null
            val caps = obj.optJSONArray("capabilities")?.toStringList().orEmpty()
            val modes = obj.optJSONArray("auth_modes")?.toStringList().orEmpty()
            DiscoveredService(
                service = service,
                instanceId = obj.optString("instance_id", service),
                version = obj.optString("version", ""),
                baseUrl = baseUrl,
                capabilities = caps,
                authModes = modes,
                bootstrapApi = obj.optString("bootstrap_api"),
                backupApi = obj.optString("backup_api"),
            )
        }.getOrNull()

        private fun JSONArray.toStringList(): List<String> = buildList {
            for (i in 0 until length()) {
                val item = optString(i).trim()
                if (item.isNotBlank()) add(item)
            }
        }
    }
}
