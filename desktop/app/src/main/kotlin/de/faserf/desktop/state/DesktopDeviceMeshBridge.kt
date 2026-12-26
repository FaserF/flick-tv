// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.mesh.MeshActivityState
import de.faserf.mesh.MeshConnectAction
import de.faserf.mesh.MeshConnectCommand
import de.faserf.mesh.MeshHandoffAck
import de.faserf.mesh.MeshHandoffEnvelope
import de.faserf.mesh.MeshHandoffKind
import de.faserf.mesh.MeshPlaybackState
import de.faserf.mesh.MeshQueueTrack
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Base64

/**
 * Pure-logic Desktop executor for Unified Device Mesh Connect commands and auto-executing handoffs.
 * Works both over HA WebSocket and direct Companion v2 HTTP (`/api/v1/mesh/...`).
 */
class DesktopDeviceMeshBridge(
    private val localDeviceId: String,
    private val musicController: DesktopMusicController,
    private val onNavigateRoute: (DesktopRoute) -> Unit = {},
    private val onPlayVideo: (title: String, url: String, startSec: Double) -> Unit = { _, _, _ -> },
    private val onOpenWebUrl: (String) -> Boolean = ::openUrlInDefaultBrowser,
    private val onApplyClipboard: (String, String) -> Unit = { _, _ -> },
    private val onJoinTogether: (roomId: String, kind: String, itemId: String, startMs: Long) -> Unit = { _, _, _, _ -> },
    private val onToast: (String) -> Unit = {},
    private val downloadsDir: Path = Paths.get(System.getProperty("user.home", "."), "Downloads"),
) {
    fun currentActivity(): MeshActivityState? {
        val ms = musicController.state.value
        val tr = ms.currentTrack ?: return null
        val pb = buildPlaybackState(ms) ?: return null
        return MeshActivityState(
            appId = "music_hub",
            kind = MeshHandoffKind.MUSIC_AUDIO,
            title = tr.title,
            subtitle = tr.artist,
            artworkUrl = tr.artworkUrl.takeIf { it.isNotBlank() },
            itemId = tr.id,
            playback = pb,
        )
    }

    fun executeConnectCommand(command: MeshConnectCommand): MeshHandoffAck {
        val ms = musicController.state.value
        val ok = when (command.action) {
            MeshConnectAction.PLAY -> { if (!ms.isPlaying) musicController.togglePlayPause(); true }
            MeshConnectAction.PAUSE -> { if (ms.isPlaying) musicController.togglePlayPause(); true }
            MeshConnectAction.TOGGLE -> { musicController.togglePlayPause(); true }
            MeshConnectAction.STOP -> { if (ms.isPlaying) musicController.togglePlayPause(); musicController.seekTo(0.0); true }
            MeshConnectAction.NEXT -> { musicController.next(); true }
            MeshConnectAction.PREVIOUS -> { musicController.previous(); true }
            MeshConnectAction.SEEK -> {
                musicController.seekTo(((command.numberValue ?: 0.0) / 1000.0).coerceAtLeast(0.0))
                true
            }
            MeshConnectAction.VOLUME -> {
                musicController.setVolume((command.numberValue?.toFloat() ?: ms.volume).coerceIn(0f, 1f))
                true
            }
            MeshConnectAction.MUTE -> {
                val mute = command.boolValue ?: (ms.volume > 0f)
                musicController.setVolume(if (mute) 0f else 0.8f)
                true
            }
            MeshConnectAction.SHUFFLE -> {
                val desired = command.boolValue ?: !ms.shuffle
                if (desired != ms.shuffle) musicController.toggleShuffle()
                true
            }
            MeshConnectAction.REPEAT -> {
                val desired = command.stringValue?.lowercase()
                if (desired != null && desired != ms.repeatMode.lowercase()) {
                    repeat(3) {
                        if (musicController.state.value.repeatMode.lowercase() != desired) {
                            musicController.cycleRepeatMode()
                        }
                    }
                } else {
                    musicController.cycleRepeatMode()
                }
                true
            }
            MeshConnectAction.QUEUE_ADD -> {
                val qt = command.queueTrack ?: return MeshHandoffAck(command.requestId, localDeviceId, false, "Missing track")
                val curQueue = musicController.state.value.queue + qt.toDesktopTrack()
                val cur = musicController.state.value.currentTrack
                if (cur != null) musicController.playTrack(cur, curQueue, musicController.state.value.positionSec)
                else musicController.playTrack(qt.toDesktopTrack(), curQueue, 0.0)
                true
            }
            MeshConnectAction.QUEUE_REMOVE -> {
                val idx = command.fromIndex ?: return MeshHandoffAck(command.requestId, localDeviceId, false, "Missing index")
                val curQueue = musicController.state.value.queue
                if (idx !in curQueue.indices) return MeshHandoffAck(command.requestId, localDeviceId, false, "Index out of bounds")
                val nextQ = curQueue.toMutableList().apply { removeAt(idx) }
                val cur = nextQ.getOrNull(musicController.state.value.queueIndex.coerceAtMost((nextQ.size - 1).coerceAtLeast(0)))
                if (cur != null) musicController.playTrack(cur, nextQ, musicController.state.value.positionSec)
                else musicController.clearQueue()
                true
            }
            MeshConnectAction.QUEUE_REORDER -> {
                val from = command.fromIndex
                val to = command.toIndex
                if (from != null && to != null) { musicController.reorderQueue(from, to); true } else false
            }
            MeshConnectAction.QUEUE_JUMP -> {
                val idx = command.fromIndex ?: return MeshHandoffAck(command.requestId, localDeviceId, false, "Missing index")
                val target = musicController.state.value.queue.getOrNull(idx)
                    ?: return MeshHandoffAck(command.requestId, localDeviceId, false, "Track missing")
                musicController.playTrack(target, musicController.state.value.queue, 0.0)
                true
            }
            MeshConnectAction.AUDIO_ONLY, MeshConnectAction.TRANSFER -> true
        }
        return MeshHandoffAck(
            handoffId = command.requestId,
            targetDeviceId = localDeviceId,
            ok = ok,
            message = if (ok) "Executed ${command.action.wireId}" else "Command rejected",
            activePlayback = buildPlaybackState(musicController.state.value),
        )
    }

    fun executeIncomingHandoff(env: MeshHandoffEnvelope): MeshHandoffAck = when (env.kind) {
        MeshHandoffKind.MUSIC_AUDIO -> {
            val queue = env.queue.map { it.toDesktopTrack() }.ifEmpty {
                listOf(
                    DesktopMiniBarTrack(
                        id = env.itemId ?: env.handoffId,
                        title = env.title.ifBlank { "Track" },
                        artist = env.subtitle.orEmpty(),
                        streamUrl = env.streamUrl.orEmpty(),
                        artworkUrl = env.artworkUrl.orEmpty(),
                        durationSec = env.durationMs / 1000.0,
                        provider = env.provider ?: "music_hub",
                    ),
                )
            }
            val target = queue.getOrNull(env.queueIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0))) ?: queue.first()
            musicController.playTrack(target, queue, env.positionMs / 1000.0)
            if (env.shuffle != musicController.state.value.shuffle) musicController.toggleShuffle()
            if (env.repeatMode != musicController.state.value.repeatMode) {
                repeat(3) {
                    if (musicController.state.value.repeatMode != env.repeatMode) musicController.cycleRepeatMode()
                }
            }
            onNavigateRoute(DesktopRoute.MUSIC)
            onToast("Continuing ${target.title}")
            MeshHandoffAck(env.handoffId, localDeviceId, true, "Playing ${target.title}", activePlayback = buildPlaybackState(musicController.state.value))
        }
        MeshHandoffKind.CINEMA_VIDEO, MeshHandoffKind.VIDEO_YOUTUBE, MeshHandoffKind.LIVE_TV, MeshHandoffKind.CAMERA_STREAM -> {
            val url = env.streamUrl?.takeIf { it.isNotBlank() }
                ?: if (env.kind == MeshHandoffKind.VIDEO_YOUTUBE && !env.videoId.isNullOrBlank()) {
                    "https://www.youtube.com/watch?v=${env.videoId}"
                } else {
                    ""
                }
            if (url.isNotBlank()) onPlayVideo(env.title.ifBlank { "Video" }, url, env.positionMs / 1000.0)
            onNavigateRoute(DesktopRoute.CINEMA)
            onToast("Opened ${env.title.ifBlank { "Video" }}")
            MeshHandoffAck(env.handoffId, localDeviceId, true, "Opened video")
        }
        MeshHandoffKind.VIRTUAL_APP, MeshHandoffKind.VOICE_CALL -> {
            val route = resolveDesktopRouteForVirtualApp(env.virtualAppId.orEmpty(), env.virtualAppRoute)
            onNavigateRoute(route)
            onToast("Continued ${env.title.ifBlank { route.name }}")
            MeshHandoffAck(env.handoffId, localDeviceId, true, "Opened ${route.name}")
        }
        MeshHandoffKind.WEB_URL -> {
            val url = env.webUrl ?: env.streamUrl.orEmpty()
            val ok = url.isNotBlank() && onOpenWebUrl(url)
            MeshHandoffAck(env.handoffId, localDeviceId, ok, if (ok) "Opened link" else "Invalid URL")
        }
        MeshHandoffKind.CLIPBOARD_TEXT -> {
            val text = env.clipboardText.orEmpty()
            if (text.isNotBlank()) {
                onApplyClipboard(text, env.sourceDeviceId.orEmpty())
                onToast("Clipboard updated from ${env.sourceDeviceId ?: "fleet"}")
            }
            MeshHandoffAck(env.handoffId, localDeviceId, text.isNotBlank(), "Clipboard synced")
        }
        MeshHandoffKind.SHARED_FILE -> saveFileDrop(env)
        MeshHandoffKind.TOGETHER_JOIN -> {
            val roomId = env.togetherRoomId ?: env.itemId.orEmpty()
            onJoinTogether(roomId, env.provider ?: "music_audio", env.itemId.orEmpty(), env.positionMs)
            onToast("Joined Together room $roomId")
            MeshHandoffAck(env.handoffId, localDeviceId, true, "Joined $roomId")
        }
        MeshHandoffKind.SCREEN_MIRROR -> {
            onNavigateRoute(DesktopRoute.PHONE_LINK)
            MeshHandoffAck(env.handoffId, localDeviceId, true, "Mirror opened")
        }
    }

    fun buildPullEnvelope(requesterId: String): MeshHandoffEnvelope? {
        val ms = musicController.state.value
        val cur = ms.currentTrack ?: return null
        return MeshHandoffEnvelope(
            sourceDeviceId = localDeviceId,
            targetDeviceId = requesterId,
            kind = MeshHandoffKind.MUSIC_AUDIO,
            title = cur.title,
            subtitle = cur.artist,
            artworkUrl = cur.artworkUrl.takeIf { it.isNotBlank() },
            streamUrl = cur.streamUrl.takeIf { it.isNotBlank() },
            itemId = cur.id,
            positionMs = (ms.positionSec * 1000.0).toLong().coerceAtLeast(0L),
            durationMs = (ms.durationSec * 1000.0).toLong().coerceAtLeast(0L),
            isPlaying = ms.isPlaying,
            queue = ms.queue.map { it.toMeshQueueTrack() },
            queueIndex = ms.queueIndex,
            shuffle = ms.shuffle,
            repeatMode = ms.repeatMode,
            provider = cur.provider,
            virtualAppId = "music_hub",
            autoExecute = true,
            pauseSourceOnAck = true,
        )
    }

    private fun saveFileDrop(env: MeshHandoffEnvelope): MeshHandoffAck {
        val rawName = env.fileName?.trim().orEmpty().ifBlank { "shared_file_${System.currentTimeMillis()}" }
        val safeName = Paths.get(rawName).fileName.toString()
        val b64 = env.fileBase64
        if (!b64.isNullOrBlank()) {
            return runCatching {
                Files.createDirectories(downloadsDir)
                val dest = downloadsDir.resolve(safeName)
                Files.write(dest, Base64.getDecoder().decode(b64))
                onToast("Saved $safeName to Downloads")
                MeshHandoffAck(env.handoffId, localDeviceId, true, "Saved $safeName")
            }.getOrElse { err ->
                MeshHandoffAck(env.handoffId, localDeviceId, false, err.message ?: "Save failed")
            }
        }
        if (!env.fileUrl.isNullOrBlank()) {
            onOpenWebUrl(env.fileUrl!!)
            return MeshHandoffAck(env.handoffId, localDeviceId, true, "Opened file download")
        }
        return MeshHandoffAck(env.handoffId, localDeviceId, false, "Empty file drop")
    }

    companion object {
        fun buildPlaybackState(ms: DesktopMusicUiState): MeshPlaybackState? {
            val tr = ms.currentTrack ?: return null
            return MeshPlaybackState(
                trackId = tr.id,
                title = tr.title,
                artist = tr.artist,
                album = tr.album,
                artworkUrl = tr.artworkUrl.takeIf { it.isNotBlank() },
                streamUrl = tr.streamUrl.takeIf { it.isNotBlank() },
                provider = tr.provider,
                positionMs = (ms.positionSec * 1000.0).toLong().coerceAtLeast(0L),
                durationMs = (ms.durationSec * 1000.0).toLong().coerceAtLeast(0L),
                isPlaying = ms.isPlaying,
                volume = ms.volume.coerceIn(0f, 1f),
                muted = ms.volume <= 0f,
                shuffle = ms.shuffle,
                repeatMode = ms.repeatMode.ifBlank { "off" },
                queue = ms.queue.map { it.toMeshQueueTrack() },
                queueIndex = ms.queueIndex.coerceAtLeast(0),
            )
        }

        private fun DesktopMiniBarTrack.toMeshQueueTrack() = MeshQueueTrack(
            id = id,
            title = title,
            artist = artist,
            album = album,
            artworkUrl = artworkUrl.takeIf { it.isNotBlank() },
            streamUrl = streamUrl.takeIf { it.isNotBlank() },
            provider = provider,
            durationMs = (durationSec * 1000.0).toLong().coerceAtLeast(0L),
        )

        private fun MeshQueueTrack.toDesktopTrack() = DesktopMiniBarTrack(
            id = id,
            title = title,
            artist = artist,
            album = album,
            streamUrl = streamUrl.orEmpty(),
            artworkUrl = artworkUrl.orEmpty(),
            durationSec = durationMs / 1000.0,
            provider = provider,
        )
    }
}
