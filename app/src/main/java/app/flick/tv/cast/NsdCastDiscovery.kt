// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import de.faserf.cast.discovery.CastDiscovery
import de.faserf.cast.discovery.CastDiscoverySource
import de.faserf.cast.discovery.CastPeerRegistry
import de.faserf.cast.discovery.CastServiceAdvertiser
import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cast.protocol.CastProtocol
import de.faserf.common.FaserfLogger
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.StateFlow

/**
 * Serializes Android [NsdManager.resolveService] calls so only one resolve is ever
 * in flight at a time (preventing `FAILURE_ALREADY_ACTIVE` / error code 3), deduplicates
 * queued service names, and ignores self-registered DNS-SD announcements.
 */
internal class NsdResolveQueue<T>(
    private val dispatch: (T) -> Boolean,
) {
    private val pending = ConcurrentLinkedQueue<Pair<String, T>>()
    private val queuedOrActive = ConcurrentHashMap.newKeySet<String>()
    private val selfNames = ConcurrentHashMap.newKeySet<String>()
    private val inFlight = AtomicBoolean(false)

    fun registerSelf(serviceName: String) {
        val norm = serviceName.trim().lowercase()
        if (norm.isNotBlank()) selfNames.add(norm)
    }

    fun unregisterSelf(serviceName: String) {
        selfNames.remove(serviceName.trim().lowercase())
    }

    fun clearSelf() {
        selfNames.clear()
    }

    fun isSelf(serviceName: String): Boolean =
        serviceName.trim().lowercase() in selfNames

    fun enqueue(serviceName: String, item: T): Boolean {
        val norm = serviceName.trim().lowercase()
        if (norm.isBlank() || norm in selfNames) return false
        if (!queuedOrActive.add(norm)) return false
        pending.add(norm to item)
        drain()
        return true
    }

    fun complete(serviceName: String) {
        queuedOrActive.remove(serviceName.trim().lowercase())
        inFlight.set(false)
        drain()
    }

    fun clearPending() {
        pending.clear()
        queuedOrActive.clear()
        inFlight.set(false)
    }

    private fun drain() {
        while (inFlight.compareAndSet(false, true)) {
            val next = pending.poll()
            if (next == null) {
                inFlight.set(false)
                return
            }
            val (norm, item) = next
            if (norm in selfNames) {
                queuedOrActive.remove(norm)
                inFlight.set(false)
                continue
            }
            val started = dispatch(item)
            if (!started) {
                queuedOrActive.remove(norm)
                inFlight.set(false)
            } else {
                return
            }
        }
    }
}

/**
 * Android [NsdManager]-backed discovery & DNS-SD advertiser for `_faserf-cast._tcp.`.
 */
class NsdCastDiscovery(
    context: Context,
    val registry: CastPeerRegistry = CastPeerRegistry(),
    private val serviceType: String = CastProtocol.DNS_SD_SERVICE_TYPE,
) : CastDiscovery, CastServiceAdvertiser {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val discovering = AtomicBoolean(false)
    private val registered = AtomicBoolean(false)

    private lateinit var resolveQueue: NsdResolveQueue<NsdServiceInfo>

    init {
        resolveQueue = NsdResolveQueue<NsdServiceInfo> { serviceInfo ->
        val manager = nsd ?: return@NsdResolveQueue false
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                FaserfLogger.w(TAG, "NSD resolve failed for ${info.serviceName}: $errorCode")
                resolveQueue.complete(info.serviceName.orEmpty().ifBlank { serviceInfo.serviceName.orEmpty() })
            }

            override fun onServiceResolved(info: NsdServiceInfo) {
                try {
                    val host = info.host?.hostAddress ?: return
                    val attrs = info.attributes
                    val id = attrs["id"]?.toString(Charsets.UTF_8).orEmpty().ifBlank { info.serviceName }
                    val name = attrs["name"]?.toString(Charsets.UTF_8).orEmpty().ifBlank { info.serviceName }
                    val path = attrs["path"]?.toString(Charsets.UTF_8).orEmpty().ifBlank { CastProtocol.DEFAULT_WS_PATH }
                    val deviceType = attrs["deviceType"]?.toString(Charsets.UTF_8)
                        ?.ifBlank { attrs["device_type"]?.toString(Charsets.UTF_8).orEmpty() }
                        .orEmpty()
                        .ifBlank { "receiver" }
                    val room = attrs["room"]?.toString(Charsets.UTF_8).orEmpty().trim()
                    if (room.isNotEmpty()) peerRooms[id] = room
                    val caps = attrs["caps"]?.toString(Charsets.UTF_8)
                        ?.split(',')
                        ?.map { it.trim() }
                        ?.filter { it.isNotBlank() }
                        ?.toSet()
                        ?: DEFAULT_CAPABILITIES
                    registry.upsert(
                        CastServiceAnnouncement(
                            id = id,
                            name = name,
                            host = host,
                            port = info.port,
                            wsPath = path,
                            capabilities = caps,
                            deviceType = deviceType,
                            source = CastDiscoverySource.MDNS,
                        ),
                    )
                } finally {
                    resolveQueue.complete(info.serviceName.orEmpty().ifBlank { serviceInfo.serviceName.orEmpty() })
                }
            }
        }
        runCatching {
            manager.resolveService(serviceInfo, listener)
            true
        }.onFailure {
            FaserfLogger.w(TAG, "NSD resolve invocation failed: ${it.message}", it)
        }.getOrDefault(false)
        }
    }

    override val peers: StateFlow<List<CastServiceAnnouncement>> = registry.peers
    private val peerRooms = ConcurrentHashMap<String, String>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val autoStopRunnable = Runnable { stop() }

    fun roomFor(peerId: String): String? = peerRooms[peerId]

    fun refreshNow() {
        stop()
        start()
    }

    @Volatile private var activeDiscoveryListener: NsdManager.DiscoveryListener? = null
    @Volatile private var activeRegistrationListener: NsdManager.RegistrationListener? = null

    private fun newDiscoveryListener(): NsdManager.DiscoveryListener = object : NsdManager.DiscoveryListener {
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            mainHandler.removeCallbacks(autoStopRunnable)
            if (activeDiscoveryListener === this) {
                activeDiscoveryListener = null
                discovering.set(false)
            }
            resolveQueue.clearPending()
            FaserfLogger.w(TAG, "NSD start discovery failed ($serviceType): $errorCode")
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
            if (activeDiscoveryListener === this) {
                activeDiscoveryListener = null
                discovering.set(false)
            }
            resolveQueue.clearPending()
            FaserfLogger.w(TAG, "NSD stop discovery failed ($serviceType): $errorCode")
        }

        override fun onDiscoveryStarted(serviceType: String) {
            FaserfLogger.i(TAG, "NSD discovery started for $serviceType")
        }

        override fun onDiscoveryStopped(serviceType: String) {
            resolveQueue.clearPending()
            FaserfLogger.i(TAG, "NSD discovery stopped for $serviceType")
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            val name = serviceInfo.serviceName.orEmpty()
            if (resolveQueue.isSelf(name)) {
                FaserfLogger.d(TAG, "Skipping self-registered NSD service: $name")
                return
            }
            resolveQueue.enqueue(name, serviceInfo)
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            registry.remove(serviceInfo.serviceName)
        }
    }

    private fun newRegistrationListener(): NsdManager.RegistrationListener = object : NsdManager.RegistrationListener {
        override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
            if (activeRegistrationListener === this) {
                activeRegistrationListener = null
                registered.set(false)
            }
            resolveQueue.unregisterSelf(serviceInfo.serviceName.orEmpty())
            FaserfLogger.w(TAG, "NSD registration failed: $errorCode")
        }

        override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
            if (activeRegistrationListener === this) {
                activeRegistrationListener = null
                registered.set(false)
            }
            resolveQueue.unregisterSelf(serviceInfo.serviceName.orEmpty())
            FaserfLogger.w(TAG, "NSD unregistration failed: $errorCode")
        }

        override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
            resolveQueue.registerSelf(serviceInfo.serviceName.orEmpty())
            FaserfLogger.i(TAG, "NSD registered Cast receiver as ${serviceInfo.serviceName}")
        }

        override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
            resolveQueue.unregisterSelf(serviceInfo.serviceName.orEmpty())
            FaserfLogger.i(TAG, "NSD unregistered Cast receiver ${serviceInfo.serviceName}")
        }
    }

    override fun start() {
        val manager = nsd ?: return
        if (!discovering.compareAndSet(false, true)) return
        val listener = newDiscoveryListener()
        activeDiscoveryListener = listener
        mainHandler.removeCallbacks(autoStopRunnable)
        mainHandler.postDelayed(autoStopRunnable, AUTO_STOP_TIMEOUT_MS)
        runCatching {
            manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            mainHandler.removeCallbacks(autoStopRunnable)
            if (activeDiscoveryListener === listener) activeDiscoveryListener = null
            discovering.set(false)
            FaserfLogger.w(TAG, "Failed starting NSD discovery: ${it.message}", it)
        }
    }

    override fun stop() {
        mainHandler.removeCallbacks(autoStopRunnable)
        val manager = nsd ?: return
        if (!discovering.compareAndSet(true, false)) return
        val listener = activeDiscoveryListener
        activeDiscoveryListener = null
        resolveQueue.clearPending()
        if (listener != null) {
            runCatching {
                manager.stopServiceDiscovery(listener)
            }.onFailure { FaserfLogger.w(TAG, "Failed stopping NSD discovery: ${it.message}", it) }
        }
    }

    override fun isRunning(): Boolean = discovering.get()

    override fun advertise(announcement: CastServiceAnnouncement) {
        val manager = nsd ?: return
        if (registered.get()) withdraw()
        val chosenName = announcement.name.ifBlank { announcement.id }
        resolveQueue.registerSelf(chosenName)
        val info = NsdServiceInfo().apply {
            serviceName = chosenName
            this.serviceType = this@NsdCastDiscovery.serviceType
            port = announcement.port
            setAttribute("id", announcement.id)
            setAttribute("name", announcement.name)
            setAttribute("path", announcement.wsPath)
            val advertisedCaps = announcement.capabilities.ifEmpty { DEFAULT_CAPABILITIES }
            setAttribute("caps", advertisedCaps.joinToString(","))
            setAttribute("deviceType", announcement.deviceType.ifBlank { "receiver" })
            setAttribute("v", CastProtocol.PROTOCOL_VERSION.toString())
        }
        val listener = newRegistrationListener()
        activeRegistrationListener = listener
        registered.set(true)
        runCatching {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            if (activeRegistrationListener === listener) activeRegistrationListener = null
            registered.set(false)
            resolveQueue.unregisterSelf(chosenName)
            FaserfLogger.w(TAG, "Failed advertising Cast receiver: ${it.message}", it)
        }
    }

    override fun withdraw() {
        val manager = nsd ?: return
        if (!registered.compareAndSet(true, false)) return
        val listener = activeRegistrationListener
        activeRegistrationListener = null
        resolveQueue.clearSelf()
        if (listener != null) {
            runCatching {
                manager.unregisterService(listener)
            }.onFailure { FaserfLogger.w(TAG, "Failed withdrawing Cast receiver: ${it.message}", it) }
        }
    }

    companion object {
        private const val TAG = "NsdCastDiscovery"
        const val AUTO_STOP_TIMEOUT_MS = 15_000L
        val DEFAULT_CAPABILITIES: Set<String> = setOf(
            "video",
            "live_tv",
            "music_queue",
            "virtual_apps",
            "web_url",
            "clipboard",
            "screen_mirror",
            "together",
            "continuity_camera",
        )
    }
}
