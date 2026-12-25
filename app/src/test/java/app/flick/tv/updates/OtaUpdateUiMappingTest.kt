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
            publishedAt = "2026-12-25T18:00:00Z",
            channel = "stable",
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
            silentInstallEngine = "Shizuku",
        )
        assertEquals(OtaUiPhase.Available, avail.phase)
        assertEquals("0.4.1", avail.availableVersion)
        assertEquals("62 MB", avail.downloadSizeLabel)
        assertEquals("2026-12-25T18:00:00Z", avail.availableReleaseDate)
        assertEquals("000000000000", avail.availableSha256Short)
        assertEquals("Shizuku", avail.silentInstallEngine)
        assertEquals("stable", avail.channelLabel)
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
        val dl = mapUpdateStateToOtaModel(
            state = UpdateState(
                phase = UpdatePhase.Downloading,
                progress = 42,
                downloadedBytes = 4_200_000L,
                totalBytes = 10_000_000L,
                speedBytesPerSec = 1_500_000L,
                etaSeconds = 4L,
                waitingForNetwork = false,
                includePrerelease = true,
            ),
            buildLabel = "abi",
            fleetPendingCount = 3,
        )
        assertEquals(OtaUiPhase.Downloading, dl.phase)
        assertEquals(42, dl.progressPercent)
        assertEquals(4_200_000L, dl.downloadedBytes)
        assertEquals(10_000_000L, dl.totalBytes)
        assertEquals(1_500_000L, dl.speedBytesPerSec)
        assertEquals(4L, dl.etaSeconds)
        assertTrue(dl.includePrerelease)
        assertEquals(3, dl.fleetPendingCount)
    }
}
