// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import de.faserf.updater.ui.OtaUiPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OtaUpdateUiMappingTest {
    @Test
    fun mapsAllUpdatePhasesAndMetadataCleanly() {
        val release = UpdateRelease(
            version = "0.4.1",
            tag = "v0.4.1",
            assetUrl = "https://github.com/FaserF/smarthome-launcher/releases/download/v0.4.1/Smart-Home-Launcher-0.4.1.apk",
            sha256 = "0".repeat(64),
            size = 62_000_000L,
        )
        val avail = mapUpdateStateToOtaModel(
            state = UpdateState(
                currentVersion = "0.4.0",
                phase = UpdatePhase.Available,
                release = release,
                changelog = "## v0.4.1\n- Pixel 11 Pro Settings",
            ),
            buildLabel = "arm64-v8a",
            downloadSizeLabel = "62 MB",
        )
        assertEquals(OtaUiPhase.Available, avail.phase)
        assertEquals("0.4.1", avail.availableVersion)
        assertEquals("62 MB", avail.downloadSizeLabel)
        assertFalse(avail.permissionNeeded)

        val readyPerm = mapUpdateStateToOtaModel(
            state = UpdateState(currentVersion = "0.4.0", phase = UpdatePhase.Ready, release = release, progress = 100),
            buildLabel = "arm64-v8a",
            permissionNeeded = true,
        )
        assertEquals(OtaUiPhase.Ready, readyPerm.phase)
        assertTrue(readyPerm.permissionNeeded)
        assertEquals(100, readyPerm.progressPercent)
    }

    @Test
    fun mapsIdleCurrentAndDownloadingPhases() {
        assertEquals(OtaUiPhase.Idle, mapUpdateStateToOtaModel(UpdateState(phase = UpdatePhase.Idle), "abi").phase)
        assertEquals(OtaUiPhase.Current, mapUpdateStateToOtaModel(UpdateState(phase = UpdatePhase.Current), "abi").phase)
        val dl = mapUpdateStateToOtaModel(UpdateState(phase = UpdatePhase.Downloading, progress = 42), "abi")
        assertEquals(OtaUiPhase.Downloading, dl.phase)
        assertEquals(42, dl.progressPercent)
    }
}
