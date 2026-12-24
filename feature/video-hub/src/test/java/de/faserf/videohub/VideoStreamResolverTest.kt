package de.faserf.videohub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoStreamResolverTest {
    @Test fun extractsVideoIdsFromSupportedYouTubeFormats() {
        assertEquals("dQw4w9WgXcQ", VideoStreamResolver.extractVideoId("dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", VideoStreamResolver.extractVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=12s"))
        assertEquals("dQw4w9WgXcQ", VideoStreamResolver.extractVideoId("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", VideoStreamResolver.extractVideoId("https://www.youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", VideoStreamResolver.extractVideoId("https://www.youtube.com/embed/dQw4w9WgXcQ"))
        assertNull(VideoStreamResolver.extractVideoId("not-a-valid-id"))
    }

    @Test fun computesSponsorBlockSkipTargetWithinActiveSegment() {
        val segs = listOf(
            VideoSponsorSegment(category = "sponsor", startMs = 10_000L, endMs = 25_000L),
            VideoSponsorSegment(category = "outro", startMs = 90_000L, endMs = 100_000L),
        )
        assertNull(VideoStreamResolver.findSkipTargetMs(5_000L, segs))
        assertEquals(25_000L, VideoStreamResolver.findSkipTargetMs(15_000L, segs))
        assertNull(VideoStreamResolver.findSkipTargetMs(25_000L, segs))
        assertEquals(100_000L, VideoStreamResolver.findSkipTargetMs(95_000L, segs))
    }
}
