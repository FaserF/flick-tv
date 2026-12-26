// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.designsystem.media.NowPlayingSource
import de.faserf.designsystem.media.resolveNowPlayingEnvelope
import de.faserf.hamqtt.SystemMediaState
import de.faserf.mediahub.controller.NativePlayerUiState
import de.faserf.videohub.VideoHubItem
import de.faserf.videohub.VideoHubNowPlaying
import de.faserf.videohub.VideoHubUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NowPlayingEnvelopeTest {
    @Test
    fun `resolve prefers actively playing cinema over video, music, and system media`() {
        val cinema = NowPlayingEnvelope(NowPlayingSource.CINEMA, "Dune", isPlaying = true)
        val video = NowPlayingEnvelope(NowPlayingSource.VIDEO, "Clip", isPlaying = true)
        val music = NowPlayingEnvelope(NowPlayingSource.MUSIC, "Song", isPlaying = true)
        val system = NowPlayingEnvelope(NowPlayingSource.SYSTEM_MEDIA, "Podcast", isPlaying = true)

        assertEquals(cinema, resolveNowPlayingEnvelope(music, video, cinema, system))
        assertEquals(video, resolveNowPlayingEnvelope(music, video, null, system))
        assertEquals(music, resolveNowPlayingEnvelope(music, null, null, system))
    }

    @Test
    fun `video envelope uses real playing state instead of hardcoded true`() {
        val pausedVideoUi = VideoHubUiState(
            activePlayingItem = VideoHubItem(id = "v1", videoId = "abc", title = "Demo Video", channelName = "Tech"),
            nowPlayingSnapshot = VideoHubNowPlaying(title = "Demo Video", isPlaying = false, positionMs = 10_000L, durationMs = 60_000L),
            isPlayerMinimized = true,
        )
        val env = buildUnifiedNowPlayingEnvelope(
            musicUi = NativePlayerUiState(),
            videoUi = pausedVideoUi,
            cinema = CinemaPlaybackSnapshot(active = false),
            systemMedia = SystemMediaState(),
        )
        assertEquals(NowPlayingSource.VIDEO, env.source)
        assertEquals("Demo Video", env.title)
        assertFalse(env.isPlaying)
        assertEquals(10_000L, env.positionMs)
        assertEquals(60_000L, env.durationMs)
    }

    @Test
    fun `cinema IPC snapshot overrides paused music when actively playing`() {
        val env = buildUnifiedNowPlayingEnvelope(
            musicUi = NativePlayerUiState(),
            videoUi = VideoHubUiState(),
            cinema = CinemaPlaybackSnapshot(
                active = true,
                mediaId = "movie_42",
                title = "Interstellar",
                subtitle = "2014",
                isPlaying = true,
                positionMs = 5_000L,
                durationMs = 10_000L,
            ),
            systemMedia = SystemMediaState(),
        )
        assertEquals(NowPlayingSource.CINEMA, env.source)
        assertTrue(env.isPlaying)
        assertEquals("Interstellar", env.title)
        assertEquals(0.5f, env.progressFraction, 0.001f)
    }

    @Test
    fun `returns empty envelope when no source is active`() {
        val env = buildUnifiedNowPlayingEnvelope(
            musicUi = NativePlayerUiState(),
            videoUi = VideoHubUiState(),
            cinema = CinemaPlaybackSnapshot(),
            systemMedia = SystemMediaState(),
        )
        assertFalse(env.isActive)
        assertEquals(NowPlayingSource.NONE, env.source)
    }
}
