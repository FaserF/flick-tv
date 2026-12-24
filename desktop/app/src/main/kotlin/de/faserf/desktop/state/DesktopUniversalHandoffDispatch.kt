// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cast.dlna.DlnaAvTransportClient
import de.faserf.cast.dlna.DlnaDevice
import de.faserf.cast.googlecast.GoogleCastSession
import de.faserf.cast.googlecast.GoogleCastTxtParser
import de.faserf.cast.googlecast.YouTubeCastClient
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.cast.handoff.HandoffTargetRoute
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.cast.model.CastItem
import de.faserf.cast.model.CastServerAccess
import de.faserf.cast.model.CastServerKind
import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceInfo
import javax.jmdns.ServiceListener

/** Protocol dispatch and Google Cast mDNS discovery helpers for [DesktopUniversalHandoff]. */
internal object DesktopUniversalHandoffDispatch {
    private const val TAG = "DesktopHandoffDispatch"

    suspend fun dispatchFaserfPeer(
        cast: DesktopCastCoordinator,
        localDeviceId: String,
        localDeviceName: String,
        hubUrl: String,
        hubToken: String,
        serverAccess: CastServerAccess?,
        route: HandoffTargetRoute,
        payload: UniversalHandoffPayload,
        targetName: String,
    ): HandoffDispatchResult {
        val peer = cast.discoveredPeers.value.firstOrNull { it.id == route.targetId }
            ?: CastServiceAnnouncement(
                id = route.targetId,
                name = targetName,
                host = route.host ?: return HandoffDispatchResult(false, route.protocol, targetName, "Missing peer host"),
                port = route.port ?: 48640,
            )
        val access = serverAccess ?: CastServerAccess(
            kind = CastServerKind.JELLYFIN,
            serverId = "local",
            name = localDeviceName,
            baseUrls = listOf(hubUrl.ifBlank { "http://127.0.0.1" }),
            token = hubToken,
            userId = "",
            userName = "",
            deviceId = localDeviceId,
        )
        val ack = cast.castItemWithAck(peer, payloadToCastItem(payload), access)
        return ack.fold(
            onSuccess = {
                HandoffDispatchResult(
                    it.ok,
                    HandoffProtocol.FASERF_PEER,
                    targetName,
                    it.message.ifBlank { "Handed off to $targetName" },
                    shouldPauseSource = it.ok,
                )
            },
            onFailure = {
                HandoffDispatchResult(
                    false,
                    HandoffProtocol.FASERF_PEER,
                    targetName,
                    it.message ?: "Peer rejected handoff",
                    shouldPauseSource = false,
                )
            },
        )
    }

    suspend fun dispatchGoogleCast(
        youtubeCastClient: YouTubeCastClient,
        googleCastLauncher: (String, Int, UniversalHandoffPayload) -> Pair<Boolean, String>,
        bridgeFallback: suspend (HandoffTargetRoute, UniversalHandoffPayload, String) -> HandoffDispatchResult,
        route: HandoffTargetRoute,
        payload: UniversalHandoffPayload,
        targetName: String,
    ): HandoffDispatchResult = withContext(Dispatchers.IO) {
        val host = route.host ?: return@withContext HandoffDispatchResult(false, route.protocol, targetName, "Missing Google Cast host")
        val port = route.port ?: GoogleCastTxtParser.DEFAULT_CAST_PORT
        if (payload.kind == HandoffContentKind.VIDEO_YOUTUBE && !payload.videoId.isNullOrBlank()) {
            val yt = youtubeCastClient.castVideo(host, port, payload.videoId.orEmpty(), payload.positionMs)
            if (yt.ok) {
                return@withContext HandoffDispatchResult(true, HandoffProtocol.GOOGLE_CAST, targetName, "Casting YouTube to $targetName", shouldPauseSource = true)
            }
            if (yt.shouldFallbackToProxy) {
                return@withContext bridgeFallback(route, payload, targetName)
            }
            return@withContext HandoffDispatchResult(false, HandoffProtocol.GOOGLE_CAST, targetName, yt.message)
        }
        val (ok, msg) = googleCastLauncher(host, port, payload)
        HandoffDispatchResult(ok, HandoffProtocol.GOOGLE_CAST, targetName, msg, shouldPauseSource = ok)
    }

    suspend fun dispatchDlna(
        dlnaClient: DlnaAvTransportClient,
        device: DlnaDevice?,
        bridgeFallback: suspend (HandoffTargetRoute, UniversalHandoffPayload, String) -> HandoffDispatchResult,
        route: HandoffTargetRoute,
        payload: UniversalHandoffPayload,
        targetName: String,
    ): HandoffDispatchResult = withContext(Dispatchers.IO) {
        val controlUrl = device?.avTransportControlUrl
            ?: return@withContext bridgeFallback(route, payload, targetName)
        if (payload.streamUrl.isBlank()) {
            return@withContext HandoffDispatchResult(false, route.protocol, targetName, "DLNA requires a stream URL")
        }
        val setRes = dlnaClient.setAvTransportUri(
            controlUrl = controlUrl,
            mediaUrl = payload.streamUrl,
            title = payload.title,
            contentType = payload.contentType,
            artist = payload.subtitle,
            artworkUrl = payload.artworkUrl,
        )
        if (!setRes.ok) return@withContext HandoffDispatchResult(false, route.protocol, targetName, setRes.message)
        val playRes = dlnaClient.play(controlUrl)
        HandoffDispatchResult(
            playRes.ok,
            HandoffProtocol.DLNA_UPNP,
            targetName,
            if (playRes.ok) "Playing on $targetName (DLNA)" else playRes.message,
            shouldPauseSource = playRes.ok,
        )
    }

    suspend fun dispatchServerBridge(
        bridge: DesktopHandoffBridge,
        route: HandoffTargetRoute,
        payload: UniversalHandoffPayload,
        targetName: String,
    ): HandoffDispatchResult {
        val resp = bridge.dispatchHandoff(listOf(route.targetId), payload, route.protocol)
        val ok = resp.optBoolean("ok", false) || resp.optString("status") in setOf("dispatched", "queued", "approved")
        val msg = resp.optString("message").ifBlank {
            if (ok) "Dispatched to $targetName (${route.protocol.badgeLabel})" else resp.optString("error", "Bridge dispatch failed")
        }
        return HandoffDispatchResult(ok, route.protocol, targetName, msg, shouldPauseSource = ok)
    }

    fun startGoogleCastMdns(
        onUpsert: (HandoffTarget) -> Unit,
        onRemove: (String) -> Unit,
    ): JmDNS? = runCatching {
        val jmdns = JmDNS.create()
        jmdns.addServiceListener("${GoogleCastTxtParser.SERVICE_TYPE}local.", object : ServiceListener {
            override fun serviceAdded(event: ServiceEvent) {
                jmdns.requestServiceInfo(event.type, event.name, true)
            }

            override fun serviceRemoved(event: ServiceEvent) {
                val id = event.info?.getPropertyString("id") ?: event.name
                onRemove("gcast:$id")
            }

            override fun serviceResolved(event: ServiceEvent) {
                val info: ServiceInfo = event.info ?: return
                val host = info.hostAddresses.firstOrNull { it.isNotBlank() } ?: return
                val txt = buildMap {
                    val names = info.propertyNames
                    while (names.hasMoreElements()) {
                        val k = names.nextElement()
                        info.getPropertyString(k)?.let { put(k, it) }
                    }
                }
                GoogleCastTxtParser.parse(info.name, host, info.port, txt)?.let(onUpsert)
            }
        })
        jmdns
    }.onFailure { err ->
        DesktopLog.d(TAG) { "Google Cast mDNS listener unavailable: ${err.message}" }
    }.getOrNull()

    fun payloadToCastItem(p: UniversalHandoffPayload): CastItem = when (p.kind) {
        HandoffContentKind.MUSIC_AUDIO -> CastItem.MusicQueue(
            trackIds = p.trackIds.ifEmpty { listOf(p.itemId ?: p.title.ifBlank { "track" }) },
            startIndex = p.startIndex.coerceIn(0, (p.trackIds.size - 1).coerceAtLeast(0)),
            startMs = p.positionMs,
            title = p.title,
            provider = p.provider,
            tracksMetaJson = p.tracksMetaJson,
        )
        HandoffContentKind.CINEMA_VIDEO -> CastItem.Video(
            itemId = p.itemId ?: p.title.ifBlank { "video" },
            startMs = p.positionMs,
            mediaSourceId = p.mediaSourceId,
            audioStreamIndex = p.audioStreamIndex,
            subtitleStreamIndex = p.subtitleStreamIndex,
            streamUrl = p.streamUrl.takeIf { it.isNotBlank() },
            title = p.title.takeIf { it.isNotBlank() },
            artworkUrl = p.artworkUrl.takeIf { it.isNotBlank() },
        )
        HandoffContentKind.LIVE_TV -> CastItem.LiveTv(channelId = p.itemId ?: "live")
        HandoffContentKind.VIDEO_YOUTUBE -> CastItem.YouTubeVideo(videoId = p.videoId ?: p.itemId ?: "video", startMs = p.positionMs, title = p.title)
        HandoffContentKind.CAMERA_STREAM -> CastItem.CameraStream(entityId = p.itemId ?: "camera", streamUrl = p.streamUrl, title = p.title)
        HandoffContentKind.VIRTUAL_APP -> CastItem.VirtualApp(appId = p.virtualAppId ?: "app", route = p.virtualAppRoute, title = p.title, stateJson = p.virtualAppStateJson)
        HandoffContentKind.WEB_URL -> CastItem.WebUrl(url = p.webUrl ?: p.streamUrl, title = p.title, openExternally = true)
        HandoffContentKind.CLIPBOARD_TEXT -> CastItem.ClipboardFile(kind = "text", text = p.clipboardText ?: p.title)
        HandoffContentKind.SHARED_FILE -> CastItem.ClipboardFile(kind = "file", fileName = p.fileName, mimeType = p.fileMimeType, downloadUrl = p.fileTransferUrl)
        HandoffContentKind.SCREEN_MIRROR,
        HandoffContentKind.CONTINUITY_CAMERA,
        -> CastItem.ScreenMirror(wsUrl = p.streamUrl.ifBlank { "ws://localhost" })
        HandoffContentKind.VOICE_CALL -> CastItem.VoiceCallTransfer(callId = p.itemId ?: "call", mode = "audio", streamUrl = p.streamUrl.takeIf { it.isNotBlank() }, peerLabel = p.title)
    }

    fun defaultGoogleCastLaunch(host: String, port: Int, p: UniversalHandoffPayload): Pair<Boolean, String> =
        runCatching {
            GoogleCastSession(host, port).use { session ->
                val conn = session.connect()
                if (!conn.ok) return@use false to conn.message
                val res = session.loadMedia(
                    contentUrl = p.streamUrl.ifBlank { p.webUrl.orEmpty() },
                    contentType = p.contentType,
                    title = p.title,
                    positionMs = p.positionMs,
                )
                res.ok to res.message
            }
        }.getOrElse { false to (it.message ?: "Google Cast failed") }
}
