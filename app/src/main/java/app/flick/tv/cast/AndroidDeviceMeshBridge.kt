// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.content.Context
import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastEvent
import de.faserf.cast.model.CastItem
import de.faserf.cast.model.CastServerAccess
import de.faserf.cast.model.CastServerKind
import de.faserf.common.EcosystemConfigStore
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.NativePlayerUiState
import de.faserf.mesh.CompanionDeviceMeshClient
import de.faserf.mesh.DeviceMeshSessionManager
import de.faserf.mesh.DeviceMeshTransport
import de.faserf.mesh.HybridDeviceMeshTransport
import de.faserf.mesh.MeshActivityState
import de.faserf.mesh.MeshConnectAction
import de.faserf.mesh.MeshConnectCommand
import de.faserf.mesh.MeshDevice
import de.faserf.mesh.MeshHandoffAck
import de.faserf.mesh.MeshHandoffEnvelope
import de.faserf.mesh.MeshHandoffKind
import de.faserf.mesh.MeshPlatform
import de.faserf.mesh.MeshPlaybackState
import de.faserf.mesh.MeshQueueTrack
import de.faserf.mesh.MeshTogetherRoom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Connects [DeviceMeshSessionManager] to Android's [FaserfPlaybackController],
 * [CastLoadDispatcher], clipboard, and Together Mode drift synchronization.
 */
class AndroidDeviceMeshBridge(
    private val context: Context,
    private val configStore: EcosystemConfigStore,
    private val playbackController: FaserfPlaybackController,
    private val wsTransport: DeviceMeshTransport,
    private val platform: MeshPlatform = MeshPlatform.ANDROID_PHONE,
    private val onClipboardReceived: (String) -> Unit = {},
    private val onLoadCallbacks: CastLoadDispatcher.Callbacks = object : CastLoadDispatcher.Callbacks {},
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val companionClient = CompanionDeviceMeshClient()

    private val hybridTransport = HybridDeviceMeshTransport(
        primaryWs = wsTransport,
        companionClient = companionClient,
        companionUrlLookup = { targetId -> manager.companionUrlFor(targetId) },
        companionTokenLookup = { configStore.current.haToken },
    )

    val manager: DeviceMeshSessionManager by lazy {
        val cfg = configStore.current
        DeviceMeshSessionManager(
            localDeviceId = cfg.deviceId.ifBlank { "android-device" },
            localDeviceName = cfg.deviceName.ifBlank { "Android" },
            localPlatform = platform,
            transport = hybridTransport,
            scope = scope,
        )
    }

    fun startObservingPlayback() {
        scope.launch {
            playbackController.uiState
                .distinctUntilChanged { a, b ->
                    a.track?.id == b.track?.id &&
                        a.isPlaying == b.isPlaying &&
                        a.shuffle == b.shuffle &&
                        a.repeatMode == b.repeatMode &&
                        a.queue.size == b.queue.size &&
                        kotlin.math.abs(a.positionMs - b.positionMs) < 3_000L
                }
                .collect { snap ->
                    buildActivityFromPlayback(snap)?.let { act ->
                        manager.reportLocalActivity(act)
                    }
                    manager.togetherRoom.value?.let { room ->
                        maybeSnapTogether(room, snap.positionMs)
                    }
                }
        }
    }

    fun executeConnectCommand(command: MeshConnectCommand): MeshHandoffAck {
        val targetId = configStore.current.deviceId.ifBlank { command.targetDeviceId }
        val snap = playbackController.uiState.value
        val ok = when (command.action) {
            MeshConnectAction.PLAY -> { if (!snap.isPlaying) playbackController.togglePlayPause(); true }
            MeshConnectAction.PAUSE -> { if (snap.isPlaying) playbackController.togglePlayPause(); true }
            MeshConnectAction.TOGGLE, MeshConnectAction.STOP -> { playbackController.togglePlayPause(); true }
            MeshConnectAction.NEXT -> { playbackController.skipNext(); true }
            MeshConnectAction.PREVIOUS -> { playbackController.skipPrevious(); true }
            MeshConnectAction.SEEK -> {
                val ms = (command.numberValue?.toLong() ?: snap.positionMs).coerceAtLeast(0L)
                playbackController.seekToMs(ms)
                true
            }
            MeshConnectAction.SHUFFLE -> {
                val desired = command.boolValue ?: !snap.shuffle
                if (desired != snap.shuffle) playbackController.toggleShuffle()
                true
            }
            MeshConnectAction.REPEAT -> {
                val target = command.stringValue?.lowercase()
                if (target != null && target != snap.repeatMode.lowercase()) {
                    repeat(3) {
                        if (playbackController.uiState.value.repeatMode.lowercase() != target) {
                            playbackController.cycleRepeatMode()
                        }
                    }
                } else {
                    playbackController.cycleRepeatMode()
                }
                true
            }
            MeshConnectAction.QUEUE_ADD -> {
                command.queueTrack?.let { qt -> playbackController.addToQueue(qt.toPlaybackTrack()) } != null
            }
            MeshConnectAction.QUEUE_REMOVE -> {
                command.fromIndex?.let { playbackController.removeFromQueue(it); true } ?: false
            }
            MeshConnectAction.QUEUE_REORDER -> {
                val from = command.fromIndex
                val to = command.toIndex
                if (from != null && to != null) { playbackController.reorderQueue(from, to); true } else false
            }
            MeshConnectAction.QUEUE_JUMP -> {
                command.fromIndex?.let { playbackController.jumpToQueueIndex(it); true } ?: false
            }
            MeshConnectAction.VOLUME, MeshConnectAction.MUTE, MeshConnectAction.AUDIO_ONLY, MeshConnectAction.TRANSFER -> true
        }
        return MeshHandoffAck(
            handoffId = command.requestId,
            targetDeviceId = targetId,
            ok = ok,
            message = if (ok) "Executed ${command.action.wireId}" else "Command ignored",
            activePlayback = buildPlaybackState(playbackController.uiState.value),
        )
    }

    fun executeIncomingHandoff(envelope: MeshHandoffEnvelope): MeshHandoffAck {
        val localId = configStore.current.deviceId.ifBlank { envelope.targetDeviceId }
        if (envelope.kind == MeshHandoffKind.CLIPBOARD_TEXT) {
            val text = envelope.clipboardText.orEmpty()
            if (text.isNotBlank()) onClipboardReceived(text)
            return MeshHandoffAck(envelope.handoffId, localId, ok = text.isNotBlank(), message = "Clipboard synced")
        }
        val item = envelopeToCastItem(envelope)
        val cfg = configStore.current
        val access = CastServerAccess(
            kind = CastServerKind.JELLYFIN,
            serverId = cfg.deviceId.ifBlank { "launcher-local" },
            name = cfg.deviceName.ifBlank { "Smart Home Launcher" },
            baseUrls = listOf(cfg.jellyfinUrl.ifBlank { cfg.mediaHubUrl }.ifBlank { "http://localhost" }),
            token = cfg.jellyfinApiKey.ifBlank { cfg.mediaHubToken }.ifBlank { "ephemeral" },
            userId = cfg.deviceId.ifBlank { "user" },
            deviceId = localId,
        )
        var acked = true
        var ackMsg = "Playing on ${cfg.deviceName.ifBlank { localId }}"
        CastLoadDispatcher.dispatch(
            context = context,
            command = CastCommand.Load(access = access, item = item),
            videoBackendPreference = "native",
            playbackController = playbackController,
            sendError = { err ->
                acked = false
                ackMsg = err.message
            },
            callbacks = onLoadCallbacks,
        )
        return MeshHandoffAck(
            handoffId = envelope.handoffId,
            targetDeviceId = localId,
            ok = acked,
            message = ackMsg,
            activePlayback = buildPlaybackState(playbackController.uiState.value),
        )
    }

    fun buildCurrentPullEnvelope(requesterId: String): MeshHandoffEnvelope? {
        val snap = playbackController.uiState.value
        val active = snap.track ?: return null
        val queue = snap.queue.ifEmpty { listOf(active) }.map { it.toMeshQueueTrack() }
        val idx = snap.queue.indexOfFirst { it.id == active.id }.takeIf { it >= 0 } ?: 0
        return MeshHandoffEnvelope(
            sourceDeviceId = configStore.current.deviceId,
            targetDeviceId = requesterId,
            kind = MeshHandoffKind.MUSIC_AUDIO,
            title = active.title,
            subtitle = active.artist,
            artworkUrl = active.artworkUrl,
            streamUrl = active.uri,
            itemId = active.id,
            positionMs = snap.positionMs.coerceAtLeast(0L),
            durationMs = snap.durationMs.coerceAtLeast(active.durationMs),
            isPlaying = snap.isPlaying,
            queue = queue,
            queueIndex = idx,
            shuffle = snap.shuffle,
            repeatMode = snap.repeatMode,
            provider = active.source,
            virtualAppId = "music_hub",
            autoExecute = true,
            pauseSourceOnAck = true,
        )
    }

    private fun maybeSnapTogether(room: MeshTogetherRoom, localPosMs: Long) {
        val drift = DeviceMeshSessionManager.computeTogetherDriftMs(room, localPosMs)
        if (DeviceMeshSessionManager.shouldSnapTogether(drift)) {
            playbackController.seekToMs((localPosMs + drift).coerceAtLeast(0L))
        }
    }

    companion object {
        fun buildPlaybackState(snap: NativePlayerUiState): MeshPlaybackState? {
            val active = snap.track ?: return null
            val queue = snap.queue.ifEmpty { listOf(active) }.map { it.toMeshQueueTrack() }
            val idx = snap.queue.indexOfFirst { it.id == active.id }.takeIf { it >= 0 } ?: 0
            return MeshPlaybackState(
                trackId = active.id,
                title = active.title,
                artist = active.artist,
                album = active.album,
                artworkUrl = active.artworkUrl,
                streamUrl = active.uri,
                provider = active.source.ifBlank { "music_hub" },
                positionMs = snap.positionMs.coerceAtLeast(0L),
                durationMs = snap.durationMs.coerceAtLeast(active.durationMs),
                isPlaying = snap.isPlaying,
                shuffle = snap.shuffle,
                repeatMode = snap.repeatMode.ifBlank { "off" },
                queue = queue,
                queueIndex = idx,
            )
        }

        fun buildActivityFromPlayback(snap: NativePlayerUiState): MeshActivityState? {
            val pb = buildPlaybackState(snap) ?: return null
            return MeshActivityState(
                appId = "music_hub",
                kind = MeshHandoffKind.MUSIC_AUDIO,
                title = pb.title,
                subtitle = pb.artist,
                artworkUrl = pb.artworkUrl,
                itemId = pb.trackId,
                playback = pb,
            )
        }

        fun envelopeToCastItem(env: MeshHandoffEnvelope): CastItem = when (env.kind) {
            MeshHandoffKind.MUSIC_AUDIO -> {
                val meta = JSONArray().apply {
                    env.queue.forEach { t ->
                        put(
                            JSONObject()
                                .put("id", t.id)
                                .put("title", t.title)
                                .put("artist", t.artist)
                                .put("album", t.album)
                                .put("artworkUrl", t.artworkUrl)
                                .put("streamUrl", t.streamUrl)
                                .put("durationMs", t.durationMs)
                                .put("source", t.provider),
                        )
                    }
                }
                val ids = env.queue.map { it.id }.ifEmpty { listOfNotNull(env.itemId) }
                CastItem.MusicQueue(
                    trackIds = ids,
                    startIndex = env.queueIndex,
                    startMs = env.positionMs,
                    tracksMetaJson = if (env.queue.isNotEmpty()) meta.toString() else null,
                    shuffle = env.shuffle,
                    repeatMode = env.repeatMode,
                    title = env.title,
                    artist = env.subtitle,
                    artworkUrl = env.artworkUrl,
                )
            }
            MeshHandoffKind.VIDEO_YOUTUBE -> CastItem.YouTubeVideo(
                videoId = env.videoId ?: env.itemId.orEmpty(),
                startMs = env.positionMs,
                title = env.title,
                artworkUrl = env.artworkUrl,
            )
            MeshHandoffKind.CINEMA_VIDEO -> CastItem.Video(
                itemId = env.itemId.orEmpty(),
                startMs = env.positionMs,
                streamUrl = env.streamUrl,
                title = env.title,
                audioStreamIndex = env.audioStreamIndex,
                subtitleStreamIndex = env.subtitleStreamIndex,
            )
            MeshHandoffKind.LIVE_TV -> CastItem.LiveTv(
                channelId = env.itemId.orEmpty(),
                streamUrl = env.streamUrl.orEmpty(),
                title = env.title,
            )
            MeshHandoffKind.CAMERA_STREAM -> CastItem.CameraStream(
                entityId = env.itemId.orEmpty(),
                streamUrl = env.streamUrl.orEmpty(),
                title = env.title,
            )
            MeshHandoffKind.WEB_URL -> CastItem.WebUrl(
                url = env.webUrl ?: env.streamUrl.orEmpty(),
                title = env.title,
            )
            MeshHandoffKind.CLIPBOARD_TEXT, MeshHandoffKind.SHARED_FILE -> CastItem.ClipboardFile(
                kind = if (env.kind == MeshHandoffKind.SHARED_FILE) "file" else "text",
                text = env.clipboardText,
                fileName = env.fileName,
                fileUrl = env.fileUrl,
                mimeType = env.fileMimeType,
            )
            MeshHandoffKind.SCREEN_MIRROR -> CastItem.ScreenMirror(
                streamUrl = env.streamUrl.orEmpty(),
                sourceName = env.title,
            )
            MeshHandoffKind.TOGETHER_JOIN -> CastItem.TogetherJoin(
                roomId = env.togetherRoomId ?: env.itemId.orEmpty(),
                mediaKind = env.provider ?: "music_audio",
                itemId = env.itemId.orEmpty(),
                startMs = env.positionMs,
            )
            MeshHandoffKind.VOICE_CALL -> CastItem.VoiceCallTransfer(
                threadId = env.itemId.orEmpty(),
                title = env.title,
            )
            MeshHandoffKind.VIRTUAL_APP -> CastItem.VirtualApp(
                appId = env.virtualAppId ?: "hub",
                route = env.virtualAppRoute,
                stateJson = env.virtualAppStateJson,
                title = env.title,
            )
        }

        private fun PlaybackTrack.toMeshQueueTrack() = MeshQueueTrack(
            id = id,
            title = title,
            artist = artist,
            album = album,
            artworkUrl = artworkUrl.takeIf { it.isNotBlank() },
            streamUrl = uri.takeIf { it.isNotBlank() },
            provider = source.ifBlank { "music_hub" },
            durationMs = durationMs.coerceAtLeast(0L),
        )

        private fun MeshQueueTrack.toPlaybackTrack() = PlaybackTrack(
            id = id,
            title = title,
            artist = artist,
            album = album,
            uri = streamUrl.orEmpty(),
            artworkUrl = artworkUrl.orEmpty(),
            durationMs = durationMs,
            source = provider,
        )
    }
}
