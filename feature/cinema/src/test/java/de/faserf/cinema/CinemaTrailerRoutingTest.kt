package de.faserf.cinema

import de.faserf.cinema.state.CinemaTrailerRouter
import de.faserf.videobridge.InstalledVideoBackend
import de.faserf.videobridge.VideoBackendTier
import de.faserf.videobridge.VideoBridgeIntentBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaTrailerRoutingTest {
    @Test
    fun extractsVideoIdFromStandardShortAndRawFormats() {
        assertEquals("dQw4w9WgXcQ", CinemaTrailerRouter.extractVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", CinemaTrailerRouter.extractVideoId("https://youtu.be/dQw4w9WgXcQ?t=12"))
        assertEquals("dQw4w9WgXcQ", CinemaTrailerRouter.extractVideoId("dQw4w9WgXcQ"))
        assertNull(CinemaTrailerRouter.extractVideoId(""))
        assertNull(CinemaTrailerRouter.extractVideoId(null))
    }

    @Test
    fun buildsSmartTubeTrailerSpecWithFinishOnEnded() {
        val backend = InstalledVideoBackend(
            tier = VideoBackendTier.SMARTTUBE,
            packageName = "org.smarttube.stable",
            displayLabel = "SmartTube",
            searchAuthority = null,
            supportsFinishOnEnded = true,
            supportsChannelsRefresh = true,
            isTvVariant = true,
        )
        val spec = VideoBridgeIntentBuilder.buildVideoPlaySpec(
            backend = backend,
            urlOrId = "dQw4w9WgXcQ",
            finishOnEnded = true,
        )
        assertEquals("org.smarttube.stable", spec.packageName)
        assertTrue(spec.booleanExtras[VideoBridgeIntentBuilder.EXTRA_FINISH_ON_ENDED] == true)
    }
}
