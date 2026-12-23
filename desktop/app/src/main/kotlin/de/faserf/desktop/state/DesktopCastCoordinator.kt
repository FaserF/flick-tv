package de.faserf.desktop.state

import de.faserf.cast.crypto.CastPairedPeer
import de.faserf.cast.crypto.JsonFileCastPairedPeerStore
import de.faserf.cast.discovery.CastPeerRegistry
import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastEvent
import de.faserf.cast.model.CastItem
import de.faserf.cast.model.CastPlaybackSnapshot
import de.faserf.cast.model.CastPlaybackState
import de.faserf.cast.model.CastServerAccess
import de.faserf.cast.protocol.CastProtocol
import de.faserf.cast.transport.CastClientSessionInfo
import de.faserf.cast.transport.CastPairingRequest
import de.faserf.cast.transport.CastReceiverHandler
import de.faserf.cast.transport.CastReceiverServer
import de.faserf.cast.transport.CastSenderClient
import de.faserf.cast.transport.CastSessionState
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopCastBridge
import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Closeable
import java.net.InetAddress
import java.nio.file.Path
import java.util.UUID

/**
 * Coordinates bidirectional Cast on Windows Desktop:
 * - Discovers Android TV / Phone / Desktop receivers via [DesktopCastBridge] (`JmDNS`).
 * - Advertises and runs [CastReceiverServer] so phones/TVs can cast Cinema & Music to this PC.
 * - Drives [CastSenderClient] to cast Cinema videos, Live TV, and Music queues out to peers.
 * - Persists paired device keys (never `CastServerAccess` tokens) in [JsonFileCastPairedPeerStore].
 */
class DesktopCastCoordinator(
    private val receiverId: String = "win-${UUID.randomUUID().toString().take(8)}",
    private val receiverName: String = "Desktop Cinema",
    dataDir: Path = DesktopCache.dataDirectory(),
    private val onRemoteCommand: suspend (CastCommand) -> Unit = {},
) : Closeable {
    private val peerStore = JsonFileCastPairedPeerStore(dataDir.resolve("cast-paired-peers.json").toFile())
    private val registry = CastPeerRegistry()
    private val bridge = DesktopCastBridge(registry = registry)

    private val _pendingPairing = MutableStateFlow<CastPairingRequest?>(null)
    val pendingPairing: StateFlow<CastPairingRequest?> = _pendingPairing.asStateFlow()
    private var pendingDecision: CompletableDeferred<Boolean>? = null

    private val _pairedPeers = MutableStateFlow<List<CastPairedPeer>>(emptyList())
    val pairedPeers: StateFlow<List<CastPairedPeer>> = _pairedPeers.asStateFlow()

    val discoveredPeers: StateFlow<List<CastServiceAnnouncement>> = bridge.peers

    private val receiverServer = CastReceiverServer(
        receiverId = receiverId,
        receiverName = receiverName,
        peerStore = peerStore,
        handler = object : CastReceiverHandler {
            override suspend fun onPairingRequest(request: CastPairingRequest): Boolean {
                val deferred = CompletableDeferred<Boolean>()
                pendingDecision?.complete(false)
                pendingDecision = deferred
                _pendingPairing.value = request
                return try {
                    deferred.await().also { refreshPairedPeers() }
                } finally {
                    _pendingPairing.value = null
                    pendingDecision = null
                }
            }

            override suspend fun onCommand(session: CastClientSessionInfo, command: CastCommand) {
                DesktopLog.i(TAG) { "Received cast command ${command::class.simpleName} from ${session.peerName}" }
                onRemoteCommand(command)
            }
        },
        port = CastProtocol.DEFAULT_PORT,
        allowPortFallback = true,
    )

    val senderClient = CastSenderClient(
        senderId = receiverId,
        senderName = receiverName,
        peerStore = peerStore,
        onPairingConfirm = { req ->
            val deferred = CompletableDeferred<Boolean>()
            pendingDecision?.complete(false)
            pendingDecision = deferred
            _pendingPairing.value = CastPairingRequest(req.receiverId, req.receiverName, req.verificationCode)
            try {
                deferred.await().also { refreshPairedPeers() }
            } finally {
                _pendingPairing.value = null
                pendingDecision = null
            }
        },
    )

    val senderState: StateFlow<CastSessionState> = senderClient.sessionState
    val remoteSnapshot: StateFlow<CastPlaybackSnapshot?> = senderClient.latestSnapshot

    fun start() {
        refreshPairedPeers()
        receiverServer.start()
        bridge.start()
        val host = try {
            InetAddress.getLocalHost().hostAddress ?: "127.0.0.1"
        } catch (_: Exception) {
            "127.0.0.1"
        }
        bridge.advertise(
            CastServiceAnnouncement(
                id = receiverId,
                name = receiverName,
                host = host,
                port = receiverServer.boundPort.coerceAtLeast(CastProtocol.DEFAULT_PORT),
                capabilities = setOf("video", "live_tv", "music_queue", "hdr"),
                deviceType = "windows-desktop",
            ),
        )
    }

    fun resolvePairing(approved: Boolean) {
        pendingDecision?.complete(approved)
    }

    fun connectTo(peer: CastServiceAnnouncement) {
        senderClient.connect(peer)
    }

    fun castItem(item: CastItem, serverAccess: CastServerAccess) {
        senderClient.sendCommand(CastCommand.Load(access = serverAccess, item = item))
    }

    fun sendControl(command: CastCommand) {
        senderClient.sendCommand(command)
    }

    fun disconnectSender() {
        senderClient.disconnect()
    }

    fun unpair(peerId: String) {
        peerStore.remove(peerId)
        receiverServer.unpairPeer(peerId)
        refreshPairedPeers()
    }

    fun publishLocalSnapshot(title: String, positionMs: Long, durationMs: Long, paused: Boolean) {
        receiverServer.broadcastEvent(
            CastEvent.Snapshot(
                CastPlaybackSnapshot(
                    state = if (paused) CastPlaybackState.PAUSED else CastPlaybackState.PLAYING,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    title = title,
                ),
            ),
        )
    }

    fun refreshPairedPeers() {
        _pairedPeers.value = peerStore.getAll()
    }

    override fun close() {
        pendingDecision?.complete(false)
        senderClient.close()
        bridge.close()
        receiverServer.close()
    }

    private companion object {
        const val TAG = "DesktopCastCoordinator"
    }
}
