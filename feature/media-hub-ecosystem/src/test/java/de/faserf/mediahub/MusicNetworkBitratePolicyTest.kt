package de.faserf.mediahub

import de.faserf.cinemaproto.api.MusicBitratePreset
import de.faserf.mediahub.controller.MusicNetworkBitratePolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicNetworkBitratePolicyTest {
    @Test
    fun choosesWifiPresetWhenUnmetered() {
        assertEquals(
            MusicBitratePreset.ORIGINAL,
            MusicNetworkBitratePolicy.selectPreset(
                wifiPreset = MusicBitratePreset.ORIGINAL,
                cellularPreset = MusicBitratePreset.KBPS_192,
                isMeteredOrCellular = false,
            ),
        )
    }

    @Test
    fun choosesCellularPresetWhenMetered() {
        assertEquals(
            MusicBitratePreset.KBPS_128,
            MusicNetworkBitratePolicy.selectPreset(
                wifiPreset = MusicBitratePreset.ORIGINAL,
                cellularPreset = MusicBitratePreset.KBPS_128,
                isMeteredOrCellular = true,
            ),
        )
    }

    @Test
    fun respectsExplicitSessionOverride() {
        assertEquals(
            MusicBitratePreset.KBPS_320,
            MusicNetworkBitratePolicy.selectPreset(
                wifiPreset = MusicBitratePreset.ORIGINAL,
                cellularPreset = MusicBitratePreset.KBPS_128,
                isMeteredOrCellular = true,
                sessionOverride = MusicBitratePreset.KBPS_320,
            ),
        )
    }
}
