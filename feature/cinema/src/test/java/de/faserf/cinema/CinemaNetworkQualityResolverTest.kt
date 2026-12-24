package de.faserf.cinema

import de.faserf.cinema.player.CinemaNetworkQualityResolver
import de.faserf.cinemaproto.api.MediaSource
import de.faserf.cinemaproto.api.PlaybackResolution
import de.faserf.cinemaproto.api.StreamQualityPreset
import de.faserf.cinemaproto.settings.CinemaSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaNetworkQualityResolverTest {
    private val settings = CinemaSettings(
        defaultQualityPreset = StreamQualityPreset.ORIGINAL,
        cellularQualityPreset = StreamQualityPreset.Q_480P_1_5M,
        remoteQualityPreset = StreamQualityPreset.Q_720P_4M,
        preferDirectPlay = true,
    )

    @Test
    fun selectsCellularQualityWhenMetered() {
        assertEquals(
            StreamQualityPreset.Q_480P_1_5M,
            CinemaNetworkQualityResolver.resolveStreamQuality(settings, isMeteredOrCellular = true, isRemoteNetwork = false),
        )
        assertEquals(
            StreamQualityPreset.Q_480P_1_5M,
            CinemaNetworkQualityResolver.resolveStreamQuality(settings, isMeteredOrCellular = true, isRemoteNetwork = true),
        )
    }

    @Test
    fun selectsRemoteQualityWhenUnmeteredAndRemote() {
        assertEquals(
            StreamQualityPreset.Q_720P_4M,
            CinemaNetworkQualityResolver.resolveStreamQuality(settings, isMeteredOrCellular = false, isRemoteNetwork = true),
        )
    }

    @Test
    fun selectsDefaultQualityOnUnmeteredLan() {
        assertEquals(
            StreamQualityPreset.ORIGINAL,
            CinemaNetworkQualityResolver.resolveStreamQuality(settings, isMeteredOrCellular = false, isRemoteNetwork = false),
        )
    }

    @Test
    fun detectsLanAndPrivateUrls() {
        assertTrue(CinemaNetworkQualityResolver.isLanServerUrl("http://192.168.1.20:8096"))
        assertTrue(CinemaNetworkQualityResolver.isLanServerUrl("http://10.0.0.5:8096"))
        assertTrue(CinemaNetworkQualityResolver.isLanServerUrl("http://172.16.4.2:8096"))
        assertTrue(CinemaNetworkQualityResolver.isLanServerUrl("http://100.64.10.5:8096"))
        assertTrue(CinemaNetworkQualityResolver.isLanServerUrl("http://nas.local:8096"))
        assertTrue(CinemaNetworkQualityResolver.isLanServerUrl("http://localhost:8096"))
        assertFalse(CinemaNetworkQualityResolver.isLanServerUrl("https://jellyfin.example.org"))
        assertFalse(CinemaNetworkQualityResolver.isLanServerUrl("https://8.8.8.8:8096"))
    }

    @Test
    fun honorsPreferDirectPlayFlag() {
        val directRes = PlaybackResolution(
            itemId = "item1",
            mediaSourceId = "src1",
            playSessionId = "ps1",
            streamUrl = "https://example.org/Videos/item1/stream.mkv",
            isDirectPlay = true,
            isHlsTranscode = false,
            container = "mkv",
            mediaSource = MediaSource(id = "src1", name = "Main", container = "mkv", supportsDirectPlay = true, supportsTranscoding = true),
        )
        assertFalse(CinemaNetworkQualityResolver.shouldForceHlsTranscode(settings.copy(preferDirectPlay = true), directRes))
        assertTrue(CinemaNetworkQualityResolver.shouldForceHlsTranscode(settings.copy(preferDirectPlay = false), directRes))
        assertFalse(
            CinemaNetworkQualityResolver.shouldForceHlsTranscode(
                settings.copy(preferDirectPlay = false),
                directRes.copy(isDirectPlay = false, isHlsTranscode = true),
            ),
        )
    }
}
