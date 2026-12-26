// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import android.app.ActivityManager
import android.content.Intent
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.flick.tv.BuildConfig
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.R
import app.flick.tv.automation.inspectLauncherPermissions
import app.flick.tv.automation.launcherAccessibilityComponent
import app.flick.tv.automation.launcherNotificationListenerComponent
import app.flick.tv.automation.rememberLauncherPermissionRequester
import de.faserf.automation.PermissionDeltaAnalyzer
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.hamqtt.AutomationRuntimeBridge
import de.faserf.hamqtt.HaMqttBridgeService
import de.faserf.updater.AppLaunchEvent
import de.faserf.updater.AppUpdateLifecycleTracker
import de.faserf.updater.ChangelogEntry
import de.faserf.updater.UpdatePreferencesStore
import de.faserf.updater.ui.FaserfAppUpdatedModal
import de.faserf.updater.ui.FaserfUpdateAvailableModal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Cold-start lifecycle controller managing Initial Setup, Existing-User migration,
 * App Updated ("What's New"), and proactive non-intrusive Update Available modals
 * with strict E2E bypass and TV media-playback deferral.
 */
@Composable
internal fun LauncherStartupLifecycleEffect(
    activity: ComponentActivity,
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    ecoOverlay: EcosystemOverlay,
    updateController: UpdateController?,
    isPlayingMediaOnTv: Boolean,
) {
    val prefs = remember(activity) { UpdatePreferencesStore(activity) }
    val skipForE2e = remember(activity) {
        (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
            ActivityManager.isRunningInUserTestHarness()) ||
            activity.intent?.getBooleanExtra("faserf_e2e_skip_setup", false) == true
    }
    var lifecycleHandled by remember { mutableStateOf(false) }
    var bgCheckTriggered by remember { mutableStateOf(false) }
    var modalAutoShownForVersion by remember { mutableStateOf<String?>(null) }

    val sessionSkipped by ecosystem.setupSessionSkipped.collectAsState()
    LaunchedEffect(skipForE2e) {
        if (skipForE2e || lifecycleHandled) return@LaunchedEffect
        lifecycleHandled = true
        val isTv = BuildConfig.TV_ONLY || !DeviceModeHelper.isPhoneMode(activity, ecoCfg.formFactorOverride)
        if (isTv && ecoCfg.setupCompleted) {
            if (de.faserf.hamqtt.DefaultHomePersistence.isHomeRoleOrDefaultHeld(activity)) {
                de.faserf.hamqtt.DefaultHomePersistence.markConfigured(activity, true)
            } else if (de.faserf.hamqtt.DefaultHomePersistence.isConfigured(activity)) {
                AutomationRuntimeBridge.ensureInitialized(activity)
                AutomationRuntimeBridge.restoreDefaultHomeOnTvIfNeeded()
            }
        }
        if (app.flick.tv.home.shouldShowSetupOnLaunch(ecoCfg.setupCompleted, skipForE2e, sessionSkipped)) {
            if (ecoOverlay == EcosystemOverlay.None) ecosystem.openOverlay(EcosystemOverlay.SetupWizard)
            return@LaunchedEffect
        }
        val hasExistingCfg = ecoCfg.hermesConfigured ||
            ecoCfg.haUrl.isNotBlank() ||
            ecoCfg.jellyfinUrl.isNotBlank() ||
            ecoCfg.mediaHubUrl.isNotBlank()
        when (val ev = AppUpdateLifecycleTracker.evaluate(
            lastSeenVersion = prefs.lastSeenVersionName,
            currentVersion = BuildConfig.VERSION_NAME,
            setupCompleted = ecoCfg.setupCompleted,
            hasExistingUserConfig = hasExistingCfg,
        )) {
            AppLaunchEvent.FirstInstall -> {
                if (ecoOverlay == EcosystemOverlay.None) ecosystem.openOverlay(EcosystemOverlay.SetupWizard)
            }
            AppLaunchEvent.ExistingUserMigration -> {
                prefs.recordInstalledVersion(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong(), BuildConfig.BUILD_DATE)
            }
            is AppLaunchEvent.AppUpdated -> {
                prefs.recordInstalledVersion(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong(), BuildConfig.BUILD_DATE)
                if (ecoOverlay == EcosystemOverlay.None) {
                    ecosystem.openOverlay(EcosystemOverlay.AppUpdated(ev.previousVersion))
                }
            }
            AppLaunchEvent.NormalLaunch -> {
                if (prefs.lastSeenVersionName != BuildConfig.VERSION_NAME) {
                    prefs.recordInstalledVersion(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong(), BuildConfig.BUILD_DATE)
                }
            }
        }
    }

    val updateState by (updateController?.state ?: remember { MutableStateFlow(UpdateState()) }).collectAsState()
    LaunchedEffect(ecoCfg.setupCompleted, ecoOverlay, skipForE2e, updateController) {
        if (skipForE2e || bgCheckTriggered || !ecoCfg.setupCompleted || ecoOverlay != EcosystemOverlay.None || updateController == null) {
            return@LaunchedEffect
        }
        delay(2_500L)
        if (updateController.state.value.phase == UpdatePhase.Idle) {
            bgCheckTriggered = true
            updateController.check()
        }
    }

    LaunchedEffect(updateState.phase, updateState.release?.version, ecoOverlay, isPlayingMediaOnTv, skipForE2e) {
        if (skipForE2e || isPlayingMediaOnTv || ecoOverlay != EcosystemOverlay.None) return@LaunchedEffect
        if (updateState.phase != UpdatePhase.Available) return@LaunchedEffect
        val candidate = updateState.release?.version ?: return@LaunchedEffect
        if (modalAutoShownForVersion == candidate) return@LaunchedEffect
        if (prefs.shouldShowUpdateModal(candidate)) {
            modalAutoShownForVersion = candidate
            ecosystem.openOverlay(EcosystemOverlay.UpdateAvailable)
        }
    }
}

@Composable
internal fun AppUpdatedOverlayContent(
    previousVersion: String,
    ecoCfg: FaserfRuntimeConfig,
    updateController: UpdateController?,
    scope: CoroutineScope,
    onMoreDetails: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isTv = remember(context, ecoCfg.formFactorOverride) {
        BuildConfig.TV_ONLY || !DeviceModeHelper.isPhoneMode(context, ecoCfg.formFactorOverride)
    }
    var snapshot by remember(isTv) { mutableStateOf(inspectLauncherPermissions(context, isTv)) }
    var releaseDate by remember { mutableStateOf<String?>(BuildConfig.BUILD_DATE) }
    var changelogEntries by remember { mutableStateOf<List<ChangelogEntry>>(emptyList()) }
    var fallbackSummary by remember { mutableStateOf(UpdateSilentInstallHelper.readBundledFallbackSummary(context)) }
    var autoGrantBusy by remember { mutableStateOf(false) }
    var autoGrantStatus by remember { mutableStateOf("") }
    val requestGrant = rememberLauncherPermissionRequester {
        snapshot = inspectLauncherPermissions(context, isTv)
    }

    DisposableEffect(lifecycleOwner, context, isTv) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                snapshot = inspectLauncherPermissions(context, isTv)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(updateController, ecoCfg.launcherRepo) {
        val repo = ecoCfg.launcherRepo.trim().ifBlank { "FaserF/smarthome-launcher" }
        val loaded = updateController?.loadInstalledReleaseNotes(repo)
        if (loaded != null) {
            releaseDate = loaded.first ?: releaseDate
            changelogEntries = loaded.second
            if (loaded.second.isNotEmpty()) fallbackSummary = ""
        }
    }

    val deltaReport = remember(snapshot, previousVersion) {
        PermissionDeltaAnalyzer.analyzeUpdateDelta(snapshot, previousVersion, BuildConfig.VERSION_NAME)
    }

    FaserfAppUpdatedModal(
        previousVersion = previousVersion,
        currentVersion = BuildConfig.VERSION_NAME,
        releaseDate = releaseDate,
        changelogEntries = changelogEntries,
        fallbackSummary = fallbackSummary,
        deltaReport = deltaReport,
        packageName = context.packageName,
        isTv = isTv,
        onGrantPermission = requestGrant,
        onAutoGrantAll = {
            if (autoGrantBusy) return@FaserfAppUpdatedModal
            autoGrantBusy = true
            scope.launch {
                val res = AutomationRuntimeBridge.autoGrantAllPermissions(isFullFleet = BuildConfig.FULL_FLEET)
                val ok = res.values.count { it }
                autoGrantStatus = context.getString(R.string.perm_wizard_grant_result_fmt, ok, res.size)
                snapshot = inspectLauncherPermissions(context, isTv)
                autoGrantBusy = false
            }
        },
        autoGrantBusy = autoGrantBusy,
        autoGrantStatus = autoGrantStatus,
        onMoreDetails = onMoreDetails,
        onDismiss = onDismiss,
        accessibilityComponent = launcherAccessibilityComponent(context),
        notificationListenerComponent = launcherNotificationListenerComponent(context),
    )
}

@Composable
internal fun UpdateAvailableOverlayContent(
    ecoCfg: FaserfRuntimeConfig,
    updateController: UpdateController?,
    updateState: UpdateState,
    openAndroid: (Intent) -> Unit,
    onMoreDetails: () -> Unit,
    onOpenFleetUpdates: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember(context) { UpdatePreferencesStore(context) }
    val isTv = remember(context, ecoCfg.formFactorOverride) {
        BuildConfig.TV_ONLY || !DeviceModeHelper.isPhoneMode(context, ecoCfg.formFactorOverride)
    }
    val fleet = HaMqttBridgeService.fleetUpdaterOrNull()
    val fleetItems by (fleet?.allItems ?: remember { MutableStateFlow(emptyList()) }).collectAsState()
    val fleetPending = fleetItems.count { it.hasUpdate }
    val sizeLabel = updateState.release?.let { Formatter.formatShortFileSize(context, it.size) }
    val silentEngine = remember(context, updateState.phase) { updateController?.silentInstallEngine() }
    val permNeeded = updateState.phase == UpdatePhase.Ready && silentEngine == null && !context.packageManager.canRequestPackageInstalls()
    val otaModel = mapUpdateStateToOtaModel(
        state = updateState,
        buildLabel = "${BuildConfig.TARGET_ABI}${if (BuildConfig.FULL_FLEET) " · fullFleet" else ""}",
        downloadSizeLabel = sizeLabel,
        permissionNeeded = permNeeded,
        fleetPendingCount = fleetPending,
        silentInstallEngine = silentEngine,
    )

    FaserfUpdateAvailableModal(
        model = otaModel,
        isTv = isTv,
        onUpdateNow = { updateController?.downloadAndInstall(onPermissionRequired = openAndroid, ignoreMetered = true) },
        onInstallNow = { updateController?.install(onPermissionRequired = openAndroid) },
        onCancel = { updateController?.cancel() },
        onRequestPermission = {
            openAndroid(
                Intent(
                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    android.net.Uri.parse("package:${context.packageName}"),
                ),
            )
        },
        onMoreDetails = onMoreDetails,
        onOpenFleetUpdates = onOpenFleetUpdates,
        onDismissLater = {
            updateState.release?.version?.let { prefs.markUpdateModalDismissed(it) }
            onDismiss()
        },
        onIgnoreVersion = {
            updateController?.ignoreAvailableVersion()
            onDismiss()
        },
    )
}
