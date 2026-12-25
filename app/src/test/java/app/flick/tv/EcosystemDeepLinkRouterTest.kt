// SPDX-License-Identifier: MIT
package app.flick.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EcosystemDeepLinkRouterTest {
    @Test
    fun resolvesPublicAndPrivateAppLinks() {
        assertEquals("video", EcosystemDeepLinkRouter.resolveHttpTarget("youtube.com", ""))
        assertEquals("video", EcosystemDeepLinkRouter.resolveHttpTarget("www.youtube.com", ""))
        assertEquals("video", EcosystemDeepLinkRouter.resolveHttpTarget("youtu.be", ""))
        assertEquals("music", EcosystemDeepLinkRouter.resolveHttpTarget("open.spotify.com", ""))
        assertEquals("music", EcosystemDeepLinkRouter.resolveHttpTarget("music.youtube.com", ""))
        assertEquals("messaging_hub", EcosystemDeepLinkRouter.resolveHttpTarget("t.me", ""))
        assertEquals("messaging_hub", EcosystemDeepLinkRouter.resolveHttpTarget("wa.me", ""))
        assertEquals("cinema", EcosystemDeepLinkRouter.resolveHttpTarget("www.imdb.com", ""))
        assertEquals("cinema", EcosystemDeepLinkRouter.resolveHttpTarget("themoviedb.org", ""))
        assertEquals("settings", EcosystemDeepLinkRouter.resolveHttpTarget("ha.example.com", "example.com"))
        assertEquals("hermes", EcosystemDeepLinkRouter.resolveHttpTarget("hermes.example.com", "example.com"))
        assertEquals("music", EcosystemDeepLinkRouter.resolveHttpTarget("media.example.com", "example.com"))
        assertNull(EcosystemDeepLinkRouter.resolveHttpTarget("unrelated.org", "example.com"))
    }
}
