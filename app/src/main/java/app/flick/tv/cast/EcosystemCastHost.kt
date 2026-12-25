// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.content.Context
import app.flick.tv.EcosystemGlueHelpers
import app.flick.tv.FaserfEcosystemHost
import de.faserf.cast.crypto.CastPairedPeer
import de.faserf.cast.crypto.JsonFileCastPairedPeerStore
import de.faserf.cast.discovery.CastDiscoverySource
import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cast.model.CastCommand
import de.faserf.cast.protocol.CastProtocol
import de.faserf.cast.transport.CastClientSessionInfo
import de.faserf.cast.transport.CastPairingRequest
import de.faserf.cast.transport.CastReceiverHandler
import de.faserf.cast.transport.CastReceiverServer
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Cohesive delegate encapsulating the centralized [CastReceiverServer], peer pairing
 * state, and mDNS advertisement extracted from [FaserfEcosystemHost].
 */
internal class EcosystemCastHost(
    private val context: Context,
    private val host: FaserfEcosystemHost,
    private val configStore: EcosystemConfigStore,
    private val castPeerStore: JsonFileCastPairedPeerStore,
    private val castDiscovery: NsdCastDiscovery,
    private val googleCastBridge: GoogleCastNsdBridge,
) {
    private val _pairedCastPeers = MutableStateFlow<List<CastPairedPeer>>(emptyList())
    val pairedCastPeers: StateFlow<List<CastPairedPeer>> = _pairedCastPeers.asStateFlow()

    private val _castBoundPort = MutableStateFlow(-1)
    val castBoundPort: StateFlow<Int> = _castBoundPort.asStateFlow()

    private val _pendingCastPairing = MutableStateFlow<CastPairingRequest?>(null)
    val pendingCastPairing: StateFlow<CastPairingRequest?> = _pendingCastPairing.asStateFlow()

    @Volatile
    private var pendingPairingDeferred: CompletableDeferred<Boolean>? = null

    @Volatile
    private var castReceiverServer: CastReceiverServer? = null

    val isRunning: Boolean get() = castReceiverServer?.isRunning == true

    fun start() {
        if (castReceiverServer?.isRunning == true) return
        refreshPairedCastPeers()
        val cfg = configStore.current
        val receiverName = cfg.deviceName.ifBlank { android.os.Build.MODEL.orEmpty().ifBlank { "Smart Home Launcher" } }
        val server = CastReceiverServer(
            receiverId = cfg.deviceId,
            receiverName = receiverName,
            peerStore = castPeerStore,
            capabilities = NsdCastDiscovery.DEFAULT_CAPABILITIES,
            expectedHubFingerprint = EcosystemGlueHelpers.hubFingerprint(cfg),
            handler = object : CastReceiverHandler {
                override suspend fun onPairingRequest(request: CastPairingRequest): Boolean {
                    val deferred = CompletableDeferred<Boolean>()
                    pendingPairingDeferred = deferred
                    _pendingCastPairing.value = request
                    val accepted = try {
                        deferred.await()
                    } finally {
                        pendingPairingDeferred = null
                        _pendingCastPairing.value = null
                    }
                    if (accepted) refreshPairedCastPeers()
                    return accepted
                }

                override suspend fun onCommand(session: CastClientSessionInfo, command: CastCommand) {
                    FaserfLogger.i("CastReceiver", "Received ${command::class.simpleName} from ${session.peerName}")
                    EcosystemGlueHelpers.dispatchCastReceiverCommand(
                        context = context,
                        command = command,
                        videoBackendPreference = configStore.current.videoBackendPreference,
                        playbackController = host.playbackController,
                        sendEvent = { ev -> castReceiverServer?.sendEvent(session.sessionId, ev) },
                        callbacks = EcosystemGlueHelpers.buildCastLoadCallbacks(host) { ev ->
                            castReceiverServer?.sendEvent(session.sessionId, ev)
                        },
                    )
                }
            },
        )
        runCatching {
            val port = server.start()
            castReceiverServer = server
            _castBoundPort.value = port
            castDiscovery.start()
            googleCastBridge.start()
            castDiscovery.advertise(
                CastServiceAnnouncement(
                    id = cfg.deviceId,
                    name = receiverName,
                    host = EcosystemGlueHelpers.resolveCastAdvertiseIpv4(),
                    port = port,
                    wsPath = CastProtocol.DEFAULT_WS_PATH,
                    capabilities = NsdCastDiscovery.DEFAULT_CAPABILITIES,
                    source = CastDiscoverySource.MDNS,
                ),
            )
            FaserfLogger.i("EcosystemHost", "CastReceiverServer listening on :$port")
        }.onFailure { FaserfLogger.w("EcosystemHost", "CastReceiverServer start failed: ${it.message}", it) }
    }

    fun answerPairing(accepted: Boolean) {
        pendingPairingDeferred?.complete(accepted)
    }

    fun unpairPeer(peerId: String) {
        castReceiverServer?.unpairPeer(peerId) ?: castPeerStore.remove(peerId)
        refreshPairedCastPeers()
    }

    fun refreshPairedCastPeers() {
        _pairedCastPeers.value = runCatching { castPeerStore.getAll() }.getOrDefault(emptyList())
    }
}
