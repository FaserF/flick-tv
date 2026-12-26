// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.mesh.MeshConnectAction
import de.faserf.mesh.MeshConnectCommand
import de.faserf.mesh.MeshHandoffEnvelope
import de.faserf.mesh.MeshHandoffKind
import de.faserf.mesh.MeshQueueTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.Base64

class DesktopDeviceMeshTest {
    @Test
    fun `incoming music cinema app clipboard file and connect commands execute accurately`() {
        val played = mutableListOf<Pair<String, Double>>()
        val music = DesktopMusicController(onPlayAudio = { tr, sec -> played += tr.id to sec })
        val routes = mutableListOf<DesktopRoute>()
        val clips = mutableListOf<String>()
        val videos = mutableListOf<Triple<String, String, Double>>()
        val together = mutableListOf<String>()
        val tmpDir = Files.createTempDirectory("mesh-drop")

        val bridge = DesktopDeviceMeshBridge(
            localDeviceId = "pc-1",
            musicController = music,
            onNavigateRoute = { routes += it },
            onPlayVideo = { t, u, s -> videos += Triple(t, u, s) },
            onOpenWebUrl = { true },
            onApplyClipboard = { text, _ -> clips += text },
            onJoinTogether = { roomId, _, _, _ -> together += roomId },
            downloadsDir = tmpDir,
        )

        val ackMusic = bridge.executeIncomingHandoff(
            MeshHandoffEnvelope(
                handoffId = "hf-m",
                targetDeviceId = "pc-1",
                kind = MeshHandoffKind.MUSIC_AUDIO,
                title = "Song 1",
                positionMs = 30_000L,
                shuffle = true,
                repeatMode = "all",
                queue = listOf(
                    MeshQueueTrack("t1", "Song 1", "A", streamUrl = "http://x/1.mp3", durationMs = 120_000L),
                    MeshQueueTrack("t2", "Song 2", "B", streamUrl = "http://x/2.mp3", durationMs = 120_000L),
                ),
            ),
        )
        assertTrue(ackMusic.ok)
        assertEquals("t1", music.state.value.currentTrack?.id)
        assertEquals(30.0, music.state.value.positionSec, 0.01)
        assertTrue(music.state.value.shuffle)
        assertEquals("all", music.state.value.repeatMode)
        assertEquals(DesktopRoute.MUSIC, routes.last())

        assertTrue(bridge.executeConnectCommand(MeshConnectCommand(targetDeviceId = "pc-1", action = MeshConnectAction.NEXT)).ok)
        assertEquals("t2", music.state.value.currentTrack?.id)

        assertTrue(bridge.executeConnectCommand(MeshConnectCommand(targetDeviceId = "pc-1", action = MeshConnectAction.VOLUME, numberValue = 0.4)).ok)
        assertEquals(0.4f, music.state.value.volume, 0.01f)

        assertTrue(bridge.executeConnectCommand(MeshConnectCommand(targetDeviceId = "pc-1", action = MeshConnectAction.QUEUE_ADD, queueTrack = MeshQueueTrack("t3", "Song 3"))).ok)
        assertEquals(3, music.state.value.queue.size)

        assertTrue(bridge.executeIncomingHandoff(MeshHandoffEnvelope("hf-v", "phone", "pc-1", MeshHandoffKind.CINEMA_VIDEO, "Movie", streamUrl = "http://x/m.mkv", positionMs = 15_000L)).ok)
        assertEquals("Movie", videos.single().first)

        assertTrue(bridge.executeIncomingHandoff(MeshHandoffEnvelope("hf-a", "phone", "pc-1", MeshHandoffKind.VIRTUAL_APP, "Hermes", virtualAppId = "hermes")).ok)
        assertEquals(DesktopRoute.HERMES_CHAT, routes.last())

        assertTrue(bridge.executeIncomingHandoff(MeshHandoffEnvelope("hf-c", "phone", "pc-1", MeshHandoffKind.CLIPBOARD_TEXT, "Clip", clipboardText = "hello")).ok)
        assertEquals(listOf("hello"), clips)

        val encoded = Base64.getEncoder().encodeToString("payload".toByteArray())
        assertTrue(bridge.executeIncomingHandoff(MeshHandoffEnvelope("hf-f", "phone", "pc-1", MeshHandoffKind.SHARED_FILE, "note.txt", fileName = "note.txt", fileBase64 = encoded)).ok)
        assertEquals("payload", Files.readString(tmpDir.resolve("note.txt")))

        assertTrue(bridge.executeIncomingHandoff(MeshHandoffEnvelope("hf-t", "phone", "pc-1", MeshHandoffKind.TOGETHER_JOIN, "Room", togetherRoomId = "ROOM9")).ok)
        assertEquals(listOf("ROOM9"), together)
    }
}
