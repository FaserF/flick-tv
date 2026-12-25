// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub

import de.faserf.mediacore.engine.KaraokeMode
import de.faserf.mediacore.engine.OnnxAudioSeparationCapability
import de.faserf.mediacore.engine.StemMixLevels
import de.faserf.mediacore.lyrics.AdvancedLyricsCodec
import de.faserf.mediacore.lyrics.LrcCodec
import de.faserf.mediacore.queue.ContentFilterEngine
import de.faserf.mediacore.queue.QueueHistoryStore
import de.faserf.mediacore.queue.SavedQueueSnapshot
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediacore.transfer.M3uCodec
import de.faserf.mediacore.transfer.M3uTrack
import de.faserf.mediahub.controller.MediaHandoffBridge
import de.faserf.mediahub.controller.MediaHubDspEngine
import de.faserf.mediahub.controller.OnnxAudioSeparationProvider
import de.faserf.mediahub.controller.buildEqPreset
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave5CompanionMusicTest {
    @After
    fun tearDown() {
        OnnxAudioSeparationProvider.resetToNoOp()
        MediaHandoffBridge.offsetStore.clear()
    }

    @Test
    fun customTenBandEqRoundTripsThroughJsonCodec() {
        val gains = doubleArrayOf(5.0, 3.5, 1.0, -1.5, -3.0, 0.0, 2.5, 4.0, 3.0, 1.5)
        val preset = buildEqPreset("Custom", gains, preampDb = -2.0)
        val json = MediaHubDspEngine.encodeEqGainsJson(preset)
        val decoded = MediaHubDspEngine.resolveEqPreset(
            presetName = "Custom",
            gainsJson = json,
            preampDb = -2.0,
        )
        assertEquals("Custom", decoded.name)
        assertEquals(-2.0, decoded.preampDb, 0.01)
        assertEquals(10, decoded.bands.size)
        assertEquals(5.0, decoded.bands[0].gainDb, 0.01)
        assertEquals(-3.0, decoded.bands[4].gainDb, 0.01)
    }

    @Test
    fun exposesAll24DspScenesAndAutoEqProfiles() {
        assertEquals(24, MediaHubDspEngine.DSP_SCENES.size)
        assertTrue(MediaHubDspEngine.AUTO_EQ_PROFILES.isNotEmpty())
        val club = MediaHubDspEngine.resolveEqPreset("", "", dspSceneId = "club")
        assertEquals("Club", club.name)
        val autoEq = MediaHubDspEngine.resolveEqPreset("", "", autoEqId = "sony_wh1000xm5")
        assertTrue(autoEq.name.contains("WH-1000XM5"))
    }

    @Test
    fun karaokeRouterFallsBackToMidSideWhenNoOnnx() {
        OnnxAudioSeparationProvider.resetToNoOp()
        assertFalse(OnnxAudioSeparationProvider.current().isAvailable)
        assertEquals(
            KaraokeMode.MID_SIDE_DSP,
            OnnxAudioSeparationProvider.resolveMode(KaraokeMode.ONNX_STUDIO_FULL_FLEET),
        )
        val stereo = floatArrayOf(0.8f, 0.8f, 0.6f, 0.6f)
        MediaHubDspEngine.applyVocalSuppressionIfNeeded(stereo, KaraokeMode.ONNX_STUDIO_FULL_FLEET, strength = 1.0f)
        assertEquals(0f, stereo[0], 0.001f)
        assertEquals(0f, stereo[1], 0.001f)
    }

    @Test
    fun karaokeRouterSelectsOnnxWhenFullFleetCapabilityAvailable() {
        OnnxAudioSeparationProvider.install(object : OnnxAudioSeparationCapability {
            override val isAvailable: Boolean = true
            override val modelVersion: String = "test-v1"
            override fun supportedModes(): Set<KaraokeMode> = setOf(KaraokeMode.OFF, KaraokeMode.MID_SIDE_DSP, KaraokeMode.ONNX_STUDIO_FULL_FLEET)
            override fun separateInterleavedStereo(pcm: FloatArray, sampleRateHz: Int, mix: StemMixLevels): FloatArray = pcm
        })
        assertEquals(
            KaraokeMode.ONNX_STUDIO_FULL_FLEET,
            OnnxAudioSeparationProvider.resolveMode(KaraokeMode.ONNX_STUDIO_FULL_FLEET),
        )
    }

    @Test
    fun watchVideoPayloadAppliesAlignedOffset() {
        val track = PlaybackTrack(id = "dQw4w9WgXcQ", uri = "https://music.youtube.com/watch?v=dQw4w9WgXcQ", title = "Song", artist = "Artist", source = "youtube_music")
        MediaHandoffBridge.recordAlignedOffset(track.id, track.id, 12_000L)
        val payload = MediaHandoffBridge.buildWatchVideoPayload(track, positionMs = 5_000L)
        assertEquals(17_000L, payload.targetPositionForVideo())
    }

    @Test
    fun m3uCodecAndQueueHistoryAndContentFilterWork() {
        val m3u = M3uCodec.export(listOf(M3uTrack("Title A", "Artist A", 180, "https://example.invalid/a.flac")))
        val parsed = M3uCodec.parse(m3u)
        assertEquals(1, parsed.size)
        assertEquals("Title A", parsed[0].title)
        assertEquals("Artist A", parsed[0].artist)

        val history = QueueHistoryStore()
        assertTrue(history.recordReplacedQueue(SavedQueueSnapshot("q1", "Mix", listOf("1", "2"), 100L)))
        assertEquals(1, history.listSaved().size)

        val filter = ContentFilterEngine(pureMusicMode = true)
        assertTrue(filter.shouldBlock("Track (Official Music Video)"))
        assertFalse(filter.shouldBlock("Track (Studio Album Version)"))
    }

    @Test
    fun lyricsCodecsParseLrcAndRubyTokens() {
        val lrc = LrcCodec.parseLrc("[00:05.00]Hello world\n[00:10.00]Second line")
        assertEquals(2, lrc.size)
        assertEquals(5_000L, lrc[0].startMs)

        val (clean, tokens) = AdvancedLyricsCodec.extractRubyTokens("漢字《かんじ》")
        assertEquals("漢字", clean)
        assertEquals(1, tokens.size)
        assertEquals("かんじ", tokens[0].reading)
    }
}
