// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import de.faserf.cast.model.CastItem
import de.faserf.mesh.MeshHandoffEnvelope
import de.faserf.mesh.MeshHandoffKind
import de.faserf.mesh.MeshQueueTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidDeviceMeshBridgeTest {
    @Test
    fun `envelopeToCastItem maps all primary mesh handoff kinds accurately`() {
        val music = AndroidDeviceMeshBridge.envelopeToCastItem(
            MeshHandoffEnvelope(
                handoffId = "hf-1",
                targetDeviceId = "tv-1",
                kind = MeshHandoffKind.MUSIC_AUDIO,
                title = "Track",
                positionMs = 45_000L,
                queue = listOf(MeshQueueTrack("t1", "Track", "Artist", durationMs = 180_000L)),
            ),
        )
        assertTrue(music is CastItem.MusicQueue)
        assertEquals(45_000L, (music as CastItem.MusicQueue).startMs)

        val cinema = AndroidDeviceMeshBridge.envelopeToCastItem(
            MeshHandoffEnvelope(
                handoffId = "hf-2",
                targetDeviceId = "tv-1",
                kind = MeshHandoffKind.CINEMA_VIDEO,
                title = "Movie",
                itemId = "jf-1",
                audioStreamIndex = 1,
                subtitleStreamIndex = 2,
                positionMs = 10_000L,
            ),
        )
        assertTrue(cinema is CastItem.Video)
        assertEquals(1, (cinema as CastItem.Video).audioStreamIndex)
        assertEquals(2, cinema.subtitleStreamIndex)

        val yt = AndroidDeviceMeshBridge.envelopeToCastItem(
            MeshHandoffEnvelope(handoffId = "hf-3", targetDeviceId = "tv-1", kind = MeshHandoffKind.VIDEO_YOUTUBE, title = "YT", videoId = "abc123"),
        )
        assertTrue(yt is CastItem.YouTubeVideo)
        assertEquals("abc123", (yt as CastItem.YouTubeVideo).videoId)

        val app = AndroidDeviceMeshBridge.envelopeToCastItem(
            MeshHandoffEnvelope(
                handoffId = "hf-4",
                targetDeviceId = "tv-1",
                kind = MeshHandoffKind.VIRTUAL_APP,
                title = "Hermes",
                virtualAppId = "hermes",
                virtualAppStateJson = """{"threadId":"t9"}""",
            ),
        )
        assertTrue(app is CastItem.VirtualApp)
        assertEquals("hermes", (app as CastItem.VirtualApp).appId)

        val web = AndroidDeviceMeshBridge.envelopeToCastItem(
            MeshHandoffEnvelope(handoffId = "hf-5", targetDeviceId = "tv-1", kind = MeshHandoffKind.WEB_URL, title = "Docs", webUrl = "https://example.com"),
        )
        assertTrue(web is CastItem.WebUrl)
        assertEquals("https://example.com", (web as CastItem.WebUrl).url)

        val together = AndroidDeviceMeshBridge.envelopeToCastItem(
            MeshHandoffEnvelope(handoffId = "hf-6", targetDeviceId = "tv-1", kind = MeshHandoffKind.TOGETHER_JOIN, title = "Room", togetherRoomId = "ROOM1", itemId = "t1"),
        )
        assertTrue(together is CastItem.TogetherJoin)
        assertEquals("ROOM1", (together as CastItem.TogetherJoin).roomId)
    }
}
