package de.faserf.common

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean

data class DiscoveredService(
    val service: String,
    val instanceId: String,
    val version: String,
    val baseUrl: String,
    val capabilities: List<String>,
    val authModes: List<String>,
    val bootstrapApi: String = "",
    val backupApi: String = "",
    val lanUrl: String = "",
    val tailnetUrl: String = "",
)

/**
 * Mutual service discovery over MQTT retained topics (`{prefix}/discovery/#`)
 * with Android `NsdManager` mDNS discovery (`_faserf-mediahub._tcp.`, legacy
 * `_faserf-media._tcp.`, and `_faserf-hermes._tcp.`) plus safe LAN/Tailnet URL handling.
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
    private val resolveLock = Any()
    private val resolveQueue = ArrayDeque<Pair<NsdServiceInfo, String>>()
    private val resolving = AtomicBoolean(false)
    private val timeoutScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var scanTimeoutJob: Job? = null

    fun start() {
        stop()
        val prefix = configStore.current.topicPrefix.trim('/').ifEmpty { "faserf" }
        mqtt.registerHandler("$prefix/discovery/#") { topic, payload ->
            handleMqttAnnouncement(topic, payload)
        }
        startMdns(MDNS_MEDIA_HUB_STANDARD, "media_hub")
        startMdns(MDNS_MEDIA_HUB, "media_hub")
        startMdns(MDNS_MEDIA_HUB_LEGACY, "media_hub")
        startMdns(MDNS_HERMES, "hermes")
        scanTimeoutJob = timeoutScope.launch {
            delay(SCAN_TIMEOUT_MS)
            stopMdnsOnly()
        }
    }

    private fun stopMdnsOnly() {
        synchronized(resolveLock) { resolveQueue.clear() }
        resolving.set(false)
        val mgr = nsd ?: return
        listeners.forEach { runCatching { mgr.stopServiceDiscovery(it) } }
        listeners.clear()
    }

    private fun handleMqttAnnouncement(topic: String, payload: String) {
        if (topic.endsWith("/pair_request")) return
        val parsed = parseAnnouncement(payload) ?: return
        recordService(parsed)
    }

    private fun recordService(discovered: DiscoveredService) {
        val key = "${discovered.service}:${discovered.instanceId}"
        _services.value = _services.value + (key to discovered)
        val preferred = pickPreferredUrl(discovered.lanUrl, discovered.tailnetUrl, discovered.baseUrl)
        val tailnet = normalizeBaseUrl(discovered.tailnetUrl).orEmpty().ifBlank {
            if (isTailnetHost(discovered.baseUrl)) discovered.baseUrl else ""
        }
        when (discovered.service) {
            "media_hub" -> {
                val cur = configStore.current
                val needBase = cur.mediaHubUrl.isBlank() && preferred.isNotBlank()
                val needPublic = cur.mediaHubPublicUrl.isBlank() && tailnet.isNotBlank()
                if (needBase || needPublic) {
                    configStore.update {
                        it.copy(
                            mediaHubUrl = if (needBase) preferred else it.mediaHubUrl,
                            mediaHubPublicUrl = if (needPublic) tailnet else it.mediaHubPublicUrl,
                        )
                    }
                }
            }
            "hermes" -> {
                if (configStore.current.hermesUrl.isBlank() && preferred.isNotBlank()) {
                    configStore.update { it.copy(hermesUrl = preferred) }
                }
            }
        }
    }

    private fun startMdns(serviceType: String, logicalService: String) {
        val mgr = nsd ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String?) = Unit
            override fun onDiscoveryStopped(serviceType: String?) = Unit
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                FaserfLogger.w("mdns", "start failed type=$serviceType code=$errorCode")
            }

            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit

            override fun onServiceLost(serviceInfo: NsdServiceInfo?) {
                val name = serviceInfo?.serviceName?.takeIf { it.isNotBlank() } ?: return
                val key = "$logicalService:$name"
                _services.value = _services.value - key
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                enqueueResolve(mgr, serviceInfo, logicalService)
            }
        }
        runCatching {
            mgr.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
            listeners.add(listener)
        }.onFailure { err ->
            FaserfLogger.w("mdns", "discover error type=$serviceType: ${err.message}")
        }
    }

    private fun enqueueResolve(mgr: NsdManager, info: NsdServiceInfo, logicalService: String) {
        synchronized(resolveLock) {
            resolveQueue.addLast(info to logicalService)
        }
        drainResolveQueue(mgr)
    }

    private fun drainResolveQueue(mgr: NsdManager) {
        if (!resolving.compareAndSet(false, true)) return
        val next = synchronized(resolveLock) { resolveQueue.pollFirst() }
        if (next == null) {
            resolving.set(false)
            return
        }
        val (serviceInfo, logicalService) = next
        val started = runCatching {
            @Suppress("DEPRECATION")
            mgr.resolveService(
                serviceInfo,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo?, errorCode: Int) {
                        FaserfLogger.w("mdns", "resolve failed name=${info?.serviceName} code=$errorCode")
                        resolving.set(false)
                        drainResolveQueue(mgr)
                    }

                    override fun onServiceResolved(info: NsdServiceInfo) {
                        try {
                            @Suppress("DEPRECATION")
                            val host = info.host?.hostAddress.orEmpty()
                            val url = formatServiceUrl(host, info.port)
                            if (url != null) {
                                val tailnet = if (isTailnetHost(host)) url else ""
                                val lan = if (tailnet.isEmpty()) url else ""
                                recordService(
                                    DiscoveredService(
                                        service = logicalService,
                                        instanceId = info.serviceName?.ifBlank { host } ?: host,
                                        version = "mdns",
                                        baseUrl = url,
                                        capabilities = listOf(logicalService),
                                        authModes = listOf("oidc_pkce", "tv_qr_pairing"),
                                        lanUrl = lan,
                                        tailnetUrl = tailnet,
                                    ),
                                )
                            }
                        } finally {
                            resolving.set(false)
                            drainResolveQueue(mgr)
                        }
                    }
                },
            )
        }.isSuccess
        if (!started) {
            resolving.set(false)
            drainResolveQueue(mgr)
        }
    }

    fun stop() {
        scanTimeoutJob?.cancel()
        scanTimeoutJob = null
        stopMdnsOnly()
    }

    companion object {
        const val SCAN_TIMEOUT_MS = 15_000L
        const val MDNS_MEDIA_HUB_STANDARD = "_mediahub-hub._tcp."
        const val MDNS_MEDIA_HUB = "_faserf-mediahub._tcp."
        const val MDNS_MEDIA_HUB_LEGACY = "_faserf-media._tcp."
        const val MDNS_HERMES = "_faserf-hermes._tcp."

        fun normalizeBaseUrl(raw: String?): String? {
            val trimmed = raw?.trim().orEmpty().trimEnd('/')
            if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it == '\r' || it == '\n' }) return null
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            if (uri.host.isNullOrBlank()) return null
            return trimmed
        }

        fun formatServiceUrl(host: String, port: Int, scheme: String = "http"): String? {
            val cleanHost = host.trim().substringBefore('%')
            if (cleanHost.isEmpty() || port !in 1..65535) return null
            val formattedHost = if (cleanHost.contains(':') && !cleanHost.startsWith('[')) "[$cleanHost]" else cleanHost
            return normalizeBaseUrl("$scheme://$formattedHost:$port")
        }

        fun isTailnetHost(urlOrHost: String): Boolean {
            val candidate = urlOrHost.trim()
            if (candidate.isEmpty()) return false
            val host = if (candidate.contains("://")) {
                runCatching { URI(candidate).host }.getOrNull().orEmpty()
            } else {
                candidate.substringBefore(':').trim('[', ']')
            }.lowercase()
            if (host.isEmpty()) return false
            if (host.endsWith(".ts.net")) return true
            val octets = host.split('.')
            if (octets.size == 4) {
                val first = octets[0].toIntOrNull() ?: return false
                val second = octets[1].toIntOrNull() ?: return false
                val third = octets[2].toIntOrNull() ?: return false
                val fourth = octets[3].toIntOrNull() ?: return false
                if (third in 0..255 && fourth in 0..255) {
                    return first == 100 && second in 64..127
                }
            }
            return false
        }

        fun pickPreferredUrl(lanUrl: String?, tailnetUrl: String?, baseUrl: String?): String {
            val lan = normalizeBaseUrl(lanUrl)
            if (lan != null) return lan
            val base = normalizeBaseUrl(baseUrl)
            if (base != null && !isTailnetHost(base)) return base
            return base ?: normalizeBaseUrl(tailnetUrl).orEmpty()
        }

        fun parseAnnouncement(raw: String): DiscoveredService? = runCatching {
            val obj = JSONObject(raw)
            val service = obj.optString("service").trim()
            if (service.isBlank()) return null
            val lan = normalizeBaseUrl(obj.optString("lan_url")).orEmpty()
            val tailnet = normalizeBaseUrl(obj.optString("tailnet_url"))
                ?: normalizeBaseUrl(obj.optString("public_url"))
                ?: ""
            val rawBase = normalizeBaseUrl(obj.optString("base_url")).orEmpty()
            val baseUrl = rawBase.ifBlank { lan.ifBlank { tailnet } }
            if (baseUrl.isBlank()) return null
            val caps = obj.optJSONArray("capabilities")?.toStringList().orEmpty()
            val modes = obj.optJSONArray("auth_modes")?.toStringList().orEmpty()
            DiscoveredService(
                service = service,
                instanceId = obj.optString("instance_id", service).ifBlank { service },
                version = obj.optString("version", ""),
                baseUrl = baseUrl,
                capabilities = caps,
                authModes = modes,
                bootstrapApi = obj.optString("bootstrap_api"),
                backupApi = obj.optString("backup_api"),
                lanUrl = lan,
                tailnetUrl = tailnet,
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
