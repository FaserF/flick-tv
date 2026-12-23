package de.faserf.mediahub

import de.faserf.cinemaproto.api.MusicBitratePreset
import de.faserf.mediacore.resolvers.SponsorBlockSegment
import de.faserf.mediacore.resolvers.WaterfallStreamResolver
import de.faserf.mediacore.sync.LyricsLine
import de.faserf.mediacore.sync.MediaHubLyrics
import de.faserf.mediacore.sync.MediaHubTrack
import de.faserf.mediacore.sync.MusicSourceProvider
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.MusicProviderFilter
import de.faserf.mediahub.controller.MusicQueueOperations
import de.faserf.mediahub.controller.providerBadgeLabel
import de.faserf.mediahub.controller.toKbpsOrDefault
import de.faserf.mediahub.controller.toPlaybackTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicMultiProviderRoutingTest {
    @Test fun allSixProviderFilterPillsMatchExpectedSources() {
        assertTrue(MusicProviderFilter.ALL.matchesSource("spotify"))
        assertTrue(MusicProviderFilter.ALL.matchesSource("youtube_music"))
        assertTrue(MusicProviderFilter.ALL.matchesSource("soundcloud"))
        assertTrue(MusicProviderFilter.ALL.matchesSource("jellyfin"))
        assertTrue(MusicProviderFilter.ALL.matchesSource("emby"))
        assertTrue(MusicProviderFilter.ALL.matchesSource("radio"))

        assertTrue(MusicProviderFilter.SPOTIFY.matchesSource("spotify"))
        assertFalse(MusicProviderFilter.SPOTIFY.matchesSource("youtube_music"))

        assertTrue(MusicProviderFilter.YOUTUBE_MUSIC.matchesSource("ytmusic"))
        assertTrue(MusicProviderFilter.YOUTUBE_MUSIC.matchesSource("youtube_music"))
        assertFalse(MusicProviderFilter.YOUTUBE_MUSIC.matchesSource("spotify"))

        assertTrue(MusicProviderFilter.JELLYFIN_EMBY.matchesSource("jellyfin"))
        assertTrue(MusicProviderFilter.JELLYFIN_EMBY.matchesSource("emby"))
        assertFalse(MusicProviderFilter.JELLYFIN_EMBY.matchesSource("radio"))

        assertTrue(MusicProviderFilter.SOUNDCLOUD.matchesSource("soundcloud"))
        assertTrue(MusicProviderFilter.RADIO.matchesSource("icecast"))
    }

    @Test fun convertsMediaHubTrackAndBitratePresetsCorrectly() {
        val hubTrack = MediaHubTrack(
            id = "yt-1234567890",
            title = "Midnight City",
            artist = "M83",
            album = "Hurry Up",
            durationMs = 243_000L,
            provider = MusicSourceProvider.YOUTUBE_MUSIC,
            streamHintUrl = "https://example.org/stream/yt-1234567890",
        )
        val track = hubTrack.toPlaybackTrack()
        assertEquals("youtube_music", track.source)
        assertEquals("YT MUSIC", providerBadgeLabel(track.source))
        assertEquals(320, MusicBitratePreset.ORIGINAL.toKbpsOrDefault(320))
        assertEquals(192, MusicBitratePreset.KBPS_192.toKbpsOrDefault(320))
        assertEquals(128, MusicBitratePreset.KBPS_128.toKbpsOrDefault(320))
    }

    @Test fun queueOperationsSupportPlayNextAddRemoveAndMove() {
        val a = PlaybackTrack(id = "a", title = "A", source = "spotify")
        val b = PlaybackTrack(id = "b", title = "B", source = "youtube_music")
        val c = PlaybackTrack(id = "c", title = "C", source = "soundcloud")
        val d = PlaybackTrack(id = "d", title = "D", source = "jellyfin")

        val base = listOf(a, b, c)
        assertEquals(listOf("a", "d", "b", "c"), MusicQueueOperations.playNext(base, "a", d).map { it.id })
        assertEquals(listOf("a", "b", "c", "d"), MusicQueueOperations.addToQueue(base, d).map { it.id })
        assertEquals(listOf("a", "b", "c"), MusicQueueOperations.addToQueue(base, b).map { it.id })
        assertEquals(listOf("a", "c"), MusicQueueOperations.removeAt(base, 1).map { it.id })
        assertEquals(listOf("b", "c", "a"), MusicQueueOperations.move(base, 0, 2).map { it.id })
    }

    @Test fun convertsSyncedLyricsWithOffsetAndEvaluatesSponsorBlockSkip() {
        val lyrics = MediaHubLyrics(
            trackId = "t1",
            isSynced = true,
            offsetMs = 500,
            lines = listOf(
                LyricsLine(startMs = 1_000L, endMs = 3_000L, text = "Line 1"),
                LyricsLine(startMs = 3_500L, endMs = 6_000L, text = "Line 2"),
            ),
        )
        val mapped = MusicQueueOperations.toDesignSystemLyrics(lyrics)
        assertEquals(2, mapped.size)
        assertEquals(1_500L, mapped[0].startMs)
        assertEquals(3_500L, mapped[0].endMs)

        val segs = listOf(SponsorBlockSegment("intro", startMs = 0L, endMs = 12_000L))
        assertEquals(12_000L, WaterfallStreamResolver.findSkipTargetMs(5_000L, segs))
        assertNull(WaterfallStreamResolver.findSkipTargetMs(15_000L, segs))
    }
}
