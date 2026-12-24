package de.faserf.mediahub

import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastItem
import de.faserf.cast.model.CastMessageCodec
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.cast.MusicCastPayloadBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicCastQueuePayloadTest {
    @Test fun buildsMusicQueuePayloadWithClampedStartIndexAndRoundTrips() {
        val queue = listOf(
            PlaybackTrack(id = "trk-1", title = "Intro", artist = "Artist", source = "spotify"),
            PlaybackTrack(id = "trk-2", title = "Main", artist = "Artist", source = "youtube_music"),
            PlaybackTrack(id = "trk-3", title = "Outro", artist = "Artist", source = "jellyfin"),
        )
        val payload = MusicCastPayloadBuilder.buildMusicQueue(
            queue = queue,
            activeTrackId = "trk-2",
            positionMs = 42_500L,
            shuffle = true,
            title = "Evening Mix",
        )
        assertNotNull(payload)
        assertEquals(listOf("trk-1", "trk-2", "trk-3"), payload!!.trackIds)
        assertEquals(1, payload.startIndex)
        assertEquals(42_500L, payload.startMs)
        assertEquals("Evening Mix", payload.title)
        assertTrue(payload.shuffle)
        assertNotNull(payload.tracksMetaJson)
        assertTrue(payload.tracksMetaJson!!.contains("\"title\":\"Main\""))

        val decoded = CastItem.fromJson(payload.toJson()) as CastItem.MusicQueue
        assertEquals(payload, decoded)
    }

    @Test fun returnsNullForEmptyQueueAndRedactsServerAccessToken() {
        assertNull(MusicCastPayloadBuilder.buildMusicQueue(emptyList(), null, 0L))

        val secretToken = "super-secret-token-xyz"
        val cfg = MediaServerConfig(
            id = "srv-1",
            name = "Home Jellyfin",
            kind = MediaServerKind.JELLYFIN,
            baseUrls = listOf("https://media.example.org"),
            userId = "user-42",
            userName = "listener",
            deviceId = "dev-1",
            token = secretToken,
        )
        val access = MusicCastPayloadBuilder.buildServerAccess(cfg)
        assertNotNull(access)
        assertFalse(access.toString().contains(secretToken))
        assertTrue(access.toString().contains("<REDACTED>"))

        val queue = listOf(PlaybackTrack(id = "trk-1", title = "Song", source = "jellyfin"))
        val item = MusicCastPayloadBuilder.buildMusicQueue(queue, "trk-1", 0L)!!
        val bytes = CastMessageCodec.encodeCommand(CastCommand.Load(access!!, item))
        val decoded = CastMessageCodec.decodeCommand(bytes) as CastCommand.Load
        assertEquals(item, decoded.item)
        assertEquals(cfg.id, decoded.access.serverId)
    }

    @Test fun encodesQueueMutationCastCommands() {
        val reorder = CastMessageCodec.decodeCommand(
            CastMessageCodec.encodeCommand(CastCommand.QueueReorder(0, 2)),
        ) as CastCommand.QueueReorder
        assertEquals(0, reorder.fromIndex)
        assertEquals(2, reorder.toIndex)

        val jump = CastMessageCodec.decodeCommand(
            CastMessageCodec.encodeCommand(CastCommand.QueueJump(1)),
        ) as CastCommand.QueueJump
        assertEquals(1, jump.index)

        val remove = CastMessageCodec.decodeCommand(
            CastMessageCodec.encodeCommand(CastCommand.QueueRemove(3)),
        ) as CastCommand.QueueRemove
        assertEquals(3, remove.index)
    }
}
