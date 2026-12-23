package de.faserf.mediahub.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MediaLaunchRouterTest {
    @Test fun audioTracksAlwaysRouteToNativeMusic() {
        assertEquals(
            MediaPlaybackTarget.NATIVE_MUSIC,
            resolvePreferredMediaTarget(
                isLive = false,
                hasStreamUrl = true,
                hasNativeController = true,
                isAudioTrack = true,
            ),
        )
    }

    @Test fun castPreferenceRoutesToCentralizedCastReceiver() {
        assertEquals(
            MediaPlaybackTarget.CAST_RECEIVER,
            resolvePreferredMediaTarget(
                isLive = false,
                hasStreamUrl = true,
                hasNativeController = true,
                isAudioTrack = true,
                preferCast = true,
            ),
        )
    }

    @Test fun streamPlaybackRoutesToNativeMedia3() {
        assertEquals(
            MediaPlaybackTarget.NATIVE_MEDIA3,
            resolvePreferredMediaTarget(
                isLive = false,
                hasStreamUrl = true,
                hasNativeController = true,
            ),
        )
    }

    @Test fun liveTvRoutesToNativeMedia3WhenStreamPresent() {
        assertEquals(
            MediaPlaybackTarget.NATIVE_MEDIA3,
            resolvePreferredMediaTarget(
                isLive = true,
                hasStreamUrl = true,
                hasNativeController = false,
            ),
        )
    }

    @Test fun missingStreamFallsBackToNativeCinemaWithoutExternalClient() {
        assertEquals(
            MediaPlaybackTarget.NATIVE_CINEMA,
            resolvePreferredMediaTarget(
                isLive = false,
                hasStreamUrl = false,
                hasNativeController = false,
            ),
        )
    }

    @Test fun explicitNativeModeOverridesAuto() {
        assertEquals(
            MediaPlaybackTarget.NATIVE_MUSIC,
            resolvePreferredMediaTarget(
                isLive = false,
                hasStreamUrl = true,
                hasNativeController = true,
                videoPlayerMode = "native_music",
            ),
        )
        assertFalse(MediaPlaybackTarget.entries.any { it.name.contains("EXTERNAL") || it.name.contains("SPOTIFY") })
    }
}
