package de.faserf.cinema

import de.faserf.cinema.engine.mpv.DynamicRange
import de.faserf.cinema.engine.mpv.MpvPlayerEngine
import de.faserf.cinema.player.CinemaPlayerMediaLoader
import de.faserf.cinema.player.SidecarSubtitleFetcher
import de.faserf.cinema.player.TrickplayTileCrop
import de.faserf.cinemaproto.api.MediaStream
import de.faserf.cinemaproto.api.TrickplayManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaPlayerParityTest {
    @Test
    fun trickplayTileCropComputesExactSheetRowColAndApiKey() {
        val manifest = TrickplayManifest(
            itemId = "item-42",
            mediaSourceId = "src-1",
            width = 320,
            height = 180,
            tileWidth = 10,
            tileHeight = 10,
            thumbnailCount = 250,
            intervalMs = 10_000,
            bandwidth = null,
        )
        // 1_230_000 ms -> thumbIdx 123 -> sheet 1, indexInSheet 23 -> row 2, col 3
        val crop = TrickplayTileCrop.compute(
            baseUrl = "https://media.example.org",
            manifest = manifest,
            positionMs = 1_230_000L,
            apiKey = "tok123",
        )
        assertEquals(1, crop.sheetIndex)
        assertEquals(2, crop.row)
        assertEquals(3, crop.col)
        assertTrue(crop.tileUrl.contains("/Trickplay/320/1.jpg"))
        assertTrue(crop.tileUrl.contains("api_key=tok123"))
    }

    @Test
    fun detectsHdr10HlgAndDolbyVisionStreams() {
        val hdr10 = MediaStream(index = 0, type = "Video", videoRange = "HDR", videoRangeType = "HDR10Plus")
        val hlg = MediaStream(index = 0, type = "Video", videoRange = "HDR", videoRangeType = "HLG")
        val dovi = MediaStream(index = 0, type = "Video", videoRange = "HDR", videoRangeType = "DOVIWithHDR10", dvProfile = 8)
        val sdr = MediaStream(index = 0, type = "Video", videoRange = "SDR", videoRangeType = "SDR")

        assertEquals(DynamicRange.HDR10, CinemaPlayerMediaLoader.detectDynamicRange(hdr10, false, false))
        assertEquals(DynamicRange.HLG, CinemaPlayerMediaLoader.detectDynamicRange(hlg, false, false))
        assertEquals(DynamicRange.DOLBY_VISION, CinemaPlayerMediaLoader.detectDynamicRange(dovi, false, false))
        assertEquals(DynamicRange.SDR, CinemaPlayerMediaLoader.detectDynamicRange(sdr, false, false))
    }

    @Test
    fun extractsSubtitleExtensionsAndComposesCoexistingAudioFilters() {
        assertEquals(".ass", SidecarSubtitleFetcher.extractExtension("https://srv/sub/1.ass?api_key=abc"))
        assertEquals(".srt", SidecarSubtitleFetcher.extractExtension("https://srv/sub/track.srt#frag"))
        assertEquals("", SidecarSubtitleFetcher.extractExtension("https://srv/sub/stream"))

        val combined = MpvPlayerEngine.buildAudioFilterGraph(normalization = true, centerChannelBoostDb = 6.0)
        assertTrue(combined.startsWith("lavfi=["))
        assertTrue(combined.contains("pan=stereo|"))
        assertTrue(combined.contains("dynaudnorm=f=150:g=15"))
        assertEquals("", MpvPlayerEngine.buildAudioFilterGraph(normalization = false, centerChannelBoostDb = 0.0))
    }
}
