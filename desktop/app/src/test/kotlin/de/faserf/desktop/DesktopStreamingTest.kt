// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.desktop.ui.openDesktopStreamingUri
import de.faserf.desktop.ui.resolveDesktopServiceUri
import de.faserf.desktop.ui.resolveDesktopTitleUri
import de.faserf.streaming.StreamingService
import de.faserf.streaming.StreamingTitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class DesktopStreamingTest {

    @Test
    fun `resolves HTTPS web URIs for titles and service homepages`() {
        val netflix = StreamingTitle(
            id = "n1",
            title = "Dark",
            service = StreamingService.NETFLIX,
            deepLinkUri = "nflx://www.netflix.com/title/80100172",
            webUrl = "https://www.netflix.com/title/80100172",
        )
        assertEquals("https://www.netflix.com/title/80100172", resolveDesktopTitleUri(netflix))
        assertEquals("https://www.disneyplus.com/home", resolveDesktopServiceUri(StreamingService.DISNEY_PLUS))
        assertEquals("https://www.primevideo.com/", resolveDesktopServiceUri(StreamingService.PRIME_VIDEO))

        val schemeOnly = StreamingTitle(
            id = "d1",
            title = "Andor",
            service = StreamingService.DISNEY_PLUS,
            deepLinkUri = "disneyplus://www.disneyplus.com/video/123",
        )
        assertTrue(resolveDesktopTitleUri(schemeOnly).startsWith("https://www.disneyplus.com/search?q="))
    }

    @Test
    fun `openDesktopStreamingUri validates scheme and handles browse errors safely`() {
        var opened: URI? = null
        val ok = openDesktopStreamingUri(
            rawUri = "https://www.netflix.com/browse",
            browse = { opened = it },
            desktopSupported = { true },
        )
        assertTrue(ok)
        assertEquals("https://www.netflix.com/browse", opened.toString())

        assertFalse(
            openDesktopStreamingUri(
                rawUri = "nflx://unsafe-custom-scheme",
                browse = { error("should not be called") },
                desktopSupported = { true },
            ),
        )
        assertFalse(
            openDesktopStreamingUri(
                rawUri = "https://www.primevideo.com/",
                browse = { throw IllegalStateException("headless") },
                desktopSupported = { true },
            ),
        )
        assertFalse(
            openDesktopStreamingUri(
                rawUri = "https://www.disneyplus.com/",
                browse = { error("should not be called") },
                desktopSupported = { false },
            ),
        )
    }
}
