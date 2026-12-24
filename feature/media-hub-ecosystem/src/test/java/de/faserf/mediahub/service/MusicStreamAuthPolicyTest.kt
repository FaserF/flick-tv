// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusicStreamAuthPolicyTest {
    @Test
    fun attachesMediaHubTokenOnlyToMatchingOrigin() {
        val same = MusicStreamAuthPolicy.resolveHeadersForRequest(
            requestUrl = "https://hub.example.org:8443/api/v1/stream/123",
            mediaHubUrl = "https://hub.example.org:8443",
            mediaHubToken = "hub-tok",
            jellyfinUrl = "https://jf.example.org",
            jellyfinToken = "jf-tok",
        )
        assertEquals("Bearer hub-tok", same["Authorization"])
        assertNull(same["X-Emby-Token"])

        val externalCdn = MusicStreamAuthPolicy.resolveHeadersForRequest(
            requestUrl = "https://audio-cdn.example.net/stream.flac",
            mediaHubUrl = "https://hub.example.org:8443",
            mediaHubToken = "hub-tok",
            jellyfinUrl = "https://jf.example.org",
            jellyfinToken = "jf-tok",
        )
        assertNull(externalCdn["Authorization"])
        assertNull(externalCdn["X-Emby-Token"])
    }

    @Test
    fun attachesJellyfinTokenOnlyToJellyfinOrigin() {
        val jf = MusicStreamAuthPolicy.resolveHeadersForRequest(
            requestUrl = "https://jf.example.org/Audio/abc/universal",
            mediaHubUrl = "https://hub.example.org",
            mediaHubToken = "hub-tok",
            jellyfinUrl = "https://jf.example.org",
            jellyfinToken = "jf-tok",
        )
        assertNull(jf["Authorization"])
        assertEquals("jf-tok", jf["X-Emby-Token"])
    }
}
