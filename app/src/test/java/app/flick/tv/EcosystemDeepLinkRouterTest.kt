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

    @Test
    fun parsesUpdatesDeepLinkQueryParams() {
        app.flick.tv.updates.UpdatesDeepLinkState.set("fleet", "1")
        assertEquals(1, app.flick.tv.updates.UpdatesDeepLinkState.pendingTabIndex)
        assertEquals(true, app.flick.tv.updates.UpdatesDeepLinkState.pendingFocusChangelog)
        app.flick.tv.updates.UpdatesDeepLinkState.consume()
        assertEquals(0, app.flick.tv.updates.UpdatesDeepLinkState.pendingTabIndex)
        assertEquals(false, app.flick.tv.updates.UpdatesDeepLinkState.pendingFocusChangelog)
        app.flick.tv.updates.UpdatesDeepLinkState.set("sources", "0")
        assertEquals(2, app.flick.tv.updates.UpdatesDeepLinkState.pendingTabIndex)
        assertEquals(false, app.flick.tv.updates.UpdatesDeepLinkState.pendingFocusChangelog)
        app.flick.tv.updates.UpdatesDeepLinkState.consume()
    }
}
