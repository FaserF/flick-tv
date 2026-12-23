package de.faserf.cinema.engine

import android.media.AudioFormat
import de.faserf.cinema.engine.mpv.MpvIecShape
import de.faserf.cinema.engine.mpv.mpvSpdifCodecs
import de.faserf.cinema.engine.mpv.routePassthroughEncodings
import de.faserf.cinema.engine.mpv.sinkAdvertisesDts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpdifCodecMappingTest {
    @Test
    fun dtsHdSupersedesPlainDts() {
        val codecs = mpvSpdifCodecs(
            supportsEncoding = { true },
            supportsShape = { true },
            supportsRawTrack = { true },
        )
        assertEquals("ac3,eac3,truehd,dts-hd", codecs)
    }

    @Test
    fun rawFirstCodecsWorkWithoutIecCarrier() {
        val codecs = mpvSpdifCodecs(
            supportsEncoding = { enc -> enc in setOf(AudioFormat.ENCODING_AC3, AudioFormat.ENCODING_E_AC3, AudioFormat.ENCODING_DTS) },
            supportsShape = { false },
            supportsRawTrack = { true },
        )
        assertEquals("ac3,eac3,dts", codecs)
    }

    @Test
    fun carrierFirstTrueHdWorksWithoutRawTrack() {
        val codecs = mpvSpdifCodecs(
            supportsEncoding = { enc -> enc == AudioFormat.ENCODING_DOLBY_TRUEHD },
            supportsShape = { shape -> shape == MpvIecShape.SURROUND_192K },
            supportsRawTrack = { false },
        )
        assertEquals("truehd", codecs)
    }

    @Test
    fun sinkVetoDropsDtsWhenHdmiSinkOnlyListsDolby() {
        val onlyDolby = listOf(intArrayOf(AudioFormat.ENCODING_PCM_16BIT, AudioFormat.ENCODING_AC3, AudioFormat.ENCODING_E_AC3))
        assertFalse(sinkAdvertisesDts(onlyDolby))
        assertTrue(sinkAdvertisesDts(emptyList()))
        assertTrue(sinkAdvertisesDts(listOf(intArrayOf(AudioFormat.ENCODING_PCM_16BIT, AudioFormat.ENCODING_IEC61937))))
    }

    @Test
    fun bluetoothRouteSuppressesPassthroughOnNonApi33Tv() {
        val result = routePassthroughEncodings(
            sdkInt = 30,
            tvOrAutomotive = false,
            manufacturerSetsExternalSurround = false,
            directProfileEncodings = { setOf(AudioFormat.ENCODING_AC3) },
            bluetoothRoute = { true },
            directPlaybackSupported = { true },
            externalSurroundForced = { false },
            externalSurroundEnabled = { true },
            hdmiPlugEncodings = { intArrayOf(AudioFormat.ENCODING_AC3) },
        )
        assertTrue(result.isEmpty())
    }
}
