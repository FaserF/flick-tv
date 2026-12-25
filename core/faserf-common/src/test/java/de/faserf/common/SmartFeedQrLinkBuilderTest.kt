// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartFeedQrLinkBuilderTest {
    private val cfg = FaserfRuntimeConfig(
        haUrl = "https://ha.example.test",
        haDashboardPath = "/lovelace/home",
        jellyfinUrl = "https://jf.example.test",
        seerrUrl = "https://seerr.example.test",
        mediaHubUrl = "https://hub.example.test",
        hermesHubUrl = "https://hermes.example.test",
    )

    @Test
    fun buildsDirectEntityMoreInfoUrlForHomeAssistant() {
        val url = SmartFeedQrLinkBuilder.haEntityDirectUrl(cfg, "binary_sensor.front_door")
        assertEquals("https://ha.example.test/lovelace/home?more-info-entity-id=binary_sensor.front_door", url)
    }

    @Test
    fun buildsDirectCalendarAndLightsUrls() {
        assertEquals("https://ha.example.test/calendar", SmartFeedQrLinkBuilder.haCalendarDirectUrl(cfg))
        assertEquals(
            "https://ha.example.test/lovelace/home?more-info-entity-id=light.living_room",
            SmartFeedQrLinkBuilder.haLightsDirectUrl(cfg, listOf("light.living_room", "light.desk")),
        )
        assertEquals(
            "https://ha.example.test/config/entities?domain=light",
            SmartFeedQrLinkBuilder.haLightsDirectUrl(cfg, emptyList()),
        )
    }

    @Test
    fun buildsDirectJellyfinItemOrSeerrTitleUrl() {
        val jfItem = SeerrWallpaperItem(
            id = "jf_abc123",
            title = "Inception",
            year = "2010",
            rating = "8.8",
            genres = emptyList(),
            overview = "",
            backdropUrl = "",
            recommendedFor = "User",
            mediaType = "movie",
            tmdbId = 27205,
            source = "jellyfin",
            jellyfinItemId = "abc123",
        )
        assertEquals(
            "https://jf.example.test/web/index.html#!/details?id=abc123",
            SmartFeedQrLinkBuilder.mediaPickDirectUrl(cfg, jfItem),
        )

        val seerrItem = jfItem.copy(source = "seerr", jellyfinItemId = "", mediaType = "tv", tmdbId = 1396)
        assertEquals(
            "https://seerr.example.test/tv/1396",
            SmartFeedQrLinkBuilder.mediaPickDirectUrl(cfg, seerrItem),
        )
    }

    @Test
    fun buildsDirectMediaHubAmbilightAndHermesUrls() {
        assertTrue(SmartFeedQrLinkBuilder.nowPlayingDirectUrl(cfg, "trk 1").startsWith("https://hub.example.test/music?track="))
        assertEquals("https://hub.example.test/cinema", SmartFeedQrLinkBuilder.mediaHubDirectUrl(cfg, "EVENING"))
        assertEquals("https://hub.example.test/music", SmartFeedQrLinkBuilder.mediaHubDirectUrl(cfg, "MORNING"))
        assertEquals("https://hub.example.test/ambilight", SmartFeedQrLinkBuilder.ambilightDirectUrl(cfg))
        assertEquals("https://hermes.example.test/chat", SmartFeedQrLinkBuilder.hermesDirectUrl(cfg))
    }
}
