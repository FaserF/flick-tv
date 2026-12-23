package de.faserf.desktop

import de.faserf.cast.discovery.CastDiscovery
import de.faserf.cast.discovery.CastDiscoverySource
import de.faserf.cast.discovery.CastPeerRegistry
import de.faserf.cast.discovery.CastServiceAdvertiser
import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cast.protocol.CastProtocol
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceInfo
import javax.jmdns.ServiceListener

/**
 * JVM Desktop Cast mDNS bridge implementing `de.faserf:cast-core` [CastDiscovery] and
 * [CastServiceAdvertiser] via `JmDNS` over `_faserf-cast._tcp.local.`.
 *
 * Bridges Cinema & Music casting between Android Phone, Android TV, and Windows `SmartHomeLauncher.exe`.
 */
class DesktopCastBridge(
    private val registry: CastPeerRegistry = CastPeerRegistry(),
    private val bindAddress: InetAddress? = null,
    private val jmdnsFactory: (InetAddress?) -> JmDNS = { addr ->
        if (addr != null) JmDNS.create(addr) else JmDNS.create()
    },
) : CastDiscovery, CastServiceAdvertiser, AutoCloseable {
    private val running = AtomicBoolean(false)
    @Volatile private var jmdns: JmDNS? = null
    @Volatile private var advertisedInfo: ServiceInfo? = null
    private val serviceType = "${CastProtocol.DNS_SD_SERVICE_TYPE}local."

    override val peers: StateFlow<List<CastServiceAnnouncement>> = registry.peers

    private val listener = object : ServiceListener {
        override fun serviceAdded(event: ServiceEvent) {
            jmdns?.requestServiceInfo(event.type, event.name, true)
        }

        override fun serviceRemoved(event: ServiceEvent) {
            val info = event.info
            val peerId = info?.getPropertyString(TXT_ID)?.takeIf { it.isNotBlank() } ?: event.name
            registry.remove(peerId)
        }

        override fun serviceResolved(event: ServiceEvent) {
            val info = event.info ?: return
            toAnnouncement(info)?.let(registry::upsert)
        }
    }

    override fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            val instance = jmdnsFactory(bindAddress)
            jmdns = instance
            instance.addServiceListener(serviceType, listener)
            DesktopLog.i(TAG) { "Started mDNS discovery for $serviceType" }
        } catch (e: IOException) {
            running.set(false)
            jmdns = null
            DesktopLog.w(TAG, e) { "Could not start JmDNS Cast discovery" }
        }
    }

    override fun stop() {
        if (!running.compareAndSet(true, false)) return
        withdraw()
        val instance = jmdns
        jmdns = null
        if (instance != null) {
            try {
                instance.removeServiceListener(serviceType, listener)
                instance.close()
            } catch (e: IOException) {
                DesktopLog.w(TAG, e) { "Error closing JmDNS Cast discovery" }
            }
        }
    }

    override fun isRunning(): Boolean = running.get()

    override fun advertise(announcement: CastServiceAnnouncement) {
        val instance = ensureJmdns() ?: return
        withdraw()
        val props = buildTxtProperties(announcement)
        val info = ServiceInfo.create(
            serviceType,
            announcement.name,
            announcement.port,
            0,
            0,
            props,
        )
        try {
            instance.registerService(info)
            advertisedInfo = info
            DesktopLog.i(TAG) { "Advertised Cast receiver '${announcement.name}' on port ${announcement.port}" }
        } catch (e: IOException) {
            DesktopLog.w(TAG, e) { "Failed to advertise Cast receiver via mDNS" }
        }
    }

    override fun withdraw() {
        val info = advertisedInfo ?: return
        advertisedInfo = null
        try {
            jmdns?.unregisterService(info)
        } catch (e: RuntimeException) {
            DesktopLog.w(TAG, e) { "Failed to withdraw mDNS Cast announcement" }
        }
    }

    override fun close() = stop()

    private fun ensureJmdns(): JmDNS? {
        jmdns?.let { return it }
        start()
        return jmdns
    }

    companion object {
        private const val TAG = "DesktopCastBridge"
        const val TXT_ID = "id"
        const val TXT_PATH = "path"
        const val TXT_VERSION = "v"
        const val TXT_TYPE = "type"
        const val TXT_CAPS = "caps"

        fun buildTxtProperties(announcement: CastServiceAnnouncement): Map<String, String> = mapOf(
            TXT_ID to announcement.id,
            TXT_PATH to announcement.wsPath,
            TXT_VERSION to announcement.protocolVersion.toString(),
            TXT_TYPE to announcement.deviceType,
            TXT_CAPS to announcement.capabilities.sorted().joinToString(","),
        )

        fun parseTxtAnnouncement(
            name: String,
            host: String,
            port: Int,
            txt: Map<String, String>,
        ): CastServiceAnnouncement? {
            if (host.isBlank() || port !in 1..65535) return null
            val id = txt[TXT_ID]?.takeIf { it.isNotBlank() } ?: return null
            val path = txt[TXT_PATH]?.takeIf { it.isNotBlank() } ?: CastProtocol.DEFAULT_WS_PATH
            val version = txt[TXT_VERSION]?.toIntOrNull() ?: CastProtocol.PROTOCOL_VERSION
            val deviceType = txt[TXT_TYPE]?.takeIf { it.isNotBlank() } ?: "receiver"
            val caps = txt[TXT_CAPS]
                ?.split(',')
                ?.map(String::trim)
                ?.filter(String::isNotEmpty)
                ?.toSet()
                .orEmpty()
            return CastServiceAnnouncement(
                id = id,
                name = name,
                host = host,
                port = port,
                wsPath = path,
                protocolVersion = version,
                capabilities = caps,
                deviceType = deviceType,
                source = CastDiscoverySource.MDNS,
            )
        }

        private fun toAnnouncement(info: ServiceInfo): CastServiceAnnouncement? {
            val host = info.hostAddresses.firstOrNull { it.isNotBlank() } ?: return null
            val txt = buildMap {
                val names = info.propertyNames
                while (names.hasMoreElements()) {
                    val key = names.nextElement()
                    val value = info.getPropertyString(key)
                    if (value != null) put(key, value)
                }
            }
            return parseTxtAnnouncement(info.name, host, info.port, txt)
        }
    }
}
