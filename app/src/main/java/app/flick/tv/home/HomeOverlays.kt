package app.flick.tv.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.flick.tv.R
import app.flick.tv.apps.AppActionUtils
import app.flick.tv.apps.AppRunningState
import app.flick.tv.apps.RunningDetectionSource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Text
import androidx.tv.material3.MaterialTheme
import coil.compose.AsyncImage
import de.faserf.common.FaserfLogger
import de.faserf.designsystem.tv.LocalFaserfTvGraphicsTier
import de.faserf.designsystem.tv.rememberTvGraphicsCapabilityTier
import de.faserf.designsystem.tv.tvAdaptiveGlass
import app.flick.tv.apps.AppEntry
import app.flick.tv.profiles.ProfilePicker
import app.flick.tv.profiles.ProfilePin
import app.flick.tv.profiles.ProfilePickerBackdrop
import app.flick.tv.ui.components.TvDialog
import app.flick.tv.ui.components.TvSettingRow

internal fun HomePanel.isOverlay() = this is HomePanel.AppOptions || this is HomePanel.ContinueOptions ||
    this == HomePanel.Profiles || this is HomePanel.Pin || this == HomePanel.AllApps

@Composable
internal fun HomeOverlays(panel: HomePanel, state: HomeState, actions: HomeActions, allAppsScroll: LazyGridState,
    isCurrent: () -> Boolean, onClose: () -> Unit, onAppOptionsBack: () -> Unit, onPanel: (HomePanel) -> Unit,
    onMove: (AppEntry) -> Unit, onRemoveContinue: () -> Unit,
    focusedApp: String? = null, onFocusedApp: (String) -> Unit = {}) {
    val tvTier = rememberTvGraphicsCapabilityTier()
    androidx.compose.runtime.CompositionLocalProvider(LocalFaserfTvGraphicsTier provides tvTier) {
    // The page stays mounted with its scroll and focus target while its menu is on top.
    if (panel == HomePanel.AllApps || panel is HomePanel.AppOptions && panel.fromAllApps) {
        AllAppsDrawer(state, actions, allAppsScroll, focusedApp, onFocusedApp, onPanel, onClose,
            isInteractive = { panel == HomePanel.AllApps && isCurrent() })
    }
    when (panel) {
        is HomePanel.AppOptions -> TvDialog(panel.app.name, onDismiss = onAppOptionsBack) {
            val context = LocalContext.current
            val favorites = state.settings.favorites ?: state.apps.take(5).map { it.packageName }
            val child = HomePolicy.profile(state.settings).child
            val pinned = panel.app.packageName in HomePolicy.homeAppPackages(state.settings, state.apps)
            val isExcluded = remember(panel.app.packageName, context.packageName) {
                AppActionUtils.isExcludedFromSystemActions(panel.app.packageName, context.packageName)
            }
            val metadata = remember(panel.app.packageName, isExcluded) {
                if (isExcluded) null else AppActionUtils.readAppMetadata(context, panel.app.packageName)
            }
            val versionLabel = remember(metadata?.versionName) {
                AppActionUtils.formatVersionLabel(metadata?.versionName)
            }
            var runningState by remember(panel.app.packageName) {
                mutableStateOf(AppRunningState(isRunning = false, source = RunningDetectionSource.NONE))
            }
            LaunchedEffect(panel.app.packageName, isExcluded, child) {
                if (!child && !isExcluded) {
                    runningState = AppActionUtils.detectBackgroundState(context, panel.app.packageName)
                }
            }
            if (pinned) TvSettingRow(if (panel.fromAllApps) "Move on Home" else "Move", icon = Icons.Default.SwapHoriz,
                onClick = { runAppOptionsAction(isCurrent) { onMove(panel.app) } })
            if (!child) {
                TvSettingRow(if (pinned) "Move to All apps" else "Pin to Home", icon = if (pinned) Icons.Default.VisibilityOff else Icons.Default.PushPin,
                    onClick = {
                        runAppOptionsAction(isCurrent) {
                            val updated = if (pinned) favorites - panel.app.packageName else HomePolicy.addFavorite(favorites, panel.app.packageName)
                            if (updated == null) actions.showMessage("Home supports up to ${HomePolicy.MAX_FAVORITES} apps. Remove one before adding another.")
                            else { actions.updateSettings(state.settings, state.settings.copy(favorites = updated)); onAppOptionsBack() }
                        }
                    })
                if (!isExcluded && runningState.isRunning) {
                    TvSettingRow(stringResource(R.string.app_action_force_stop), icon = Icons.Default.StopCircle,
                        onClick = { runAppOptionsAction(isCurrent) { onAppOptionsBack(); actions.forceStopApp(panel.app) } })
                }
                TvSettingRow(stringResource(R.string.app_action_app_info), icon = Icons.Default.Info,
                    onClick = { runAppOptionsAction(isCurrent) { onAppOptionsBack(); actions.appInfo(panel.app) } })
                if (!isExcluded) {
                    TvSettingRow(stringResource(R.string.app_action_open_store_tv), icon = Icons.Default.Shop,
                        onClick = { runAppOptionsAction(isCurrent) { onAppOptionsBack(); actions.openInStore(panel.app) } })
                }
                if (panel.app.canUninstall) TvSettingRow("Uninstall", icon = Icons.Default.Delete,
                    onClick = { runAppOptionsAction(isCurrent) { onAppOptionsBack(); actions.uninstallApp(panel.app) } })
                if (!versionLabel.isNullOrBlank()) {
                    Text(
                        text = versionLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.52f),
                        modifier = Modifier.padding(start = 12.dp, top = 2.dp),
                    )
                }
            }
        }
        is HomePanel.ContinueOptions -> TvDialog("", onDismiss = onClose, width = 300.dp) {
            Row(
                modifier = Modifier.tvAdaptiveGlass(tier = tvTier, shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val safeArtwork = panel.item.artwork?.takeIf { DeniedArtworkAuthorities.isAllowed(it) }
                if (safeArtwork != null) {
                    AsyncImage(
                        model = safeArtwork,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        onError = { err ->
                            DeniedArtworkAuthorities.recordDeniedIfPermissionError(safeArtwork, err.result.throwable) { auth ->
                                FaserfLogger.d("HomeOverlays", "Skipped non-exported artwork provider '$auth'")
                            }
                        },
                        modifier = Modifier.size(88.dp, 49.5.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)),
                    )
                }
                Text(panel.item.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            TvSettingRow("Remove from Continue watching", icon = Icons.Default.VisibilityOff, onClick = onRemoveContinue)
        }
        HomePanel.Profiles -> ProfilePicker(state.settings.profiles, state.settings.activeProfileId,
            onChoose = { profile ->
                val current = HomePolicy.profile(state.settings)
                if (profile.id == current.id) onClose()
                else if (!profile.child && (current.child || profile.pinHash != null)) onPanel(HomePanel.Pin(profile))
                else actions.chooseProfile(profile, "") { result ->
                    result.fold(onSuccess = { onClose() }, onFailure = {
                        actions.showMessage(it.message?.take(160) ?: "This profile could not be opened")
                    })
                }
            }, onDismiss = onClose)
        is HomePanel.Pin -> Box(Modifier.fillMaxSize()) {
            ProfilePickerBackdrop()
            ProfilePin(panel.profile, state.profileError.takeIf { state.profileErrorTarget == panel.profile.id }, onBack = {
                actions.cancelProfileSelection(); onPanel(HomePanel.Profiles)
            }, onSuccess = onClose, onConfirm = { pin, complete -> actions.chooseProfile(panel.profile, pin, complete) })
        }
        else -> Unit
    }
    }
}
