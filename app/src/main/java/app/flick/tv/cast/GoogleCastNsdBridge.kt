// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import de.faserf.cast.googlecast.GoogleCastResult
import de.faserf.cast.googlecast.GoogleCastTxtParser
import de.faserf.cast.googlecast.GoogleCastV2Client
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.common.FaserfLogger
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Discovers Google Cast speakers, speaker groups, Nest displays, and Chromecasts/Google TVs
 * via `_googlecast._tcp.` DNS-SD and parses `ca=` capabilities via [GoogleCastTxtParser].
 */
class GoogleCastNsdBridge(context: Context) {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val running = AtomicBoolean(false)
    private val devices = ConcurrentHashMap<String, HandoffTarget>()
    private val _targets = MutableStateFlow<List<HandoffTarget>>(emptyList())
    val targets: StateFlow<List<HandoffTarget>> = _targets.asStateFlow()

    private val listener = object : NsdManager.DiscoveryListener {
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            running.set(false)
            FaserfLogger.w(TAG, "Google Cast discovery start failed: $errorCode")
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
            running.set(false)
            FaserfLogger.w(TAG, "Google Cast discovery stop failed: $errorCode")
        }

        override fun onDiscoveryStarted(serviceType: String) {
            FaserfLogger.i(TAG, "Google Cast discovery started ($serviceType)")
        }

        override fun onDiscoveryStopped(serviceType: String) {
            FaserfLogger.i(TAG, "Google Cast discovery stopped")
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            val manager = nsd ?: return
            runCatching {
                manager.resolveService(
                    serviceInfo,
                    object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                            FaserfLogger.d(TAG, "Google Cast resolve failed for ${info.serviceName}: $errorCode")
                        }

                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val host = info.host?.hostAddress ?: return
                            val txt = info.attributes.mapValues { (_, bytes) ->
                                bytes?.toString(Charsets.UTF_8).orEmpty()
                            }
                            val target = GoogleCastTxtParser.parse(
                                serviceName = info.serviceName,
                                host = host,
                                port = info.port,
                                txtAttributes = txt,
                            ) ?: return
                            devices[target.id] = target
                            _targets.value = devices.values.sortedBy { it.name.lowercase() }
                        }
                    },
                )
            }.onFailure { err ->
                FaserfLogger.d(TAG, "Google Cast resolve call skipped: ${err.message}")
            }
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            val removed = devices.entries.removeIf { (_, t) ->
                t.id.endsWith(serviceInfo.serviceName) || t.name.equals(serviceInfo.serviceName, ignoreCase = true)
            }
            if (removed) {
                _targets.value = devices.values.sortedBy { it.name.lowercase() }
            }
        }
    }

    fun start() {
        val manager = nsd ?: return
        if (!running.compareAndSet(false, true)) return
        runCatching {
            manager.discoverServices(GoogleCastTxtParser.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure { err ->
            running.set(false)
            FaserfLogger.w(TAG, "Google Cast discovery unavailable: ${err.message}", err)
        }
    }

    fun stop() {
        val manager = nsd ?: return
        if (!running.compareAndSet(true, false)) return
        runCatching { manager.stopServiceDiscovery(listener) }
            .onFailure { FaserfLogger.d(TAG, "Google Cast discovery stop ignored: ${it.message}") }
    }

    suspend fun loadMedia(
        target: HandoffTarget,
        contentUrl: String,
        contentType: String,
        title: String,
        subtitle: String = "",
        artworkUrl: String = "",
        positionMs: Long = 0L,
    ): GoogleCastResult = withContext(Dispatchers.IO) {
        val host = target.host ?: return@withContext GoogleCastResult(false, "Cast device host missing")
        GoogleCastV2Client.loadMedia(
            host = host,
            port = target.port ?: GoogleCastTxtParser.DEFAULT_CAST_PORT,
            contentUrl = contentUrl,
            contentType = contentType,
            title = title,
            subtitle = subtitle,
            artworkUrl = artworkUrl,
            positionMs = positionMs,
        )
    }

    companion object {
        private const val TAG = "GoogleCastNsd"
    }
}
