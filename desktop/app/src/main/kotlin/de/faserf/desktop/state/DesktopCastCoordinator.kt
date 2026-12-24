package de.faserf.desktop.state

import de.faserf.cast.crypto.CastPairedPeer
import de.faserf.cast.crypto.JsonFileCastPairedPeerStore
import de.faserf.cast.crypto.TrustZone
import de.faserf.cast.crypto.TrustZonePolicy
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
import java.net.Inet4Address
import java.net.NetworkInterface
import java.nio.file.Path
import java.util.UUID

/**
 * Coordinates bidirectional Cast on Windows Desktop:
 * - Discovers Android TV / Phone / Desktop receivers via [DesktopCastBridge] (`JmDNS`).
 * - Advertises and runs [CastReceiverServer] with full capabilities and [TrustZonePolicy].
 * - Drives [CastSenderClient] with `connectAndAwaitReady` / `sendLoadAndAwaitAck`.
 * - Persists paired device keys (never `CastServerAccess` tokens) in [JsonFileCastPairedPeerStore].
 */
class DesktopCastCoordinator(
    private val receiverId: String = "win-${UUID.randomUUID().toString().take(8)}",
    private val receiverName: String = "Desktop Cinema",
    private val expectedHubFingerprint: String? = null,
    dataDir: Path = DesktopCache.dataDirectory(),
    private val onRemoteCommand: suspend (CastCommand) -> CastEvent? = { null },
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

    private lateinit var receiverServer: CastReceiverServer

    init {
        receiverServer = CastReceiverServer(
        receiverId = receiverId,
        receiverName = receiverName,
        peerStore = peerStore,
        capabilities = FULL_CAPABILITIES,
        expectedHubFingerprint = expectedHubFingerprint,
        handler = object : CastReceiverHandler {
            override suspend fun onPairingRequest(request: CastPairingRequest): Boolean {
                val zone = request.trustZone
                if (zone == TrustZone.HOME_LAN && !expectedHubFingerprint.isNullOrBlank() &&
                    !TrustZonePolicy.requiresExplicitApproval(request.remoteAddress, hubFingerprintMatches = true)
                ) {
                    DesktopLog.i(TAG) { "Auto-trusted LAN peer ${request.peerName} (${request.remoteAddress})" }
                    return true
                }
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
                DesktopLog.i(TAG) {
                    "Received cast command ${command::class.simpleName} from ${session.peerName} [${session.trustZone}]"
                }
                val responseEvent = onRemoteCommand(command)
                if (responseEvent != null) {
                    receiverServer.broadcastEvent(responseEvent)
                }
            }
        },
        port = CastProtocol.DEFAULT_PORT,
        allowPortFallback = true,
    )
    }

    val senderClient = CastSenderClient(
        senderId = receiverId,
        senderName = receiverName,
        peerStore = peerStore,
        hubFingerprint = expectedHubFingerprint,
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
    val advertisedHost: String get() = resolveLanIpv4()

    fun start() {
        refreshPairedPeers()
        receiverServer.start()
        bridge.start()
        val host = resolveLanIpv4()
        bridge.advertise(
            CastServiceAnnouncement(
                id = receiverId,
                name = receiverName,
                host = host,
                port = receiverServer.boundPort.coerceAtLeast(CastProtocol.DEFAULT_PORT),
                capabilities = FULL_CAPABILITIES,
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

    /**
     * Connects to [peer], awaits handshake readiness, sends [CastCommand.Load], and waits for
     * receiver ACK so the caller only pauses local playback after confirmed takeover.
     */
    suspend fun castItemWithAck(
        peer: CastServiceAnnouncement,
        item: CastItem,
        serverAccess: CastServerAccess,
        connectTimeoutMs: Long = 8_000L,
        ackTimeoutMs: Long = 8_000L,
    ): Result<CastEvent.LoadAck> {
        val current = senderState.value
        val alreadyConnected = current is CastSessionState.Connected && current.receiverId == peer.id
        if (!alreadyConnected) {
            val connected = senderClient.connectAndAwaitReady(peer, useTls = false, timeoutMs = connectTimeoutMs)
            if (connected.isFailure) {
                return Result.failure(connected.exceptionOrNull() ?: IllegalStateException("Cast connection failed"))
            }
        }
        return senderClient.sendLoadAndAwaitAck(CastCommand.Load(access = serverAccess, item = item), ackTimeoutMs)
    }

    fun requestTransferOut(requesterName: String = receiverName): Result<Unit> =
        senderClient.sendCommand(CastCommand.RequestTransferOut(receiverId, requesterName))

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

    fun publishTransferState(payloadJson: String) {
        receiverServer.broadcastEvent(CastEvent.TransferState(payloadJson))
    }

    fun publishLoadAck(ok: Boolean, code: String, message: String, itemType: String) {
        receiverServer.broadcastEvent(CastEvent.LoadAck(ok, code, message, itemType))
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

    companion object {
        private const val TAG = "DesktopCastCoordinator"

        val FULL_CAPABILITIES: Set<String> = setOf(
            "video",
            "live_tv",
            "music_queue",
            "virtual_apps",
            "web_url",
            "clipboard",
            "screen_mirror",
            "together",
            "continuity_camera",
            "hdr",
        )

        private val VIRTUAL_IFACE_PREFIXES = listOf(
            "lo", "docker", "br-", "veth", "virbr", "vmnet", "vboxnet", "tun", "tap", "utun", "wsl", "hyper-v",
        )

        /** Snapshot of a network interface used for deterministic unit testing of [resolveLanIpv4]. */
        data class InterfaceCandidate(
            val name: String,
            val displayName: String,
            val isUp: Boolean,
            val isLoopback: Boolean,
            val isVirtual: Boolean,
            val addresses: List<Inet4Address>,
        )

        /**
         * Enumerates active non-loopback, non-link-local, non-virtual site-local IPv4 addresses.
         * Never calls `InetAddress.getLocalHost()` (which frequently resolves to `127.0.0.1`).
         */
        fun resolveLanIpv4(candidates: List<InterfaceCandidate> = enumerateInterfaces()): String {
            fun pickFrom(filterVirtual: Boolean): String? = candidates
                .asSequence()
                .filter { it.isUp && !it.isLoopback }
                .filter { iface ->
                    if (!filterVirtual) return@filter true
                    val n = iface.name.lowercase()
                    val d = iface.displayName.lowercase()
                    !iface.isVirtual && VIRTUAL_IFACE_PREFIXES.none { n.startsWith(it) || d.contains(it) }
                }
                .flatMap { it.addresses.asSequence() }
                .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress && !it.isMulticastAddress }
                .sortedByDescending { if (it.isSiteLocalAddress) 2 else 1 }
                .map { it.hostAddress }
                .firstOrNull { !it.isNullOrBlank() && it != "127.0.0.1" }

            return pickFrom(filterVirtual = true) ?: pickFrom(filterVirtual = false) ?: "0.0.0.0"
        }

        private fun enumerateInterfaces(): List<InterfaceCandidate> = runCatching {
            val list = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            list.map { iface ->
                val v4 = iface.inetAddresses.toList().filterIsInstance<Inet4Address>()
                InterfaceCandidate(
                    name = iface.name.orEmpty(),
                    displayName = iface.displayName.orEmpty(),
                    isUp = runCatching { iface.isUp }.getOrDefault(false),
                    isLoopback = runCatching { iface.isLoopback }.getOrDefault(false),
                    isVirtual = runCatching { iface.isVirtual }.getOrDefault(false),
                    addresses = v4,
                )
            }
        }.getOrElse { err ->
            DesktopLog.w(TAG, err) { "Failed enumerating network interfaces for LAN IPv4" }
            emptyList()
        }
    }
}
