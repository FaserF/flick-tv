// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import de.faserf.cast.googlecast.GoogleCastCodec
import de.faserf.cast.googlecast.GoogleCastMediaResult
import de.faserf.cast.googlecast.GoogleCastResult
import de.faserf.cast.googlecast.GoogleCastSession
import de.faserf.cast.googlecast.GoogleCastTxtParser
import de.faserf.cast.googlecast.YouTubeCastClient
import de.faserf.cast.googlecast.YouTubeCastResult
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.common.FaserfLogger
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Discovers Google Cast speakers, groups, Nest displays, and Chromecasts/Google TVs
 * via `_googlecast._tcp.` DNS-SD with serialized [NsdResolveQueue] resolution and a
 * [WifiManager.MulticastLock]. Exposes [GoogleCastSession], [YouTubeCastClient], and
 * CAF v3 custom handoff receiver launching.
 */
class GoogleCastNsdBridge(
    context: Context,
    private val youTubeCastClient: YouTubeCastClient = YouTubeCastClient(),
    private val customReceiverAppId: String = GoogleCastCodec.DEFAULT_MEDIA_RECEIVER_APP_ID,
) {
    private val appCtx = context.applicationContext
    private val nsd = appCtx.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager = appCtx.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val running = AtomicBoolean(false)
    private val stopping = AtomicBoolean(false)
    private val pendingRestart = AtomicBoolean(false)
    private val timerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var autoStopJob: Job? = null
    private val sessionMutex = Mutex()
    private val activeSessionRef = AtomicReference<GoogleCastSession?>(null)
    private val devices = ConcurrentHashMap<String, HandoffTarget>()
    private val _targets = MutableStateFlow<List<HandoffTarget>>(emptyList())
    val targets: StateFlow<List<HandoffTarget>> = _targets.asStateFlow()

    @Volatile
    private var multicastLock: WifiManager.MulticastLock? = null

    @Volatile
    private var activeDiscoveryListener: NsdManager.DiscoveryListener? = null

    val activeSession: GoogleCastSession?
        get() = activeSessionRef.get()

    private lateinit var resolveQueue: NsdResolveQueue<NsdServiceInfo>

    init {
        resolveQueue = NsdResolveQueue { serviceInfo ->
            val manager = nsd ?: return@NsdResolveQueue false
            val listener = object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    FaserfLogger.d(TAG, "Google Cast resolve failed for ${info.serviceName}: $errorCode")
                    resolveQueue.complete(info.serviceName.orEmpty().ifBlank { serviceInfo.serviceName.orEmpty() })
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    try {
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
                        val room = txt["rm"].orEmpty().ifBlank { txt["room"].orEmpty() }.ifBlank { null }
                        val enriched = if (room != null) target.copy(roomName = room) else target
                        devices[enriched.id] = enriched
                        _targets.value = devices.values.sortedBy { it.name.lowercase() }
                    } finally {
                        resolveQueue.complete(info.serviceName.orEmpty().ifBlank { serviceInfo.serviceName.orEmpty() })
                    }
                }
            }
            runCatching {
                manager.resolveService(serviceInfo, listener)
                true
            }.onFailure { err ->
                FaserfLogger.d(TAG, "Google Cast resolve call skipped: ${err.message}")
            }.getOrDefault(false)
        }
    }

    private fun newDiscoveryListener(): NsdManager.DiscoveryListener = object : NsdManager.DiscoveryListener {
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            if (activeDiscoveryListener === this) {
                activeDiscoveryListener = null
                running.set(false)
                releaseMulticastLock()
            }
            resolveQueue.clearPending()
            FaserfLogger.w(TAG, "Google Cast discovery start failed: $errorCode")
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
            stopping.set(false)
            if (activeDiscoveryListener === this) {
                activeDiscoveryListener = null
                running.set(false)
            }
            resolveQueue.clearPending()
            FaserfLogger.w(TAG, "Google Cast discovery stop failed: $errorCode")
            if (pendingRestart.compareAndSet(true, false)) {
                start()
            } else {
                releaseMulticastLock()
            }
        }

        override fun onDiscoveryStarted(serviceType: String) {
            FaserfLogger.i(TAG, "Google Cast discovery started ($serviceType)")
        }

        override fun onDiscoveryStopped(serviceType: String) {
            stopping.set(false)
            resolveQueue.clearPending()
            FaserfLogger.i(TAG, "Google Cast discovery stopped")
            if (pendingRestart.compareAndSet(true, false)) {
                start()
            } else {
                releaseMulticastLock()
            }
        }

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            resolveQueue.enqueue(serviceInfo.serviceName.orEmpty(), serviceInfo)
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) {
            val removed = devices.entries.removeIf { (_, t) ->
                t.id.endsWith(serviceInfo.serviceName) || t.name.equals(serviceInfo.serviceName, ignoreCase = true)
            }
            if (removed) _targets.value = devices.values.sortedBy { it.name.lowercase() }
        }
    }

    fun start() {
        val manager = nsd ?: return
        if (stopping.get()) {
            pendingRestart.set(true)
            return
        }
        if (!running.compareAndSet(false, true)) return
        acquireMulticastLock()
        val listener = newDiscoveryListener()
        activeDiscoveryListener = listener
        runCatching {
            manager.discoverServices(GoogleCastTxtParser.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            autoStopJob?.cancel()
            autoStopJob = timerScope.launch {
                delay(DISCOVERY_TIMEOUT_MS)
                stop()
            }
        }.onFailure { err ->
            if (activeDiscoveryListener === listener) activeDiscoveryListener = null
            running.set(false)
            releaseMulticastLock()
            FaserfLogger.w(TAG, "Google Cast discovery unavailable: ${err.message}", err)
        }
    }

    fun stop() {
        autoStopJob?.cancel()
        autoStopJob = null
        pendingRestart.set(false)
        stopInternal()
    }

    private fun stopInternal() {
        autoStopJob?.cancel()
        autoStopJob = null
        val manager = nsd ?: return
        if (!running.compareAndSet(true, false)) {
            releaseMulticastLock()
            return
        }
        val listener = activeDiscoveryListener
        activeDiscoveryListener = null
        resolveQueue.clearPending()
        if (listener != null) {
            stopping.set(true)
            runCatching { manager.stopServiceDiscovery(listener) }
                .onFailure {
                    stopping.set(false)
                    FaserfLogger.d(TAG, "Google Cast discovery stop ignored: ${it.message}")
                    if (pendingRestart.compareAndSet(true, false)) {
                        start()
                    } else {
                        releaseMulticastLock()
                    }
                }
        } else {
            releaseMulticastLock()
        }
    }

    fun refreshNow() {
        if (running.get() || stopping.get()) {
            pendingRestart.set(true)
            if (running.get()) stopInternal()
        } else {
            start()
        }
    }

    fun openSession(target: HandoffTarget): GoogleCastSession? {
        val host = target.host ?: return null
        val port = target.port ?: GoogleCastTxtParser.DEFAULT_CAST_PORT
        return GoogleCastSession(host = host, port = port)
    }

    suspend fun loadMedia(
        target: HandoffTarget,
        contentUrl: String,
        contentType: String,
        title: String,
        subtitle: String = "",
        artworkUrl: String = "",
        positionMs: Long = 0L,
        streamType: String = "BUFFERED",
    ): GoogleCastMediaResult = withContext(Dispatchers.IO) {
        val session = openSession(target)
            ?: return@withContext GoogleCastMediaResult(false, "Cast device host missing", errorCode = "NO_HOST")
        val connected = session.connect()
        if (!connected.ok) {
            session.close()
            return@withContext GoogleCastMediaResult(false, connected.message, errorCode = "CONNECT_FAILED")
        }
        val launched = session.launchApp(GoogleCastCodec.DEFAULT_MEDIA_RECEIVER_APP_ID)
        if (!launched.ok) {
            session.close()
            return@withContext GoogleCastMediaResult(false, launched.message, errorCode = "LAUNCH_FAILED")
        }
        val mediaRes = session.loadMedia(
            contentUrl = contentUrl,
            contentType = contentType,
            title = title,
            subtitle = subtitle,
            artworkUrl = artworkUrl,
            positionMs = positionMs,
            streamType = streamType,
        )
        sessionMutex.withLock {
            if (mediaRes.ok) {
                activeSessionRef.getAndSet(session)?.close()
            } else {
                session.close()
            }
        }
        mediaRes
    }

    suspend fun castYouTube(
        target: HandoffTarget,
        videoId: String,
        startMs: Long = 0L,
    ): YouTubeCastResult = withContext(Dispatchers.IO) {
        val host = target.host
            ?: return@withContext YouTubeCastResult(false, "Cast device host missing", errorCode = "NO_HOST")
        youTubeCastClient.castVideo(
            host = host,
            port = target.port ?: GoogleCastTxtParser.DEFAULT_CAST_PORT,
            videoId = videoId,
            startMs = startMs,
        )
    }

    suspend fun launchHandoffReceiver(
        target: HandoffTarget,
        payloadJson: JSONObject,
        appId: String = customReceiverAppId,
    ): GoogleCastResult = withContext(Dispatchers.IO) {
        val session = openSession(target)
            ?: return@withContext GoogleCastResult(false, "Cast device host missing")
        val connected = session.connect()
        if (!connected.ok) {
            session.close()
            return@withContext connected
        }
        val launched = session.launchApp(appId = appId, customNamespace = GoogleCastCodec.NS_HANDOFF)
        if (!launched.ok) {
            session.close()
            return@withContext launched
        }
        val sent = session.sendCustomMessage(GoogleCastCodec.NS_HANDOFF, payloadJson)
        sessionMutex.withLock {
            if (sent.ok) {
                activeSessionRef.getAndSet(session)?.close()
            } else {
                session.close()
            }
        }
        sent
    }

    fun closeActiveSession() {
        val prev = activeSessionRef.getAndSet(null)
        runCatching { prev?.close() }
    }

    private fun acquireMulticastLock() {
        if (multicastLock?.isHeld == true) return
        val lock = multicastLock ?: runCatching {
            wifiManager?.createMulticastLock("faserf_google_cast")?.apply { setReferenceCounted(false) }
        }.getOrNull()
        multicastLock = lock
        runCatching { lock?.acquire() }
            .onFailure { FaserfLogger.d(TAG, "MulticastLock acquire skipped: ${it.message}") }
    }

    private fun releaseMulticastLock() {
        runCatching { if (multicastLock?.isHeld == true) multicastLock?.release() }
            .onFailure { FaserfLogger.d(TAG, "MulticastLock release skipped: ${it.message}") }
    }

    companion object {
        private const val TAG = "GoogleCastNsd"
        internal const val DISCOVERY_TIMEOUT_MS = 15_000L
    }
}
