// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.desktop.state.DesktopSponsorBlockDefaults
import de.faserf.desktop.state.DesktopSponsorSegment
import de.faserf.desktop.state.DesktopVideoItem
import de.faserf.desktop.state.DesktopVideoSettings
import de.faserf.desktop.state.evaluateSponsorAction
import de.faserf.desktop.state.filterVideos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopVideoModelsTest {
    @Test
    fun `sponsorblock defaults cover all 9 categories with expected actions`() {
        val policy = DesktopSponsorBlockDefaults.DEFAULT_POLICY
        assertEquals(9, policy.size)
        assertEquals("auto_skip", policy["sponsor"])
        assertEquals("auto_skip", policy["music_offtopic"])
        assertEquals("toast", policy["selfpromo"])
        assertEquals("toast", policy["interaction"])
        assertEquals("marker", policy["intro"])
        assertEquals("marker", policy["outro"])
        assertEquals("marker", policy["preview"])
        assertEquals("marker", policy["hook"])
        assertEquals("marker", policy["filler"])
    }

    @Test
    fun `evaluateSponsorAction returns matching action and respects off policy`() {
        val segments = listOf(
            DesktopSponsorSegment("sponsor", 10.0, 25.0),
            DesktopSponsorSegment("selfpromo", 40.0, 55.0),
            DesktopSponsorSegment("intro", 0.0, 6.0),
        )
        val sponsorHit = evaluateSponsorAction(segments, 12.5)
        assertNotNull(sponsorHit)
        assertEquals("auto_skip", sponsorHit?.action)
        assertEquals("sponsor", sponsorHit?.segment?.category)

        val promoHit = evaluateSponsorAction(segments, 42.0)
        assertEquals("toast", promoHit?.action)

        val introHit = evaluateSponsorAction(segments, 2.0)
        assertEquals("marker", introHit?.action)

        val disabledHit = evaluateSponsorAction(
            segments,
            12.5,
            DesktopSponsorBlockDefaults.DEFAULT_POLICY + ("sponsor" to "off"),
        )
        assertNull(disabledHit)
        assertNull(evaluateSponsorAction(segments, 24.8))
    }

    @Test
    fun `filterVideos filters shorts live blocked keywords and channels`() {
        val items = listOf(
            DesktopVideoItem("1", "v1", "Great Kotlin Talk", channelName = "JetBrains"),
            DesktopVideoItem("2", "v2", "Quick Tip", channelName = "CreatorA", isShort = true),
            DesktopVideoItem("3", "v3", "Live Coding", channelName = "CreatorB", isLive = true),
            DesktopVideoItem("4", "v4", "Clickbait PRANK", channelName = "CreatorC"),
            DesktopVideoItem("5", "v5", "Normal Video", channelName = "SpamChannel"),
        )
        val settings = DesktopVideoSettings(
            hideShorts = true,
            hideLive = true,
            blockedKeywords = listOf("prank"),
            blockedChannels = listOf("spamchannel"),
        )
        val filtered = filterVideos(items, settings)
        assertEquals(listOf("v1"), filtered.map { it.videoId })
    }

    @Test
    fun `DesktopVideoSettings JSON round-trip preserves all fields`() {
        val original = DesktopVideoSettings(
            sponsorPolicy = DesktopSponsorBlockDefaults.DEFAULT_POLICY + mapOf("intro" to "auto_skip", "filler" to "off"),
            deArrowEnabled = false,
            rydEnabled = false,
            hideShorts = true,
            hideLive = true,
            disableAutoRefresh = true,
            forceOriginalAudio = false,
            liquidGlassEnabled = false,
            syncAuthAcrossDevices = false,
            blockedKeywords = listOf("spoiler", "leak"),
            blockedChannels = listOf("NoiseTV"),
            preferredQuality = "2160p",
            preferredCodec = "av1",
            prefer4k = true,
            preferHdr = false,
            playbackSpeed = 1.5,
            preservePitch = false,
            incognito = true,
            statsForNerds = true,
        )
        val restored = DesktopVideoSettings.fromJson(original.toJson())
        assertEquals(original, restored)
        assertFalse(restored.deArrowEnabled)
        assertTrue(restored.incognito)
        assertEquals(1.5, restored.playbackSpeed, 0.001)
    }
}
