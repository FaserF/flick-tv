// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.content.Context
import de.faserf.cast.continuity.NfcHandoffRequest
import de.faserf.cast.crypto.CastPairedPeerStore
import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.HandoffDeviceCategory
import de.faserf.cast.handoff.HandoffDeviceGroup
import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.cast.handoff.LiveActivityRecord
import de.faserf.cast.handoff.TogetherRoomState
import de.faserf.cast.handoff.UniversalHandoffFilter
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.cast.model.CastCommand
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.handoff.UniversalHandoffBridge
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.ecosystem.ha.HaLiveStateRepository
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Unified cross-device handoff & Next-Gen Continuity coordinator implementing [UniversalHandoffBridge].
 * Merges FaserF Peer, Google Cast, DLNA, Server Relay (AirPlay 2, Matter, Web/Tailscale), and HA
 * into deduplicated [HandoffDeviceGroup] rows, and pauses local playback ONLY after receiver ACK.
 */
class UniversalHandoffCoordinator(
    private val context: Context,
    private val configStore: EcosystemConfigStore,
    private val faserfDiscovery: NsdCastDiscovery,
    val googleCastBridge: GoogleCastNsdBridge,
    private val haLiveRepo: HaLiveStateRepository,
    private val peerStore: CastPairedPeerStore,
    private val onPauseLocalMedia: () -> Unit = {},
) : UniversalHandoffBridge {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var dlnaDiscoveryJob: Job? = null
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_ROOM_RULES, Context.MODE_PRIVATE)
    private val roomAutoSwitchCache = ConcurrentHashMap<String, Boolean>()

    val dlnaBridge = DlnaAndroidBridge(context)
    val serverClient = ServerHandoffClient(configStore)
    val clipboardService = UniversalClipboardService(
        context = context,
        serverClient = serverClient,
        isKidsMode = {
            val app = context.applicationContext as? app.flick.tv.FlickApplication
            app?.runtime?.let { rt -> rt.profileSession.profile(rt.store.state.value)?.child == true } ?: false
        },
        deviceNameProvider = { configStore.current.deviceName.ifBlank { "Android" } },
    )
    val continuityMedia = ContinuityMediaCapture(configStore)
    private val dispatcher = UniversalHandoffDispatcher(
        configStore = configStore,
        faserfDiscovery = faserfDiscovery,
        googleCastBridge = googleCastBridge,
        dlnaBridge = dlnaBridge,
        serverClient = serverClient,
        peerStore = peerStore,
    )

    private val _activeRequest = MutableStateFlow<UniversalHandoffRequest?>(null)
    val activeRequest: StateFlow<UniversalHandoffRequest?> = _activeRequest.asStateFlow()

    private val _lastOutcome = MutableStateFlow<UniversalHandoffOutcome?>(null)
    val lastOutcome: StateFlow<UniversalHandoffOutcome?> = _lastOutcome.asStateFlow()

    private val _activeRemoteSession = MutableStateFlow<ActiveRemoteSession?>(null)
    val activeRemoteSession: StateFlow<ActiveRemoteSession?> = _activeRemoteSession.asStateFlow()

    private val _virtualAppSyncBanner = MutableStateFlow<VirtualAppSyncBanner?>(null)
    val virtualAppSyncBanner: StateFlow<VirtualAppSyncBanner?> = _virtualAppSyncBanner.asStateFlow()

    private val _proximitySuggestion = MutableStateFlow<ProximitySuggestion?>(null)
    val proximitySuggestion: StateFlow<ProximitySuggestion?> = _proximitySuggestion.asStateFlow()

    private val _pendingWanApproval = MutableStateFlow<PendingWanApproval?>(null)
    val pendingWanApproval: StateFlow<PendingWanApproval?> = _pendingWanApproval.asStateFlow()

    private val _liveActivities = MutableStateFlow<List<LiveActivityRecord>>(emptyList())
    val liveActivities: StateFlow<List<LiveActivityRecord>> = _liveActivities.asStateFlow()

    private val _continuityEntries = MutableStateFlow<List<ContinuityEntry>>(emptyList())
    val continuityEntries: StateFlow<List<ContinuityEntry>> = _continuityEntries.asStateFlow()

    private val _togetherRoom = MutableStateFlow<TogetherRoomState?>(null)
    val togetherRoom: StateFlow<TogetherRoomState?> = _togetherRoom.asStateFlow()

    private val _pairingPrompt = MutableStateFlow<HandoffPairingPrompt?>(null)
    val pairingPrompt: StateFlow<HandoffPairingPrompt?> = _pairingPrompt.asStateFlow()

    private val _nfcWriterTarget = MutableStateFlow<NfcWriterTarget?>(null)
    val nfcWriterTarget: StateFlow<NfcWriterTarget?> = _nfcWriterTarget.asStateFlow()

    val clipboardHistory: StateFlow<List<ClipboardEntry>> = clipboardService.history
    val localDeviceId: String get() = configStore.current.deviceId
    val localDeviceName: String get() = configStore.current.deviceName

    val allTargets: StateFlow<List<HandoffTarget>> = combine(
        faserfDiscovery.peers,
        googleCastBridge.targets,
        dlnaBridge.targets,
        serverClient.serverTargets,
        haLiveRepo.state,
    ) { faserfPeers, gcastTargets, dlnaTargets, srvTargets, haSnap ->
        val pairedIds = runCatching { peerStore.getAll().map { it.peerId }.toSet() }.getOrDefault(emptySet())
        val peerTargets = faserfPeers.map { mapFaserfPeer(it, it.id in pairedIds) }
        val haTargets = haSnap.entities.filter { it.domain == "media_player" }.mapNotNull(::mapHaMediaPlayer)
        peerTargets + gcastTargets + dlnaTargets + srvTargets + haTargets
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val deduplicatedGroups: StateFlow<List<HandoffDeviceGroup>> = combine(
        allTargets,
        _activeRequest,
    ) { targets, req ->
        val kind = req?.payload?.kind ?: HandoffContentKind.MUSIC_AUDIO
        UniversalHandoffFilter.deduplicateAndRank(kind, targets, configStore.current.deviceId)
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    init {
        observeServerEvents()
    }

    fun startDiscovery() {
        googleCastBridge.start()
        serverClient.connectWebSocket()
        clipboardService.start()
        dlnaDiscoveryJob?.cancel()
        dlnaDiscoveryJob = scope.launch {
            dlnaBridge.discover()
            serverClient.refreshTargets()
            val live = serverClient.fetchLiveActivities()
            if (live.isNotEmpty()) _liveActivities.value = live
        }
    }

    fun stopDiscovery() {
        dlnaDiscoveryJob?.cancel()
        dlnaDiscoveryJob = null
        googleCastBridge.stop()
        serverClient.disconnectWebSocket()
        clipboardService.stop()
    }

    fun refreshAllTargets() {
        faserfDiscovery.refreshNow()
        googleCastBridge.refreshNow()
        dlnaDiscoveryJob?.cancel()
        dlnaDiscoveryJob = scope.launch {
            dlnaBridge.discover()
            serverClient.refreshTargets()
        }
    }

    override fun requestHandoff(payload: UniversalHandoffPayload, titleOverride: String?) {
        openPicker(payload, titleOverride)
    }

    override fun requestPull(fromDeviceId: String?) {
        scope.launch {
            val targetPeerId = fromDeviceId ?: _activeRemoteSession.value?.targetId
            if (targetPeerId != null && faserfDiscovery.peers.value.any { it.id == targetPeerId }) {
                val cfg = configStore.current
                dispatcher.getOrCreateSender(targetPeerId).sendCommand(
                    CastCommand.RequestTransferOut(cfg.deviceId, cfg.deviceName),
                )
            }
            serverClient.pullFrom(fromDeviceId)
            _activeRemoteSession.value = null
        }
    }

    override fun reportActiveContext(appId: String, title: String, stateJson: String?) {
        serverClient.reportContext(appId, title, stateJson)
    }

    override fun openNfcTagWriter(targetId: String, roomName: String) {
        _nfcWriterTarget.value = NfcWriterTarget(targetId = targetId, roomName = roomName)
    }

    fun dismissNfcTagWriter() {
        _nfcWriterTarget.value = null
    }

    override fun startTogetherRoom(mediaKind: String, itemId: String, title: String, positionMs: Long) {
        scope.launch {
            serverClient.createTogetherRoom(mediaKind, itemId, title, positionMs)?.let { room ->
                _togetherRoom.value = room
            }
        }
    }

    override fun setRoomAutoSwitch(room: String, enabled: Boolean) {
        val key = room.trim().lowercase()
        if (key.isEmpty()) return
        roomAutoSwitchCache[key] = enabled
        prefs.edit().putBoolean("room_$key", enabled).apply()
        scope.launch { serverClient.setProximityRule(room, enabled) }
    }

    override fun isRoomAutoSwitchEnabled(room: String): Boolean {
        val key = room.trim().lowercase()
        return roomAutoSwitchCache.getOrPut(key) { prefs.getBoolean("room_$key", false) }
    }

    override fun startContinuityCamera(mode: String) {
        scope.launch {
            continuityMedia.startSession(mode, _activeRemoteSession.value?.targetId)
        }
    }

    fun openPicker(payload: UniversalHandoffPayload, titleOverride: String? = null) {
        _activeRequest.value = UniversalHandoffRequest(payload = payload, titleOverride = titleOverride)
        refreshAllTargets()
    }

    fun dismissPicker() { _activeRequest.value = null }
    fun dismissVirtualAppBanner() { _virtualAppSyncBanner.value = null }
    fun dismissProximitySuggestion() { _proximitySuggestion.value = null }
    fun clearOutcome() { _lastOutcome.value = null }

    fun answerWanApproval(handoffId: String, approved: Boolean) {
        _pendingWanApproval.value = null
        scope.launch {
            if (approved) serverClient.approveHandoff(handoffId) else serverClient.rejectHandoff(handoffId)
        }
    }

    fun submitPairingPin(pin: String) {
        val prompt = _pairingPrompt.value ?: return
        _pairingPrompt.value = null
        scope.launch { serverClient.submitPairingPin(prompt.protocol.name, prompt.targetId, pin) }
    }

    fun dismissPairingPrompt() { _pairingPrompt.value = null }

    suspend fun handoff(target: HandoffTarget, payload: UniversalHandoffPayload): UniversalHandoffOutcome {
        val outcome = dispatcher.dispatch(target, payload)
        _lastOutcome.value = outcome
        if (outcome.ok && outcome.ackedByReceiver) {
            _activeRequest.value = null
            if (payload.pauseSourceOnSuccess && payload.kind.isMedia) {
                onPauseLocalMedia()
            }
            if (payload.kind.isMedia) {
                _activeRemoteSession.value = ActiveRemoteSession(
                    targetId = target.id,
                    targetName = target.name,
                    protocol = target.protocol,
                    kind = payload.kind,
                    title = payload.title,
                    subtitle = payload.subtitle,
                    isPlaying = payload.isPlaying,
                    positionMs = payload.positionMs,
                    durationMs = payload.durationMs,
                    payload = payload,
                )
            }
        } else if (!outcome.ok && (target.protocol == HandoffProtocol.AIRPLAY_2 || target.protocol == HandoffProtocol.MATTER_CASTING) &&
            outcome.message.contains("401")
        ) {
            _pairingPrompt.value = HandoffPairingPrompt(target.id, target.name, target.protocol, outcome.message)
        }
        return outcome
    }

    fun sendRemoteControl(action: String, value: Any? = null) {
        val session = _activeRemoteSession.value ?: return
        scope.launch {
            when (action) {
                "disconnect" -> {
                    _activeRemoteSession.value = null
                    if (session.protocol == HandoffProtocol.GOOGLE_CAST) googleCastBridge.closeActiveSession()
                }
                "toggle_play" -> {
                    val next = !session.isPlaying
                    _activeRemoteSession.value = session.copy(isPlaying = next)
                    dispatchControl(session, if (next) "play" else "pause", value)
                }
                else -> dispatchControl(session, action, value)
            }
        }
    }

    fun handleNfcTap(request: NfcHandoffRequest, activePayload: UniversalHandoffPayload? = null) {
        NfcHandoffManager.triggerHapticPulse(context)
        val playingOnTarget = _activeRemoteSession.value?.targetId == request.target
        when (NfcHandoffManager.resolveAction(request, playingOnTarget)) {
            NfcToggleAction.PULL -> requestPull(request.target)
            NfcToggleAction.PUSH -> {
                val target = allTargets.value.firstOrNull { it.id == request.target } ?: return
                val payload = activePayload ?: _activeRemoteSession.value?.payload ?: return
                scope.launch { handoff(target, payload) }
            }
        }
    }

    fun dispose() {
        stopDiscovery()
        dispatcher.closeAll()
    }

    private suspend fun dispatchControl(session: ActiveRemoteSession, action: String, value: Any?) {
        when (session.protocol) {
            HandoffProtocol.FASERF_PEER -> {
                val cmd = when (action) {
                    "play" -> CastCommand.Play
                    "pause" -> CastCommand.Pause
                    "next" -> CastCommand.QueueNext
                    "prev" -> CastCommand.QueuePrev
                    "seek" -> CastCommand.Seek((value as? Number)?.toLong() ?: 0L)
                    "volume" -> CastCommand.SetVolume((value as? Number)?.toFloat() ?: 0.7f)
                    else -> CastCommand.RequestSnapshot
                }
                dispatcher.getOrCreateSender(session.targetId).sendCommand(cmd)
            }
            HandoffProtocol.DLNA_UPNP -> when (action) {
                "play" -> dlnaBridge.play(session.targetId)
                "pause" -> dlnaBridge.pause(session.targetId)
                "seek" -> dlnaBridge.seek(session.targetId, (value as? Number)?.toLong() ?: 0L)
                "volume" -> dlnaBridge.setVolume(session.targetId, (((value as? Number)?.toFloat() ?: 0.7f) * 100).toInt())
            }
            HandoffProtocol.GOOGLE_CAST -> googleCastBridge.activeSession?.let { s ->
                when (action) {
                    "play" -> s.play()
                    "pause" -> s.pause()
                    "seek" -> s.seek((value as? Number)?.toLong() ?: 0L)
                    "volume" -> s.setVolume((value as? Number)?.toFloat() ?: 0.7f)
                }
            }
            else -> serverClient.sendControl(session.targetId, action, value)
        }
    }

    private fun observeServerEvents() {
        scope.launch {
            serverClient.events.collect { event ->
                when (event) {
                    is ServerHandoffEvent.ApprovalRequired -> _pendingWanApproval.value = event.approval
                    is ServerHandoffEvent.LiveActivitiesUpdated -> _liveActivities.value = event.activities
                    is ServerHandoffEvent.ActivitySnapshot -> _continuityEntries.value = event.entries
                    is ServerHandoffEvent.ClipboardSynced -> clipboardService.ingestRemoteEntry(event.entry)
                    is ServerHandoffEvent.ProximitySuggested -> {
                        val s = event.suggestion
                        val auto = isRoomAutoSwitchEnabled(s.room)
                        _proximitySuggestion.value = s.copy(autoSwitchEnabled = auto)
                    }
                    is ServerHandoffEvent.TogetherSynced -> _togetherRoom.value = event.state
                    is ServerHandoffEvent.HandoffReceived -> {
                        val appId = event.raw.optString("virtual_app_id")
                        if (appId.isNotBlank()) {
                            _virtualAppSyncBanner.value = VirtualAppSyncBanner(
                                appId = appId,
                                title = event.raw.optString("title", appId),
                                route = event.raw.optString("virtual_app_route").takeIf { it.isNotBlank() },
                                stateJson = event.raw.optString("virtual_app_state_json").takeIf { it.isNotBlank() },
                                sourceDeviceName = event.raw.optString("source_device_name"),
                            )
                        }
                    }
                    is ServerHandoffEvent.HandoffAck -> {
                        if (!event.ok) FaserfLogger.w(TAG, "Handoff ACK failed (${event.handoffId}): ${event.message}")
                    }
                    is ServerHandoffEvent.PullRequest -> {
                        onPauseLocalMedia()
                        _activeRemoteSession.value = null
                    }
                }
            }
        }
    }

    private fun mapFaserfPeer(peer: CastServiceAnnouncement, isPaired: Boolean): HandoffTarget {
        val hint = "${peer.deviceType} ${peer.name}".lowercase()
        val isDesktop = hint.contains("desktop") || hint.contains("windows") || hint.contains("pc")
        val isPhone = hint.contains("phone") || hint.contains("pixel") || hint.contains("handy")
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
            roomName = faserfDiscovery.roomFor(peer.id),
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
        private const val PREFS_ROOM_RULES = "faserf_handoff_room_rules"
    }
}
