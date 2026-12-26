// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.home.LauncherTab
import app.flick.tv.home.featureIdForLauncherTab
import app.flick.tv.home.unavailableTabHintsFor
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.FeatureAvailabilityResolver
import de.faserf.designsystem.tv.TvGraphicsCapabilityTier
import de.faserf.designsystem.tv.TvInAppPipHost
import de.faserf.designsystem.tv.TvInAppPipState

@Composable
internal fun rememberHandoffModalOpen(ecosystem: FaserfEcosystemHost): Boolean {
    val req by ecosystem.universalHandoff.activeRequest.collectAsStateWithLifecycle()
    val pairing by ecosystem.universalHandoff.pairingPrompt.collectAsStateWithLifecycle()
    val wan by ecosystem.universalHandoff.pendingWanApproval.collectAsStateWithLifecycle()
    val nfc by ecosystem.universalHandoff.nfcWriterTarget.collectAsStateWithLifecycle()
    return req != null || pairing != null || wan != null || nfc != null
}

internal fun isTvHomeFocusBlocked(
    searchOpen: Boolean,
    nowPlayingOpen: Boolean,
    notificationsOpen: Boolean,
    inputsOpen: Boolean,
    qrOpen: Boolean,
    detailOpen: Boolean,
    configurePromptOpen: Boolean = false,
    handoffModalOpen: Boolean = false,
): Boolean =
    searchOpen || nowPlayingOpen || notificationsOpen || inputsOpen ||
        qrOpen || detailOpen || configurePromptOpen || handoffModalOpen

internal fun navigateTvHeaderTab(
    target: LauncherTab,
    ecosystem: FaserfEcosystemHost,
    onSelectTab: (LauncherTab) -> Unit,
) {
    when (target) {
        LauncherTab.Movies,
        LauncherTab.Series,
        LauncherTab.Collections,
        -> ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "cinema"))
        LauncherTab.Seerr -> ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "discover"))
        LauncherTab.LiveTv -> ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "live_offline"))
        LauncherTab.Music -> ecosystem.openOverlay(EcosystemOverlay.Music)
        else -> onSelectTab(target)
    }
}

internal fun resolveTvHeaderTabHints(
    ecoCfg: FaserfRuntimeConfig,
    isDe: Boolean,
): Map<LauncherTab, String> = unavailableTabHintsFor(ecoCfg, isDe)

internal fun isTvHeaderTabAvailable(
    ecoCfg: FaserfRuntimeConfig,
    featureId: String,
): Boolean = !ecoCfg.hideUnavailableFeatures || FeatureAvailabilityResolver.forFeature(ecoCfg, featureId).available

internal fun promptTargetForUnavailableTab(
    ecoCfg: FaserfRuntimeConfig,
    tab: LauncherTab,
) = featureIdForLauncherTab(tab)?.let { fid -> FeatureAvailabilityResolver.forFeature(ecoCfg, fid) }
