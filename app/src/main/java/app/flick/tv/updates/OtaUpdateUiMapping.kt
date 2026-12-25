// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import de.faserf.updater.ui.OtaUiPhase
import de.faserf.updater.ui.OtaUpdateUiModel

/**
 * Pure JVM-testable mapper from [UpdateState] to centralized [OtaUpdateUiModel].
 */
fun mapUpdateStateToOtaModel(
    state: UpdateState,
    buildLabel: String,
    downloadSizeLabel: String? = null,
    permissionNeeded: Boolean = false,
    fleetPendingCount: Int = 0,
    silentInstallEngine: String? = null,
): OtaUpdateUiModel {
    val phase = when (state.phase) {
        UpdatePhase.Idle -> OtaUiPhase.Idle
        UpdatePhase.Checking -> OtaUiPhase.Checking
        UpdatePhase.Current -> OtaUiPhase.Current
        UpdatePhase.Available -> OtaUiPhase.Available
        UpdatePhase.Downloading -> OtaUiPhase.Downloading
        UpdatePhase.Verifying -> OtaUiPhase.Verifying
        UpdatePhase.Ready -> OtaUiPhase.Ready
        UpdatePhase.Installing -> OtaUiPhase.Installing
    }
    return OtaUpdateUiModel(
        currentVersion = state.currentVersion,
        buildLabel = buildLabel,
        phase = phase,
        availableVersion = state.release?.version,
        downloadSizeLabel = downloadSizeLabel,
        progressPercent = state.progress,
        statusMessage = state.message,
        changelogMarkdown = state.changelog,
        permissionNeeded = permissionNeeded,
        downloadedBytes = state.downloadedBytes,
        totalBytes = state.totalBytes,
        speedBytesPerSec = state.speedBytesPerSec,
        etaSeconds = state.etaSeconds,
        waitingForNetwork = state.waitingForNetwork,
        includePrerelease = state.includePrerelease,
        isDevBuild = state.isDevBuild,
        changelogEntries = state.changelogEntries,
        abiWarningMessage = state.abiWarningMessage,
        ignoredVersion = state.ignoredVersion,
        fleetPendingCount = fleetPendingCount,
        availableReleaseDate = state.release?.publishedAt?.takeIf { it.isNotBlank() },
        availableSha256Short = state.release?.sha256?.takeIf { it.isNotBlank() }?.take(12),
        silentInstallEngine = silentInstallEngine,
        channelLabel = state.release?.channel?.takeIf { it.isNotBlank() },
    )
}
