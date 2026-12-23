package de.faserf.mediahub.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaLaunchRouterTest {
    @Test fun plezyHasHighestPriorityWhenInstalled() {
        assertEquals(
            MediaPlaybackTarget.PLEZY,
            resolvePreferredMediaTarget(
                isLive = false,
                plezyInstalled = true,
                jellyfinInstalled = true,
                hasStreamUrl = true,
                hasNativeController = true,
            ),
        )
    }

    @Test fun fallsBackToJellyfinWhenPlezyMissing() {
        assertEquals(
            MediaPlaybackTarget.JELLYFIN_APP,
            resolvePreferredMediaTarget(
                isLive = false,
                plezyInstalled = false,
                jellyfinInstalled = true,
                hasStreamUrl = true,
                hasNativeController = true,
            ),
        )
    }

    @Test fun fallsBackToNativeMedia3WhenNoExternalClientInstalled() {
        assertEquals(
            MediaPlaybackTarget.NATIVE_MEDIA3,
            resolvePreferredMediaTarget(
                isLive = false,
                plezyInstalled = false,
                jellyfinInstalled = false,
                hasStreamUrl = true,
                hasNativeController = true,
            ),
        )
    }

    @Test fun liveTvPrefersNativeMedia3WhenStreamPresent() {
        assertEquals(
            MediaPlaybackTarget.NATIVE_MEDIA3,
            resolvePreferredMediaTarget(
                isLive = true,
                plezyInstalled = true,
                jellyfinInstalled = true,
                hasStreamUrl = true,
                hasNativeController = false,
            ),
        )
    }

    @Test fun explicitNativeModeOverridesExternalClients() {
        assertEquals(
            MediaPlaybackTarget.NATIVE_MEDIA3,
            resolvePreferredMediaTarget(
                isLive = false,
                plezyInstalled = true,
                jellyfinInstalled = true,
                hasStreamUrl = true,
                hasNativeController = true,
                videoPlayerMode = "native_media3",
            ),
        )
    }
}
