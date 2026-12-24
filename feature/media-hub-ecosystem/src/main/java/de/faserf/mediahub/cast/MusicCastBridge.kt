package de.faserf.mediahub.cast

import de.faserf.cast.crypto.CastPairedPeerStore
import de.faserf.cast.crypto.InMemoryCastPairedPeerStore
import de.faserf.cast.discovery.CastDiscovery
import de.faserf.cast.discovery.CastDiscoverySource
import de.faserf.cast.discovery.CastPeerRegistry
import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastItem
import de.faserf.cast.model.CastPlaybackSnapshot
import de.faserf.cast.model.CastServerAccess
import de.faserf.cast.model.CastServerKind
import de.faserf.cast.protocol.CastProtocol
import de.faserf.cast.transport.CastSenderClient
import de.faserf.cast.transport.CastSessionState
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import de.faserf.common.FaserfLogger
import de.faserf.mediacore.sync.PlaybackTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure builders for centralized `cast-core` Music queue payloads and server access grants.
 */
object MusicCastPayloadBuilder {
    fun buildMusicQueue(
        queue: List<PlaybackTrack>,
        activeTrackId: String?,
        positionMs: Long,
        shuffle: Boolean = false,
        title: String? = null,
        context: String = "music_hub",
    ): CastItem.MusicQueue? {
        val valid = queue.filter { it.id.isNotBlank() }
        if (valid.isEmpty()) return null
        val startIndex = activeTrackId
            ?.let { id -> valid.indexOfFirst { it.id == id } }
            ?.takeIf { it in valid.indices }
            ?: 0
        val tracksMeta = JSONArray().apply {
            valid.forEach { t ->
                put(
                    JSONObject()
                        .put("id", t.id)
                        .put("title", t.title)
                        .put("artist", t.artist)
                        .put("album", t.album)
                        .put("artworkUrl", t.artworkUrl)
                        .put("durationMs", t.durationMs)
                        .put("source", t.source),
                )
            }
        }
        return CastItem.MusicQueue(
            trackIds = valid.map { it.id },
            startIndex = startIndex,
            startMs = positionMs.coerceAtLeast(0L),
            title = title?.takeIf { it.isNotBlank() } ?: valid[startIndex].title.takeIf { it.isNotBlank() },
            context = context,
            shuffle = shuffle,
            tracksMetaJson = tracksMeta.toString(),
        )
    }

    fun buildServerAccess(
        serverConfig: MediaServerConfig?,
        fallbackBaseUrl: String = "",
        fallbackToken: String = "",
    ): CastServerAccess? {
        val serverToken = serverConfig?.token?.trim().orEmpty()
        if (serverConfig != null && serverConfig.baseUrls.isNotEmpty() && serverToken.isNotBlank()) {
            return CastServerAccess(
                kind = when (serverConfig.kind) {
                    MediaServerKind.JELLYFIN -> CastServerKind.JELLYFIN
                    MediaServerKind.EMBY -> CastServerKind.EMBY
                },
                serverId = serverConfig.id,
                name = serverConfig.name.ifBlank { serverConfig.kind.name },
                baseUrls = serverConfig.baseUrls,
                token = serverToken,
                userId = serverConfig.userId?.trim()?.ifBlank { "me" } ?: "me",
                userName = serverConfig.userName.orEmpty(),
                deviceId = serverConfig.deviceId,
            )
        }
        val cleanUrl = fallbackBaseUrl.trim().trimEnd('/')
        val cleanToken = fallbackToken.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank()) return null
        return CastServerAccess(
            kind = CastServerKind.JELLYFIN,
            serverId = "media-hub",
            name = "Media Hub",
            baseUrls = listOf(cleanUrl),
            token = cleanToken,
            userId = "me",
        )
    }

    fun buildManualPeer(host: String, port: Int = CastProtocol.DEFAULT_PORT, name: String = host): CastServiceAnnouncement? {
        val cleanHost = host.trim()
        if (cleanHost.isBlank()) return null
        return CastServiceAnnouncement(
            id = "manual-${cleanHost.replace(":", "-")}-$port",
            name = name.ifBlank { cleanHost },
            host = cleanHost,
            port = port.coerceIn(1, 65535),
            wsPath = CastProtocol.DEFAULT_WS_PATH,
            source = CastDiscoverySource.MANUAL,
        )
    }
}

/**
 * Wraps `de.faserf:cast-core` [CastSenderClient] and [CastPeerRegistry] for casting
 * Music queues to Android TV, Phone, or Windows Desktop receivers.
 */
class MusicCastBridge(
    senderId: String,
    senderName: String,
    val peerRegistry: CastPeerRegistry = CastPeerRegistry(),
    private val castDiscovery: CastDiscovery? = null,
    pairedPeerStore: CastPairedPeerStore? = null,
    private val senderClient: CastSenderClient = CastSenderClient(
        senderId = senderId,
        senderName = senderName,
        peerStore = pairedPeerStore ?: InMemoryCastPairedPeerStore(),
    ),
) {
    private val bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val sessionState: StateFlow<CastSessionState> = senderClient.sessionState
    val snapshot: StateFlow<CastPlaybackSnapshot?> = senderClient.latestSnapshot
    val peers: StateFlow<List<CastServiceAnnouncement>> = if (castDiscovery != null) {
        combine(peerRegistry.peers, castDiscovery.peers) { manual, discovered ->
            (manual + discovered).distinctBy { it.id }
        }.stateIn(bridgeScope, SharingStarted.Eagerly, peerRegistry.peers.value)
    } else {
        peerRegistry.peers
    }

    fun connect(peer: CastServiceAnnouncement, useTls: Boolean = false) {
        senderClient.connect(peer, useTls = useTls)
    }

    fun registerManualPeer(host: String, port: Int = CastProtocol.DEFAULT_PORT, name: String = host): CastServiceAnnouncement? {
        val peer = MusicCastPayloadBuilder.buildManualPeer(host, port, name) ?: return null
        peerRegistry.upsert(peer)
        return peer
    }

    fun castMusicQueue(
        access: CastServerAccess,
        queue: List<PlaybackTrack>,
        activeTrackId: String?,
        positionMs: Long,
        shuffle: Boolean = false,
        title: String? = null,
    ): Result<CastItem.MusicQueue> {
        val payload = MusicCastPayloadBuilder.buildMusicQueue(queue, activeTrackId, positionMs, shuffle, title)
            ?: return Result.failure(IllegalStateException("Queue is empty"))
        val sent = senderClient.sendCommand(CastCommand.Load(access, payload))
        if (sent.isFailure) {
            FaserfLogger.w(TAG, "Failed to cast music queue", sent.exceptionOrNull())
            return Result.failure(sent.exceptionOrNull() ?: IllegalStateException("Cast send failed"))
        }
        return Result.success(payload)
    }

    fun send(command: CastCommand): Result<Unit> =
        senderClient.sendCommand(command).onFailure {
            FaserfLogger.w(TAG, "Cast command $command failed", it)
        }

    fun play() = send(CastCommand.Play)
    fun pause() = send(CastCommand.Pause)
    fun next() = send(CastCommand.QueueNext)
    fun previous() = send(CastCommand.QueuePrev)
    fun stop() = send(CastCommand.Stop)
    fun seekTo(positionMs: Long) = send(CastCommand.Seek(positionMs.coerceAtLeast(0L)))
    fun setShuffle(enabled: Boolean) = send(CastCommand.QueueShuffle(enabled))
    fun setVolume(volume: Float, muted: Boolean? = null) = send(CastCommand.SetVolume(volume.coerceIn(0f, 1f), muted))
    fun reorderQueue(fromIndex: Int, toIndex: Int) = send(CastCommand.QueueReorder(fromIndex, toIndex))
    fun removeFromQueue(index: Int) = send(CastCommand.QueueRemove(index))
    fun jumpToQueueIndex(index: Int) = send(CastCommand.QueueJump(index))

    fun disconnect(reason: String = "user_disconnect") {
        senderClient.disconnect(reason)
    }

    fun close() {
        senderClient.close()
    }

    companion object {
        private const val TAG = "MusicCastBridge"
    }
}
