// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import de.faserf.cast.discovery.CastDiscovery
import de.faserf.cast.discovery.CastDiscoverySource
import de.faserf.cast.discovery.CastPeerRegistry
import de.faserf.cast.discovery.CastServiceAdvertiser
import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cast.protocol.CastProtocol
import de.faserf.common.FaserfLogger
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.StateFlow

/**
 * Android [NsdManager]-backed discovery & DNS-SD advertiser for `_faserf-cast._tcp.`.
 */
class NsdCastDiscovery(
    context: Context,
    private val registry: CastPeerRegistry = CastPeerRegistry(),
    private val serviceType: String = CastProtocol.DNS_SD_SERVICE_TYPE,
) : CastDiscovery, CastServiceAdvertiser {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val discovering = AtomicBoolean(false)
    private val registered = AtomicBoolean(false)

    override val peers: StateFlow<List<CastServiceAnnouncement>> = registry.peers

    private val discoveryListener = object : NsdManager.DiscoveryListener {
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            discovering.set(false)
            FaserfLogger.w(TAG, "NSD start discovery failed ($serviceType): $errorCode")
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
            discovering.set(false)
            FaserfLogger.w(TAG, "NSD stop discovery failed ($serviceType): $errorCode")
        }

        override fun onDiscoveryStarted(serviceType: String) {
            FaserfLogger.i(TAG, "NSD discovery started for $serviceType")
        }

        override fun onDiscoveryStopped(serviceType: String) {
            FaserfLogger.i(TAG, "NSD discovery stopped for $serviceType")
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            val manager = nsd ?: return
            runCatching {
                manager.resolveService(
                    serviceInfo,
                    object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                            FaserfLogger.w(TAG, "NSD resolve failed for ${info.serviceName}: $errorCode")
                        }

                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val host = info.host?.hostAddress ?: return
                            val attrs = info.attributes
                            val id = attrs["id"]?.toString(Charsets.UTF_8).orEmpty().ifBlank { info.serviceName }
                            val name = attrs["name"]?.toString(Charsets.UTF_8).orEmpty().ifBlank { info.serviceName }
                            val path = attrs["path"]?.toString(Charsets.UTF_8).orEmpty().ifBlank { CastProtocol.DEFAULT_WS_PATH }
                            val caps = attrs["caps"]?.toString(Charsets.UTF_8)
                                ?.split(',')
                                ?.map { it.trim() }
                                ?.filter { it.isNotBlank() }
                                ?.toSet()
                                ?: setOf("video", "live_tv", "music_queue")
                            registry.upsert(
                                CastServiceAnnouncement(
                                    receiverId = id,
                                    name = name,
                                    host = host,
                                    port = info.port,
                                    wsPath = path,
                                    capabilities = caps,
                                    source = CastDiscoverySource.DNS_SD,
                                ),
                            )
                        }
                    },
                )
            }.onFailure { FaserfLogger.w(TAG, "NSD resolve invocation failed: ${it.message}", it) }
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            registry.remove(serviceInfo.serviceName)
        }
    }

    private val registrationListener = object : NsdManager.RegistrationListener {
        override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
            registered.set(false)
            FaserfLogger.w(TAG, "NSD registration failed: $errorCode")
        }

        override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
            registered.set(false)
            FaserfLogger.w(TAG, "NSD unregistration failed: $errorCode")
        }

        override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
            FaserfLogger.i(TAG, "NSD registered Cast receiver as ${serviceInfo.serviceName}")
        }

        override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
            FaserfLogger.i(TAG, "NSD unregistered Cast receiver ${serviceInfo.serviceName}")
        }
    }

    override fun start() {
        val manager = nsd ?: return
        if (!discovering.compareAndSet(false, true)) return
        runCatching {
            manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
        }.onFailure {
            discovering.set(false)
            FaserfLogger.w(TAG, "Failed starting NSD discovery: ${it.message}", it)
        }
    }

    override fun stop() {
        val manager = nsd ?: return
        if (!discovering.compareAndSet(true, false)) return
        runCatching {
            manager.stopServiceDiscovery(discoveryListener)
        }.onFailure { FaserfLogger.w(TAG, "Failed stopping NSD discovery: ${it.message}", it) }
    }

    override fun isRunning(): Boolean = discovering.get()

    override fun advertise(announcement: CastServiceAnnouncement) {
        val manager = nsd ?: return
        if (registered.get()) withdraw()
        val info = NsdServiceInfo().apply {
            serviceName = announcement.name.ifBlank { announcement.receiverId }
            this.serviceType = this@NsdCastDiscovery.serviceType
            port = announcement.port
            setAttribute("id", announcement.receiverId)
            setAttribute("name", announcement.name)
            setAttribute("path", announcement.wsPath)
            setAttribute("caps", announcement.capabilities.joinToString(","))
            setAttribute("v", CastProtocol.PROTOCOL_VERSION.toString())
        }
        registered.set(true)
        runCatching {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, registrationListener)
        }.onFailure {
            registered.set(false)
            FaserfLogger.w(TAG, "Failed advertising Cast receiver: ${it.message}", it)
        }
    }

    override fun withdraw() {
        val manager = nsd ?: return
        if (!registered.compareAndSet(true, false)) return
        runCatching {
            manager.unregisterService(registrationListener)
        }.onFailure { FaserfLogger.w(TAG, "Failed withdrawing Cast receiver: ${it.message}", it) }
    }

    private companion object {
        const val TAG = "NsdCastDiscovery"
    }
}
