// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import de.faserf.cast.crypto.CastPairedPeerStore
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastItem
import de.faserf.cast.model.CastServerAccess
import de.faserf.cast.model.CastServerKind
import de.faserf.cast.transport.CastSenderClient
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.http.FaserfHttpPool
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Protocol-specific dispatch helpers backing [UniversalHandoffCoordinator].
 * Maintains a persistent pool of [CastSenderClient] instances wired with `hubFingerprint`
 * and enforces receiver ACK verification before reporting success.
 */
internal class UniversalHandoffDispatcher(
    private val configStore: EcosystemConfigStore,
    private val faserfDiscovery: NsdCastDiscovery,
    private val googleCastBridge: GoogleCastNsdBridge,
    private val dlnaBridge: DlnaAndroidBridge,
    private val serverClient: ServerHandoffClient,
    private val peerStore: CastPairedPeerStore,
) {
    private val http = FaserfHttpPool.client(connectTimeoutMs = 4_000L, readTimeoutMs = 6_000L)
    private val senderPool = ConcurrentHashMap<String, CastSenderClient>()

    fun hubFingerprint(): String? {
        val token = configStore.current.mediaHubToken.ifBlank { configStore.current.haToken }
        return token.takeIf { it.isNotBlank() }?.hashCode()?.toUInt()?.toString(16)
    }

    fun getOrCreateSender(peerId: String): CastSenderClient = senderPool.computeIfAbsent(peerId) {
        val cfg = configStore.current
        CastSenderClient(
            senderId = cfg.deviceId.ifBlank { "launcher-sender" },
            senderName = cfg.deviceName.ifBlank { "Smart Home Launcher" },
            peerStore = peerStore,
            hubFingerprint = hubFingerprint(),
        )
    }

    fun closeAll() {
        senderPool.values.forEach { client -> runCatching { client.close() } }
        senderPool.clear()
    }

    suspend fun dispatch(target: HandoffTarget, payload: UniversalHandoffPayload): UniversalHandoffOutcome =
        when (target.protocol) {
            HandoffProtocol.FASERF_PEER -> dispatchToFaserfPeer(target, payload)
            HandoffProtocol.SERVER_RELAY,
            HandoffProtocol.AIRPLAY_2,
            HandoffProtocol.MATTER_CASTING,
            -> dispatchToServerRelay(target, payload)
            HandoffProtocol.GOOGLE_CAST -> dispatchToGoogleCast(target, payload)
            HandoffProtocol.DLNA_UPNP -> dispatchToDlna(target, payload)
            HandoffProtocol.HOME_ASSISTANT -> dispatchToHomeAssistant(target, payload)
        }

    private suspend fun dispatchToFaserfPeer(
        target: HandoffTarget,
        payload: UniversalHandoffPayload,
    ): UniversalHandoffOutcome = withContext(Dispatchers.IO) {
        val peer = faserfDiscovery.peers.value.firstOrNull { it.id == target.id }
            ?: return@withContext UniversalHandoffOutcome(false, "Peer ${target.name} offline", target)
        val castItem = buildCastItem(payload)
        val cfg = configStore.current
        val serverAccess = CastServerAccess(
            kind = CastServerKind.JELLYFIN,
            serverId = payload.serverId?.takeIf { it.isNotBlank() } ?: cfg.deviceId.ifBlank { "launcher-local" },
            name = cfg.deviceName.ifBlank { "Smart Home Launcher" },
            baseUrls = listOf(cfg.jellyfinUrl.ifBlank { cfg.mediaHubUrl }.ifBlank { "http://localhost" }),
            token = cfg.jellyfinApiKey.ifBlank { cfg.mediaHubToken }.ifBlank { "ephemeral" },
            userId = cfg.deviceId.ifBlank { "user" },
            deviceId = cfg.deviceId.ifBlank { "launcher-sender" },
        )
        val client = getOrCreateSender(peer.id)
        val ready = client.connectAndAwaitReady(peer, useTls = false, timeoutMs = 8_000L)
        if (ready.isFailure) {
            val msg = ready.exceptionOrNull()?.message ?: "Could not connect to ${target.name}"
            return@withContext UniversalHandoffOutcome(false, msg, target)
        }
        val ackResult = client.sendLoadAndAwaitAck(CastCommand.Load(access = serverAccess, item = castItem))
        ackResult.fold(
            onSuccess = { ack ->
                UniversalHandoffOutcome(
                    ok = ack.ok,
                    message = if (ack.ok) "Handed off to ${target.name}" else ack.message.ifBlank { "Rejected by ${target.name}" },
                    target = target,
                    ackedByReceiver = ack.ok,
                )
            },
            onFailure = { err ->
                FaserfLogger.w(TAG, "Peer LoadAck failed for ${target.name}: ${err.message}", err)
                UniversalHandoffOutcome(false, err.message ?: "No ACK from ${target.name}", target)
            },
        )
    }

    private suspend fun dispatchToServerRelay(
        target: HandoffTarget,
        payload: UniversalHandoffPayload,
    ): UniversalHandoffOutcome {
        val result = serverClient.sendHandoff(target, payload)
        return result.fold(
            onSuccess = {
                UniversalHandoffOutcome(true, "Sent to ${target.name} via ${target.protocol.badgeLabel}", target, ackedByReceiver = true)
            },
            onFailure = { err ->
                UniversalHandoffOutcome(false, err.message ?: "Relay failed for ${target.name}", target)
            },
        )
    }

    private suspend fun dispatchToGoogleCast(
        target: HandoffTarget,
        payload: UniversalHandoffPayload,
    ): UniversalHandoffOutcome {
        if (payload.kind == HandoffContentKind.VIDEO_YOUTUBE && !payload.videoId.isNullOrBlank()) {
            val yt = googleCastBridge.castYouTube(target, payload.videoId.orEmpty(), payload.positionMs)
            if (yt.ok) {
                return UniversalHandoffOutcome(true, "YouTube casting to ${target.name}", target, ackedByReceiver = true)
            }
            if (yt.shouldFallbackToProxy && configStore.current.mediaHubUrl.isNotBlank()) {
                return dispatchToServerRelay(target, payload)
            }
            return UniversalHandoffOutcome(false, yt.message, target)
        }
        if (payload.kind == HandoffContentKind.VIRTUAL_APP || payload.kind == HandoffContentKind.WEB_URL) {
            val customJson = JSONObject()
                .put("type", "HANDOFF")
                .put("kind", payload.kind.name.lowercase())
                .put("title", payload.title)
                .put("url", payload.webUrl.orEmpty().ifBlank { payload.streamUrl })
                .apply { payload.virtualAppId?.let { put("appId", it) } }
            val res = googleCastBridge.launchHandoffReceiver(target, customJson)
            return UniversalHandoffOutcome(res.ok, if (res.ok) "Opened on ${target.name}" else res.message, target, ackedByReceiver = res.ok)
        }
        val url = payload.streamUrl
        if (url.isBlank()) {
            return UniversalHandoffOutcome(false, "No direct stream URL for ${target.name}", target)
        }
        val streamType = if (payload.kind == HandoffContentKind.LIVE_TV || payload.kind == HandoffContentKind.CAMERA_STREAM) "LIVE" else "BUFFERED"
        val res = googleCastBridge.loadMedia(
            target = target,
            contentUrl = url,
            contentType = payload.contentType.ifBlank {
                if (payload.kind == HandoffContentKind.MUSIC_AUDIO) "audio/mpeg" else "video/mp4"
            },
            title = payload.title,
            subtitle = payload.subtitle,
            artworkUrl = payload.artworkUrl,
            positionMs = payload.positionMs,
            streamType = streamType,
        )
        return UniversalHandoffOutcome(res.ok, if (res.ok) "Casting to ${target.name}" else res.message, target, ackedByReceiver = res.ok)
    }

    private suspend fun dispatchToDlna(
        target: HandoffTarget,
        payload: UniversalHandoffPayload,
    ): UniversalHandoffOutcome {
        if (payload.streamUrl.isBlank()) {
            return UniversalHandoffOutcome(false, "No direct stream URL for DLNA ${target.name}", target)
        }
        val res = dlnaBridge.loadMedia(
            target = target,
            mediaUrl = payload.streamUrl,
            contentType = payload.contentType.ifBlank {
                if (payload.kind == HandoffContentKind.MUSIC_AUDIO) "audio/mpeg" else "video/mp4"
            },
            title = payload.title,
            artist = payload.subtitle,
            artworkUrl = payload.artworkUrl,
            positionMs = payload.positionMs,
        )
        return UniversalHandoffOutcome(res.ok, if (res.ok) "DLNA playing on ${target.name}" else res.message, target, ackedByReceiver = res.ok)
    }

    private suspend fun dispatchToHomeAssistant(
        target: HandoffTarget,
        payload: UniversalHandoffPayload,
    ): UniversalHandoffOutcome = withContext(Dispatchers.IO) {
        val entityId = target.haEntityId ?: return@withContext UniversalHandoffOutcome(false, "Missing HA entity ID", target)
        val cfg = configStore.current
        val base = cfg.haUrl.trimEnd('/')
        if (base.isBlank() || cfg.haToken.isBlank()) {
            return@withContext UniversalHandoffOutcome(false, "Home Assistant not configured", target)
        }
        val mediaContentId = when {
            payload.streamUrl.isNotBlank() -> payload.streamUrl
            payload.kind == HandoffContentKind.VIDEO_YOUTUBE && !payload.videoId.isNullOrBlank() ->
                "https://www.youtube.com/watch?v=${payload.videoId}"
            else -> payload.itemId.orEmpty()
        }
        val mediaContentType = when (payload.kind) {
            HandoffContentKind.MUSIC_AUDIO -> "music"
            HandoffContentKind.LIVE_TV -> "channel"
            else -> "video"
        }
        val body = JSONObject()
            .put("entity_id", entityId)
            .put("media_content_id", mediaContentId)
            .put("media_content_type", mediaContentType)
            .put("extra", JSONObject().put("title", payload.title).put("thumb", payload.artworkUrl))
        val req = Request.Builder()
            .url("$base/api/services/media_player/play_media")
            .header("Authorization", "Bearer ${cfg.haToken}")
            .post(body.toString().toRequestBody(JSON_MIME))
            .build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    UniversalHandoffOutcome(true, "Playing on ${target.name}", target, ackedByReceiver = true)
                } else {
                    UniversalHandoffOutcome(false, "HA error HTTP ${resp.code}", target)
                }
            }
        }.getOrElse { err ->
            FaserfLogger.w(TAG, "HA play_media failed for $entityId: ${err.message}", err)
            UniversalHandoffOutcome(false, "Home Assistant unreachable", target)
        }
    }

    private fun buildCastItem(payload: UniversalHandoffPayload): CastItem = when (payload.kind) {
        HandoffContentKind.MUSIC_AUDIO -> CastItem.MusicQueue(
            trackIds = payload.trackIds.ifEmpty { listOf(payload.itemId ?: payload.title.ifBlank { "current" }) },
            startIndex = payload.startIndex.coerceAtLeast(0),
            startMs = payload.positionMs.coerceAtLeast(0L),
            title = payload.title,
            context = payload.subtitle,
            shuffle = payload.shuffle,
            repeatMode = payload.repeatMode,
            provider = payload.provider,
            lyricsOffsetMs = payload.lyricsOffsetMs,
            paletteArgb = payload.paletteArgb,
            tracksMetaJson = payload.tracksMetaJson,
        )
        HandoffContentKind.VIDEO_YOUTUBE -> CastItem.YouTubeVideo(
            videoId = payload.videoId.orEmpty().ifBlank { payload.itemId.orEmpty() },
            startMs = payload.positionMs.coerceAtLeast(0L),
            title = payload.title,
            channelName = payload.subtitle,
            sponsorBlock = payload.sponsorBlock,
        )
        HandoffContentKind.LIVE_TV -> CastItem.LiveTv(channelId = payload.itemId.orEmpty().ifBlank { payload.title })
        HandoffContentKind.CAMERA_STREAM -> CastItem.CameraStream(
            entityId = payload.itemId.orEmpty().ifBlank { "camera.default" },
            streamUrl = payload.streamUrl.ifBlank { payload.webUrl.orEmpty() },
            title = payload.title,
            snapshotUrl = payload.artworkUrl.takeIf { it.isNotBlank() },
        )
        HandoffContentKind.VIRTUAL_APP -> CastItem.VirtualApp(
            appId = payload.virtualAppId.orEmpty().ifBlank { payload.itemId.orEmpty().ifBlank { "home" } },
            route = payload.virtualAppRoute,
            title = payload.title,
            stateJson = payload.virtualAppStateJson,
            deepLinkUri = payload.webUrl,
        )
        HandoffContentKind.WEB_URL -> CastItem.WebUrl(url = payload.webUrl.orEmpty().ifBlank { payload.streamUrl }, title = payload.title)
        HandoffContentKind.CLIPBOARD_TEXT,
        HandoffContentKind.SHARED_FILE,
        -> CastItem.ClipboardFile(
            kind = if (payload.kind == HandoffContentKind.SHARED_FILE) "file" else "text",
            text = payload.clipboardText,
            fileName = payload.fileName,
            mimeType = payload.fileMimeType,
            downloadUrl = payload.fileTransferUrl.orEmpty().ifBlank { payload.streamUrl.ifBlank { null } },
        )
        HandoffContentKind.SCREEN_MIRROR -> CastItem.ScreenMirror(wsUrl = payload.streamUrl.ifBlank { payload.webUrl.orEmpty() })
        HandoffContentKind.VOICE_CALL,
        HandoffContentKind.CONTINUITY_CAMERA,
        -> CastItem.VoiceCallTransfer(
            callId = payload.itemId.orEmpty().ifBlank { "live" },
            mode = if (payload.kind == HandoffContentKind.CONTINUITY_CAMERA) "continuity_camera" else "audio",
            streamUrl = payload.streamUrl.takeIf { it.isNotBlank() },
            peerLabel = payload.title,
        )
        HandoffContentKind.CINEMA_VIDEO -> CastItem.Video(
            itemId = payload.itemId.orEmpty().ifBlank { payload.streamUrl },
            startMs = payload.positionMs.coerceAtLeast(0L),
            mediaSourceId = payload.mediaSourceId,
            audioStreamIndex = payload.audioStreamIndex,
            subtitleStreamIndex = payload.subtitleStreamIndex,
            streamUrl = payload.streamUrl.takeIf { it.isNotBlank() },
            title = payload.title,
            artworkUrl = payload.artworkUrl.takeIf { it.isNotBlank() },
        )
    }

    companion object {
        private const val TAG = "HandoffDispatcher"
        private val JSON_MIME = "application/json".toMediaType()
    }
}
