// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub

import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.MediaLookMode
import de.faserf.mediahub.controller.PerDeviceAudioProfileStore
import de.faserf.mediahub.controller.PrefetchTier
import de.faserf.mediahub.controller.SpectralReport
import de.faserf.mediahub.controller.SpectralVerdict
import de.faserf.mediahub.controller.StandbyDeckPreloader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicEngineProTest {
    private fun track(id: String, url: String) = PlaybackTrack(
        id = id,
        title = "Track $id",
        artist = "Artist",
        uri = url,
    )

    @Test
    fun plansFourTierPrefetchQueueInPriorityOrder() {
        val q = (0..5).map { track("$it", "https://example.invalid/$it.flac") }
        val shelves = listOf(track("s1", "https://example.invalid/s1.flac"), track("2", "https://example.invalid/2.flac"))
        val plan = StandbyDeckPreloader.planPrefetchQueue(q, currentIndex = 0, shelfTracks = shelves)
        assertEquals("1", plan.first().trackId)
        assertEquals(PrefetchTier.NEXT_QUEUE, plan.first().tier)
        assertEquals(listOf("2", "3", "4"), plan.filter { it.tier == PrefetchTier.UPCOMING_QUEUE }.map { it.trackId })
        assertEquals(listOf("s1"), plan.filter { it.tier == PrefetchTier.VISIBLE_SHELF }.map { it.trackId })
    }

    @Test
    fun formatsSpectralVerificationBadges() {
        assertEquals(
            "Hi-Res Verified · 28 kHz",
            PerDeviceAudioProfileStore.formatSpectralBadge(SpectralReport(28_000, SpectralVerdict.HIGH_RES_VERIFIED), "FLAC 24-bit"),
        )
        assertEquals(
            "Upsampled Warning · 16 kHz",
            PerDeviceAudioProfileStore.formatSpectralBadge(SpectralReport(16_000, SpectralVerdict.UPSAMPLED_LOSSY_WARNING), "FLAC"),
        )
        assertTrue(
            PerDeviceAudioProfileStore.formatSpectralBadge(SpectralReport(0, SpectralVerdict.UNKNOWN), "FLAC 16-bit")
                .startsWith("16-bit Lossless"),
        )
    }

    @Test
    fun enforcesImmersiveOnlyLookMode() {
        assertEquals(
            listOf(
                MediaLookMode.LIQUID_GLASS,
                MediaLookMode.IMMERSIVE_MESH,
                MediaLookMode.OLED_BLACKOUT,
                MediaLookMode.CLASSIC_EXPRESSIVE,
            ),
            MediaLookMode.entries,
        )
    }
}
