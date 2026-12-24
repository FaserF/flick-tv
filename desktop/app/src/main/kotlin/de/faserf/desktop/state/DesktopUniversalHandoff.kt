// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.cast.dlna.DlnaAvTransportClient
import de.faserf.cast.dlna.DlnaDevice
import de.faserf.cast.dlna.SsdpDiscovery
import de.faserf.cast.googlecast.YouTubeCastClient
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.HandoffDeviceCategory
import de.faserf.cast.handoff.HandoffDeviceGroup
import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.cast.handoff.HandoffTargetRoute
import de.faserf.cast.handoff.LiveActivityRecord
import de.faserf.cast.handoff.TogetherRoomState
import de.faserf.cast.handoff.UniversalHandoffFilter
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastServerAccess
import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import javax.jmdns.JmDNS

/** Outcome returned by [DesktopUniversalHandoff.dispatch]. */
data class HandoffDispatchResult(
    val ok: Boolean,
    val protocolUsed: HandoffProtocol,
    val targetName: String,
    val message: String,
    val shouldPauseSource: Boolean = false,
)

/**
 * Unified Universal Cross-Device Handoff coordinator for Compose Desktop.
 * Delegates protocol transport and mDNS parsing to [DesktopUniversalHandoffDispatch].
 */
class DesktopUniversalHandoff(
    private val localDeviceId: String,
    private val localDeviceName: String,
    private val cast: DesktopCastCoordinator,
    private val http: OkHttpClient,
    private val hubUrlProvider: () -> String,
    private val hubTokenProvider: () -> String,
    private val serverAccessProvider: () -> CastServerAccess?,
    private val onPauseLocalSource: () -> Unit = {},
    private val onRemoteClipboard: (text: String, source: String) -> Unit = { _, _ -> },
    private val onIncomingHandoffJson: (JSONObject) -> Unit = {},
    private val onIncomingPullRequest: (requesterId: String) -> Unit = {},
    private val onToast: (String) -> Unit = {},
    private val dlnaDiscoverer: suspend () -> List<DlnaDevice> = { SsdpDiscovery.discover(timeoutMs = 2_000, httpClient = http) },
    private val dlnaClient: DlnaAvTransportClient = DlnaAvTransportClient(http),
    private val youtubeCastClient: YouTubeCastClient = YouTubeCastClient(http),
    private val googleCastLauncher: (String, Int, UniversalHandoffPayload) -> Pair<Boolean, String> =
        DesktopUniversalHandoffDispatch::defaultGoogleCastLaunch,
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val googleCastTargets = ConcurrentHashMap<String, HandoffTarget>()
    private val dlnaDevices = ConcurrentHashMap<String, DlnaDevice>()
    private val bridgeTargets = ConcurrentHashMap<String, HandoffTarget>()
    @Volatile private var castJmdns: JmDNS? = null

    val bridge = DesktopHandoffBridge(
        http = http,
        baseUrlProvider = hubUrlProvider,
        tokenProvider = hubTokenProvider,
        deviceId = localDeviceId,
        deviceName = localDeviceName,
        onWsEvent = ::handleBridgeWsEvent,
    )

    private val _deviceGroups = MutableStateFlow<List<HandoffDeviceGroup>>(emptyList())
    val deviceGroups: StateFlow<List<HandoffDeviceGroup>> = _deviceGroups.asStateFlow()

    private val _activeRemoteSession = MutableStateFlow<ActiveRemoteSession?>(null)
    val activeRemoteSession: StateFlow<ActiveRemoteSession?> = _activeRemoteSession.asStateFlow()

    private val _virtualAppSyncBanner = MutableStateFlow<VirtualAppSyncBanner?>(null)
    val virtualAppSyncBanner: StateFlow<VirtualAppSyncBanner?> = _virtualAppSyncBanner.asStateFlow()

    private val _proximitySuggestion = MutableStateFlow<ProximitySuggestion?>(null)
    val proximitySuggestion: StateFlow<ProximitySuggestion?> = _proximitySuggestion.asStateFlow()

    private val _roomAutoSwitchRules = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val roomAutoSwitchRules: StateFlow<Map<String, Boolean>> = _roomAutoSwitchRules.asStateFlow()

    private val _pendingWanApproval = MutableStateFlow<PendingWanApproval?>(null)
    val pendingWanApproval: StateFlow<PendingWanApproval?> = _pendingWanApproval.asStateFlow()

    private val _liveActivities = MutableStateFlow<List<LiveActivityRecord>>(emptyList())
    val liveActivities: StateFlow<List<LiveActivityRecord>> = _liveActivities.asStateFlow()

    private val _togetherRoom = MutableStateFlow<TogetherRoomState?>(null)
    val togetherRoom: StateFlow<TogetherRoomState?> = _togetherRoom.asStateFlow()

    private val _pairingPrompt = MutableStateFlow<ExternalPairingPrompt?>(null)
    val pairingPrompt: StateFlow<ExternalPairingPrompt?> = _pairingPrompt.asStateFlow()

    private val _isDiscovering = MutableStateFlow(false)
    val isDiscovering: StateFlow<Boolean> = _isDiscovering.asStateFlow()

    private val _handoffModalOpen = MutableStateFlow(false)
    val handoffModalOpen: StateFlow<Boolean> = _handoffModalOpen.asStateFlow()

    private val _draftPayload = MutableStateFlow<UniversalHandoffPayload?>(null)
    val draftPayload: StateFlow<UniversalHandoffPayload?> = _draftPayload.asStateFlow()

    private val _clipboardPopoverOpen = MutableStateFlow(false)
    val clipboardPopoverOpen: StateFlow<Boolean> = _clipboardPopoverOpen.asStateFlow()

    private val _continuityCameraOpen = MutableStateFlow(false)
    val continuityCameraOpen: StateFlow<Boolean> = _continuityCameraOpen.asStateFlow()

    fun start() {
        castJmdns = DesktopUniversalHandoffDispatch.startGoogleCastMdns(
            onUpsert = { target -> googleCastTargets[target.id] = target; rebuildGroups() },
            onRemove = { id -> googleCastTargets.remove(id); rebuildGroups() },
        )
        bridge.connectWs(DesktopCastCoordinator.FULL_CAPABILITIES)
        scope.launch { refreshTargets() }
    }

    fun openModal(payload: UniversalHandoffPayload? = null) {
        _draftPayload.value = payload
        _handoffModalOpen.value = true
        scope.launch { refreshTargets(payload?.kind) }
    }

    fun closeModal() { _handoffModalOpen.value = false }
    fun setClipboardPopoverOpen(open: Boolean) { _clipboardPopoverOpen.value = open }
    fun setContinuityCameraOpen(open: Boolean) { _continuityCameraOpen.value = open }
    fun showVirtualAppBanner(banner: VirtualAppSyncBanner) { _virtualAppSyncBanner.value = banner }
    fun dismissVirtualAppBanner() { _virtualAppSyncBanner.value = null }
    fun setPendingWanApproval(approval: PendingWanApproval?) { _pendingWanApproval.value = approval }
    fun dismissPairingPrompt() { _pairingPrompt.value = null }

    fun handleIncomingTogetherJoin(roomId: String, mediaKind: String, itemId: String, startMs: Long) {
        _togetherRoom.value = TogetherRoomState(
            roomId = roomId,
            mediaKind = mediaKind,
            itemId = itemId,
            hostDeviceId = "remote",
            positionMs = startMs,
            isPlaying = true,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    suspend fun refreshTargets(kind: HandoffContentKind? = _draftPayload.value?.kind) {
        _isDiscovering.value = true
        try {
            val foundDlna = runCatching { dlnaDiscoverer() }.getOrElse { err ->
                DesktopLog.d(TAG) { "DLNA SSDP scan skipped: ${err.message}" }
                emptyList()
            }
            foundDlna.forEach { dev -> dlnaDevices[dev.toHandoffTarget().id] = dev }
            val fromBridge = bridge.fetchTargets(kind = kind, refresh = true)
            bridgeTargets.clear()
            fromBridge.forEach { bridgeTargets[it.id] = it }
            rebuildGroups(kind ?: HandoffContentKind.MUSIC_AUDIO)
        } finally {
            _isDiscovering.value = false
        }
    }

    internal fun rebuildGroups(kind: HandoffContentKind = HandoffContentKind.MUSIC_AUDIO) {
        val faserfTargets = cast.discoveredPeers.value.map { peer ->
            HandoffTarget(
                id = peer.id,
                name = peer.name,
                protocol = HandoffProtocol.FASERF_PEER,
                category = when {
                    peer.deviceType.contains("desktop", true) -> HandoffDeviceCategory.DESKTOP
                    peer.deviceType.contains("phone", true) -> HandoffDeviceCategory.PHONE_TABLET
                    else -> HandoffDeviceCategory.TV_DISPLAY
                },
                host = peer.host,
                port = peer.port,
                supportsAudio = true,
                supportsVideo = peer.capabilities.contains("video") || peer.capabilities.isEmpty(),
                isPaired = cast.pairedPeers.value.any { it.peerId == peer.id },
            )
        }
        val combined = buildList {
            addAll(faserfTargets)
            addAll(googleCastTargets.values)
            addAll(dlnaDevices.values.map { it.toHandoffTarget() })
            addAll(bridgeTargets.values)
        }
        _deviceGroups.value = UniversalHandoffFilter.deduplicateAndRank(kind, combined, localDeviceId)
    }

    internal fun seedTargetsForTest(
        googleCast: List<HandoffTarget> = emptyList(),
        dlna: List<DlnaDevice> = emptyList(),
        serverBridge: List<HandoffTarget> = emptyList(),
        kind: HandoffContentKind = HandoffContentKind.CINEMA_VIDEO,
    ) {
        googleCastTargets.clear(); googleCast.forEach { googleCastTargets[it.id] = it }
        dlnaDevices.clear(); dlna.forEach { dlnaDevices[it.toHandoffTarget().id] = it }
        bridgeTargets.clear(); serverBridge.forEach { bridgeTargets[it.id] = it }
        rebuildGroups(kind)
    }

    suspend fun dispatch(
        route: HandoffTargetRoute,
        payload: UniversalHandoffPayload,
        targetName: String,
    ): HandoffDispatchResult {
        val result = when (route.protocol) {
            HandoffProtocol.FASERF_PEER -> DesktopUniversalHandoffDispatch.dispatchFaserfPeer(
                cast, localDeviceId, localDeviceName, hubUrlProvider(), hubTokenProvider(), serverAccessProvider(), route, payload, targetName,
            )
            HandoffProtocol.GOOGLE_CAST -> DesktopUniversalHandoffDispatch.dispatchGoogleCast(
                youtubeCastClient, googleCastLauncher,
                { r, p, n -> DesktopUniversalHandoffDispatch.dispatchServerBridge(bridge, r, p, n) },
                route, payload, targetName,
            )
            HandoffProtocol.DLNA_UPNP -> DesktopUniversalHandoffDispatch.dispatchDlna(
                dlnaClient, dlnaDevices[route.targetId],
                { r, p, n -> DesktopUniversalHandoffDispatch.dispatchServerBridge(bridge, r, p, n) },
                route, payload, targetName,
            )
            HandoffProtocol.SERVER_RELAY, HandoffProtocol.AIRPLAY_2, HandoffProtocol.MATTER_CASTING, HandoffProtocol.HOME_ASSISTANT ->
                DesktopUniversalHandoffDispatch.dispatchServerBridge(bridge, route, payload, targetName)
        }
        if (result.ok) {
            if (payload.kind.isMedia) {
                _activeRemoteSession.value = ActiveRemoteSession(
                    targetId = route.targetId, targetName = targetName, protocol = route.protocol,
                    title = payload.title.ifBlank { "Casting" }, subtitle = payload.subtitle,
                    isPlaying = payload.isPlaying, positionMs = payload.positionMs, durationMs = payload.durationMs,
                )
            }
            if (result.shouldPauseSource && payload.pauseSourceOnSuccess && payload.kind.isMedia) onPauseLocalSource()
        } else if ((route.protocol == HandoffProtocol.AIRPLAY_2 || route.protocol == HandoffProtocol.MATTER_CASTING) &&
            (result.message.contains("pair", true) || result.message.contains("pin", true))
        ) {
            _pairingPrompt.value = ExternalPairingPrompt(route.targetId, targetName, route.protocol, result.message)
        }
        onToast(result.message)
        return result
    }

    suspend fun dispatchMultiRoom(targetIds: List<String>, payload: UniversalHandoffPayload): HandoffDispatchResult {
        val resp = bridge.dispatchHandoff(targetIds, payload.copy(multiRoomTargetIds = targetIds))
        val ok = resp.optBoolean("ok", false)
        val msg = if (ok) "Sent to ${targetIds.size} targets" else resp.optString("error", "Multi-room dispatch failed")
        if (ok && payload.pauseSourceOnSuccess && payload.kind.isMedia) onPauseLocalSource()
        onToast(msg)
        return HandoffDispatchResult(ok, HandoffProtocol.SERVER_RELAY, "${targetIds.size} rooms", msg, shouldPauseSource = ok)
    }

    fun sendRemoteControl(action: String, value: Any? = null) {
        val session = _activeRemoteSession.value ?: return
        scope.launch {
            when (session.protocol) {
                HandoffProtocol.FASERF_PEER -> when (action) {
                    "play" -> cast.sendControl(CastCommand.Play)
                    "pause" -> cast.sendControl(CastCommand.Pause)
                    "seek" -> (value as? Number)?.let { cast.sendControl(CastCommand.Seek(it.toLong())) }
                    "volume" -> (value as? Number)?.let { cast.sendControl(CastCommand.SetVolume((it.toDouble() / 100.0).toFloat())) }
                    "next" -> cast.sendControl(CastCommand.QueueNext)
                    "prev" -> cast.sendControl(CastCommand.QueuePrev)
                    "stop" -> cast.sendControl(CastCommand.Stop)
                }
                else -> bridge.controlRemote(session.targetId, action, value)
            }
            _activeRemoteSession.update { cur ->
                cur ?: return@update null
                when (action) {
                    "play" -> cur.copy(isPlaying = true)
                    "pause" -> cur.copy(isPlaying = false)
                    "seek" -> (value as? Number)?.let { cur.copy(positionMs = it.toLong().coerceAtLeast(0L)) } ?: cur
                    "volume" -> (value as? Number)?.let { cur.copy(volumePercent = it.toInt().coerceIn(0, 100)) } ?: cur
                    else -> cur
                }
            }
        }
    }

    fun disconnectRemote() {
        val session = _activeRemoteSession.value
        _activeRemoteSession.value = null
        if (session?.protocol == HandoffProtocol.FASERF_PEER) cast.disconnectSender()
    }

    fun pullToHere(sourceDeviceId: String? = _activeRemoteSession.value?.targetId) {
        val target = sourceDeviceId?.takeIf { it.isNotBlank() } ?: return
        scope.launch {
            if (_activeRemoteSession.value?.protocol == HandoffProtocol.FASERF_PEER) cast.requestTransferOut(localDeviceName)
            val res = bridge.requestPull(target)
            onToast(if (res.optBoolean("ok", false)) "Pulling session to Desktop..." else "Pull request sent")
        }
    }

    fun resolveWanApproval(approved: Boolean, remember: Boolean = false) {
        val pending = _pendingWanApproval.value ?: return
        _pendingWanApproval.value = null
        if (pending.fromCastServer) cast.resolvePairing(approved)
        else scope.launch { bridge.decideApproval(pending.handoffId, approved, remember) }
    }

    fun submitExternalPairing(code: String) {
        val prompt = _pairingPrompt.value ?: return
        scope.launch {
            val res = if (prompt.protocol == HandoffProtocol.AIRPLAY_2) bridge.pairAirPlay(prompt.targetId, pin = code.trim())
            else bridge.pairMatter(prompt.targetId, setupCode = code.trim())
            if (res.optBoolean("ok", false)) {
                _pairingPrompt.value = null
                onToast("Paired with ${prompt.targetName}")
            } else onToast(res.optString("error", "Pairing failed"))
        }
    }

    fun toggleRoomAutoSwitch(room: String, targetId: String, autoSwitch: Boolean) {
        _roomAutoSwitchRules.update { it + (room to autoSwitch) }
        scope.launch { bridge.setProximityRule(room, targetId, autoSwitch) }
    }

    fun acceptProximitySuggestion() {
        val sug = _proximitySuggestion.value ?: return
        _proximitySuggestion.value = null
        val payload = _draftPayload.value ?: return
        val group = _deviceGroups.value.firstOrNull { g -> g.routes.any { it.targetId == sug.targetId } } ?: return
        val route = group.routes.first { it.targetId == sug.targetId }
        scope.launch { dispatch(route, payload, group.name) }
    }

    fun dismissProximitySuggestion() { _proximitySuggestion.value = null }

    fun createOrJoinTogether(roomCode: String?, mediaKind: String = "music", itemId: String = "") {
        scope.launch {
            val res = if (roomCode.isNullOrBlank()) bridge.createTogetherRoom("$localDeviceName Room", mediaKind, itemId)
            else bridge.joinTogetherRoom(roomCode.trim())
            DesktopHandoffBridge.parseTogetherRoom(res.optJSONObject("room"))?.let {
                _togetherRoom.value = it
                onToast("Together room ${it.roomId} active")
            } ?: onToast(res.optString("error", "Together room unavailable"))
        }
    }

    fun leaveTogetherRoom() { _togetherRoom.value = null }

    private fun handleBridgeWsEvent(type: String, obj: JSONObject) {
        when (type) {
            "handoff" -> onIncomingHandoffJson(obj)
            "handoff_approval_required" -> {
                val h = obj.optJSONObject("handoff") ?: obj
                _pendingWanApproval.value = PendingWanApproval(
                    handoffId = h.optString("handoff_id"),
                    peerName = h.optString("source_device", "Remote device"),
                    trustZone = h.optString("trust_zone", "remote_wan"),
                    summary = h.optJSONObject("payload")?.optString("title").orEmpty().ifBlank { "Incoming remote handoff" },
                )
            }
            "pull_request" -> onIncomingPullRequest((obj.optJSONObject("request") ?: obj).optString("requester_device_id"))
            "activity_snapshot" -> obj.optJSONArray("devices")?.let { _ -> scope.launch { refreshTargets() } }
            "live_activities" -> _liveActivities.value = DesktopHandoffBridge.parseLiveActivities(obj.optJSONArray("activities"))
            "clipboard_sync" -> {
                val entry = obj.optJSONObject("entry") ?: return
                val src = entry.optString("source_device_id")
                val content = entry.optString("content")
                if (src != localDeviceId && content.isNotBlank()) onRemoteClipboard(content, src.ifBlank { "remote" })
            }
            "proximity_suggestion" -> {
                val s = obj.optJSONObject("suggestion") ?: obj
                _proximitySuggestion.value = ProximitySuggestion(
                    room = s.optString("room", "Room"),
                    targetId = s.optString("target_id"),
                    targetName = s.optString("target_name", "Nearby device"),
                    reason = s.optString("reason", "Detected nearby"),
                    autoSwitched = s.optBoolean("auto_switched", false),
                )
            }
            "together_sync" -> DesktopHandoffBridge.parseTogetherRoom(obj.optJSONObject("room"))?.let { _togetherRoom.value = it }
            "handoff_ack" -> if (obj.optString("status") == "rejected") onToast("Handoff rejected by target")
        }
    }

    override fun close() {
        bridge.disconnectWs()
        runCatching { castJmdns?.close() }
        castJmdns = null
        scope.cancel()
    }

    companion object {
        private const val TAG = "DesktopUniversalHandoff"
    }
}
