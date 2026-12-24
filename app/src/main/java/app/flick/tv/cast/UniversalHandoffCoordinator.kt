// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.content.Context
import de.faserf.cast.crypto.CastPairedPeerStore
import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.HandoffDeviceCategory
import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.cast.handoff.UniversalHandoffFilter
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastItem
import de.faserf.cast.model.CastServerAccess
import de.faserf.cast.model.CastServerKind
import de.faserf.cast.transport.CastSenderClient
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.ecosystem.ha.HaLiveStateRepository
import de.faserf.mediahub.controller.MediaHubHandoffClient
import de.faserf.mediacore.sync.PlaybackTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class UniversalHandoffRequest(
    val payload: UniversalHandoffPayload,
    val titleOverride: String? = null,
)

data class UniversalHandoffOutcome(
    val ok: Boolean,
    val message: String,
    val target: HandoffTarget,
)

/**
 * Unified cross-device handoff coordinator merging:
 * 1. FaserF Peer Cast (`_faserf-cast._tcp.`, encrypted ECDH + AES-256-GCM)
 * 2. Google Cast (`_googlecast._tcp.`, audio speakers, speaker groups, Chromecasts, Google TVs)
 * 3. Home Assistant `media_player.*` entities (speakers, AVRs, TVs)
 *
 * Strictly capability-filtered: Music shows all audio + TV targets; Video/Cinema/YouTube/LiveTV
 * show video-capable TVs/displays ONLY.
 */
class UniversalHandoffCoordinator(
    context: Context,
    private val configStore: EcosystemConfigStore,
    private val faserfDiscovery: NsdCastDiscovery,
    private val googleCastBridge: GoogleCastNsdBridge,
    private val haLiveRepo: HaLiveStateRepository,
    private val peerStore: CastPairedPeerStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    private val _activeRequest = MutableStateFlow<UniversalHandoffRequest?>(null)
    val activeRequest: StateFlow<UniversalHandoffRequest?> = _activeRequest.asStateFlow()

    private val _lastOutcome = MutableStateFlow<UniversalHandoffOutcome?>(null)
    val lastOutcome: StateFlow<UniversalHandoffOutcome?> = _lastOutcome.asStateFlow()

    val allTargets: StateFlow<List<HandoffTarget>> = combine(
        faserfDiscovery.peers,
        googleCastBridge.targets,
        haLiveRepo.state,
    ) { faserfPeers, gcastTargets, haSnap ->
        val pairedIds = runCatching { peerStore.getAll().map { it.peerId }.toSet() }.getOrDefault(emptySet())
        val peerTargets = faserfPeers.map { peer -> mapFaserfPeer(peer, peer.id in pairedIds) }
        val haTargets = haSnap.entities
            .filter { it.domain == "media_player" }
            .mapNotNull { mapHaMediaPlayer(it) }
        peerTargets + gcastTargets + haTargets
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    fun targetsFor(kind: HandoffContentKind): List<HandoffTarget> =
        UniversalHandoffFilter.filterForContent(
            kind = kind,
            targets = allTargets.value,
            localDeviceId = configStore.current.deviceId,
        )

    fun startDiscovery() {
        googleCastBridge.start()
    }

    fun stopDiscovery() {
        googleCastBridge.stop()
    }

    fun openPicker(payload: UniversalHandoffPayload, titleOverride: String? = null) {
        _activeRequest.value = UniversalHandoffRequest(payload = payload, titleOverride = titleOverride)
    }

    fun dismissPicker() {
        _activeRequest.value = null
    }

    fun clearOutcome() {
        _lastOutcome.value = null
    }

    suspend fun handoff(
        target: HandoffTarget,
        payload: UniversalHandoffPayload,
    ): UniversalHandoffOutcome {
        val outcome = when (target.protocol) {
            HandoffProtocol.FASERF_PEER -> dispatchToFaserfPeer(target, payload)
            HandoffProtocol.GOOGLE_CAST -> dispatchToGoogleCast(target, payload)
            HandoffProtocol.HOME_ASSISTANT -> dispatchToHomeAssistant(target, payload)
        }
        _lastOutcome.value = outcome
        if (outcome.ok) _activeRequest.value = null
        return outcome
    }

    private suspend fun dispatchToFaserfPeer(
        target: HandoffTarget,
        payload: UniversalHandoffPayload,
    ): UniversalHandoffOutcome = withContext(Dispatchers.IO) {
        val peer = faserfDiscovery.peers.value.firstOrNull { it.id == target.id }
            ?: return@withContext UniversalHandoffOutcome(false, "Peer ${target.name} offline", target)
        val castItem: CastItem = when (payload.kind) {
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
            HandoffContentKind.LIVE_TV -> CastItem.LiveTv(
                channelId = payload.itemId.orEmpty().ifBlank { payload.title },
            )
            HandoffContentKind.CINEMA_VIDEO,
            HandoffContentKind.CAMERA_STREAM,
            -> CastItem.Video(
                itemId = payload.itemId.orEmpty().ifBlank { payload.streamUrl },
                startMs = payload.positionMs.coerceAtLeast(0L),
                mediaSourceId = payload.mediaSourceId,
            )
        }
        val cfg = configStore.current
        if (payload.kind == HandoffContentKind.MUSIC_AUDIO && cfg.mediaHubUrl.isNotBlank()) {
            MediaHubHandoffClient.postHandoff(
                baseUrl = cfg.mediaHubUrl,
                token = cfg.mediaHubToken,
                targetDevice = target.name,
                track = PlaybackTrack(
                    id = payload.trackIds.getOrNull(payload.startIndex) ?: payload.itemId.orEmpty(),
                    title = payload.title,
                    artist = payload.subtitle,
                    artworkUrl = payload.artworkUrl,
                    durationMs = payload.durationMs,
                ),
                positionMs = payload.positionMs,
                durationMs = payload.durationMs,
                isPlaying = payload.isPlaying,
            )
        }
        val serverAccess = CastServerAccess(
            kind = CastServerKind.JELLYFIN,
            serverId = payload.serverId?.takeIf { it.isNotBlank() } ?: cfg.deviceId.ifBlank { "launcher-local" },
            name = cfg.deviceName.ifBlank { "Smart Home Launcher" },
            baseUrls = listOf(cfg.jellyfinUrl.ifBlank { cfg.mediaHubUrl }.ifBlank { "http://localhost" }),
            token = cfg.jellyfinApiKey.ifBlank { cfg.mediaHubToken }.ifBlank { "ephemeral" },
            userId = cfg.deviceId.ifBlank { "user" },
            deviceId = cfg.deviceId.ifBlank { "launcher-sender" },
        )
        val sent = runCatching {
            CastSenderClient(
                senderId = cfg.deviceId.ifBlank { "launcher-sender" },
                senderName = cfg.deviceName.ifBlank { "Smart Home Launcher" },
                peerStore = peerStore,
            ).use { client ->
                client.connect(peer)
                client.sendCommand(CastCommand.Load(access = serverAccess, item = castItem))
                true
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "FaserF peer cast send failed for ${target.name}: ${err.message}", err)
        }.getOrDefault(false)
        if (sent) {
            UniversalHandoffOutcome(true, "Handed off to ${target.name}", target)
        } else {
            UniversalHandoffOutcome(false, "Could not reach ${target.name}", target)
        }
    }

    private suspend fun dispatchToGoogleCast(
        target: HandoffTarget,
        payload: UniversalHandoffPayload,
    ): UniversalHandoffOutcome {
        val url = when {
            payload.streamUrl.isNotBlank() -> payload.streamUrl
            payload.kind == HandoffContentKind.VIDEO_YOUTUBE && !payload.videoId.isNullOrBlank() ->
                "https://www.youtube.com/watch?v=${payload.videoId}"
            else -> ""
        }
        if (url.isBlank()) {
            return UniversalHandoffOutcome(false, "No direct stream URL available for ${target.name}", target)
        }
        val result = googleCastBridge.loadMedia(
            target = target,
            contentUrl = url,
            contentType = payload.contentType.ifBlank {
                if (payload.kind == HandoffContentKind.MUSIC_AUDIO) "audio/mpeg" else "video/mp4"
            },
            title = payload.title,
            subtitle = payload.subtitle,
            artworkUrl = payload.artworkUrl,
            positionMs = payload.positionMs,
        )
        return UniversalHandoffOutcome(result.ok, if (result.ok) "Casting to ${target.name}" else result.message, target)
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
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    UniversalHandoffOutcome(true, "Playing on ${target.name}", target)
                } else {
                    UniversalHandoffOutcome(false, "HA error HTTP ${resp.code}", target)
                }
            }
        }.getOrElse { err ->
            FaserfLogger.w(TAG, "HA play_media failed for $entityId: ${err.message}", err)
            UniversalHandoffOutcome(false, "Home Assistant unreachable", target)
        }
    }

    private fun mapFaserfPeer(peer: CastServiceAnnouncement, isPaired: Boolean): HandoffTarget {
        val lower = peer.name.lowercase()
        val isDesktop = lower.contains("desktop") || lower.contains("windows") || lower.contains("pc")
        val isPhone = lower.contains("phone") || lower.contains("pixel") || lower.contains("handy")
        return HandoffTarget(
            id = peer.id,
            name = peer.name,
            protocol = HandoffProtocol.FASERF_PEER,
            category = when {
                isDesktop -> HandoffDeviceCategory.DESKTOP
                isPhone -> HandoffDeviceCategory.PHONE_TABLET
                else -> HandoffDeviceCategory.TV_DISPLAY
            },
            host = peer.host,
            port = peer.port,
            supportsAudio = true,
            supportsVideo = "video" in peer.capabilities || !isPhone,
            isPaired = isPaired,
        )
    }

    private fun mapHaMediaPlayer(entity: HaLiveEntity): HandoffTarget? =
        UniversalHandoffFilter.fromHomeAssistantEntity(
            entityId = entity.entityId,
            friendlyName = entity.name,
            deviceClass = entity.detail.takeIf { it.equals("tv", true) || it.equals("speaker", true) },
            state = entity.state,
        )

    companion object {
        private const val TAG = "UniversalHandoff"
    }
}
