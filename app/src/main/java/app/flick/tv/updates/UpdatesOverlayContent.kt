// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.flick.tv.BuildConfig
import app.flick.tv.R
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.HaMqttBridgeService
import de.faserf.notify.android.NotificationPermissionStep
import de.faserf.notify.android.UpdateNotificationPermissionHelper
import de.faserf.updater.AutoUpdatePolicy
import de.faserf.updater.FaserfGithubLinks
import de.faserf.updater.LocalNetworkGuard
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdatePreferencesStore
import de.faserf.updater.UpdateScheduleInterval
import de.faserf.updater.UpdateWorker
import de.faserf.updater.ui.CentralizedUpdateScreen
import de.faserf.updater.ui.FaserfOtaUpdateScreen
import de.faserf.updater.ui.OtaMeteredConfirmDialog
import de.faserf.updater.ui.UpdateSettingsUiModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Extracted 3-tab glass Updater Hub host used by both `FaserfOverlayHost` and
 * `VirtualAppHostActivity` (keeping `FaserfOverlayHost.kt` well under the 500-line ceiling).
 */
@Composable
internal fun UpdatesOverlayContent(
    ecoCfg: FaserfRuntimeConfig,
    updateController: UpdateController?,
    updateState: UpdateState,
    scope: CoroutineScope,
    initialTabIndex: Int = UpdatesDeepLinkState.pendingTabIndex,
    focusChangelog: Boolean = UpdatesDeepLinkState.pendingFocusChangelog,
    dismissOverlay: () -> Unit,
    openAndroid: (Intent) -> Unit,
    openDocsUrl: (String) -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember(context) { UpdatePreferencesStore(context) }
    val fleet = HaMqttBridgeService.fleetUpdaterOrNull()
    val items by (fleet?.allItems ?: remember { MutableStateFlow(emptyList()) }).collectAsState()
    val categories by (fleet?.categories ?: remember { MutableStateFlow(emptyList()) }).collectAsState()
    val checking by (fleet?.isChecking ?: remember { MutableStateFlow(false) }).collectAsState()
    val morpheRun by (fleet?.morpheLastRun ?: remember { MutableStateFlow(null) }).collectAsState()
    val installedApps = remember(fleet) { fleet?.installedAppSummaries().orEmpty() }

    var interval by remember { mutableStateOf(prefs.scheduleInterval) }
    var bgNotifs by remember { mutableStateOf(prefs.backgroundNotificationsEnabled) }
    var meteredGuard by remember { mutableStateOf(prefs.wifiOnlyMeteredGuard) }
    var includePre by remember { mutableStateOf(prefs.includePrerelease) }
    var ignoredVer by remember { mutableStateOf(prefs.ignoredVersion) }
    var notifGranted by remember { mutableStateOf(UpdateNotificationPermissionHelper.isGranted(context)) }
    var localNetNeeded by remember { mutableStateOf(LocalNetworkGuard.needsPermission(context)) }
    var showMeteredDialog by remember { mutableStateOf(false) }
    var settingsTick by remember { mutableIntStateOf(0) }

    val localNetLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        localNetNeeded = LocalNetworkGuard.needsPermission(context)
        if (granted && fleet != null) scope.launch { fleet.checkAll() }
    }

    LaunchedEffect(Unit) {
        UpdatesDeepLinkState.consume()
    }
    LaunchedEffect(updateController) {
        if (updateController != null && updateState.phase == UpdatePhase.Idle) updateController.check()
    }
    LaunchedEffect(fleet) {
        if (fleet != null && items.isEmpty()) fleet.checkAll()
    }

    fun rescheduleWorker(
        newInterval: UpdateScheduleInterval = interval,
        enabled: Boolean = bgNotifs,
        pre: Boolean = includePre,
        wifiOnly: Boolean = meteredGuard,
    ) {
        val ota = LauncherOtaSettings(context)
        val hours = when (newInterval) {
            UpdateScheduleInterval.HOURLY -> 4
            UpdateScheduleInterval.SIX_HOURS -> 6
            UpdateScheduleInterval.TWELVE_HOURS -> 12
            UpdateScheduleInterval.DAILY -> 24
            UpdateScheduleInterval.WEEKLY -> 24
        }
        ota.checkIntervalHours = hours
        prefs.backgroundNotificationsEnabled = enabled
        prefs.wifiOnlyMeteredGuard = wifiOnly
        if (!enabled) {
            LauncherOtaScheduler.cancelAll(context)
        } else {
            LauncherOtaScheduler.reschedule(context)
        }
    }

    val isGerman = remember(context) { context.resources.configuration.locales[0].language.equals("de", ignoreCase = true) }
    val sizeLabel = updateState.release?.let { Formatter.formatShortFileSize(context, it.size) }
    val permNeeded = updateState.phase == UpdatePhase.Ready && !context.packageManager.canRequestPackageInstalls()
    val fleetPending = items.count { it.hasUpdate }
    val silentEngine = remember(context) { updateController?.silentInstallEngine() }
    val otaModel = mapUpdateStateToOtaModel(
        state = updateState,
        buildLabel = "${BuildConfig.TARGET_ABI}${if (BuildConfig.FULL_FLEET) " · fullFleet" else ""}",
        downloadSizeLabel = sizeLabel,
        permissionNeeded = permNeeded,
        fleetPendingCount = fleetPending,
        silentInstallEngine = silentEngine,
    )
    val settingsModel = remember(interval, bgNotifs, notifGranted, meteredGuard, includePre, localNetNeeded, isGerman, settingsTick) {
        UpdateSettingsUiModel(
            scheduleInterval = interval,
            backgroundNotificationsEnabled = bgNotifs,
            notificationPermissionGranted = notifGranted,
            wifiOnlyMeteredGuard = meteredGuard,
            includePrerelease = includePre,
            isDevBuild = UpdatePreferencesStore.isPrereleaseVersion(BuildConfig.VERSION_NAME),
            localNetworkPermissionNeeded = localNetNeeded,
            isGerman = isGerman,
        )
    }

    val isTv = remember(context, ecoCfg.formFactorOverride) {
        BuildConfig.TV_ONLY || !de.faserf.common.DeviceModeHelper.isPhoneMode(context, ecoCfg.formFactorOverride)
    }
    val fleetContent: (@Composable () -> Unit)? = if (fleet != null) {
        {
            CentralizedUpdateScreen(
                items = items,
                localDeviceId = ecoCfg.deviceId,
                isChecking = checking,
                morpheConfigured = ecoCfg.morpheConfigured,
                morpheLastRun = morpheRun,
                installedApps = installedApps,
                isTv = isTv,
                showTopBar = false,
                onBack = dismissOverlay,
                onCheckAll = { scope.launch { fleet.checkAll() } },
                onUpdateItem = { item, backup -> scope.launch { fleet.runUpdate(item, backup = backup) } },
                onCancelItem = { item ->
                    updateController?.cancel()
                    scope.launch {
                        runCatching { fleet.haClient.callUpdateService("cancel", item.id) }
                            .onFailure { FaserfLogger.w("UpdatesOverlay", "Cancel update failed for ${item.id}", it) }
                    }
                    onMessage(context.getString(R.string.update_cancelled, item.title))
                },
                onSkipItem = { item -> scope.launch { fleet.skipItem(item) } },
                onClearSkipItem = { item -> scope.launch { fleet.clearSkipItem(item) } },
                onRefreshItem = { item -> scope.launch { fleet.refreshItem(item) } },
                onLoadReleaseNotes = { item -> fleet.loadReleaseNotes(item) },
                registeredCategories = categories,
                defaultHaBackup = fleet.haOptionsProvider().backupBeforeUpdate,
                onUpdateAll = { pending -> scope.launch { pending.forEach { fleet.runUpdate(it) } } },
                onTriggerMorpheRebuild = { scope.launch { fleet.triggerMorpheRebuild(); onMessage("Morphe rebuild triggered") } },
                onAddCustomSource = { src ->
                    fleet.addAndSyncCustomSource(src)
                    scope.launch { fleet.checkAll() }
                    onMessage("Added ${src.name} and synced across fleet")
                },
                onOpenUrl = openDocsUrl,
            )
        }
    } else null

    FaserfOtaUpdateScreen(
        model = otaModel,
        onBack = dismissOverlay,
        onCheck = {
            if (updateController != null) {
                onMessage("Checking for updates…")
                updateController.check()
            } else {
                onMessage("Update checker unavailable in this view.")
            }
            if (fleet != null) scope.launch { fleet.checkAll() }
        },
        onDownload = {
            if (updateController != null && updateController.needsMeteredConfirmation()) {
                showMeteredDialog = true
            } else {
                updateController?.download()
            }
        },
        onInstall = { updateController?.install(onPermissionRequired = openAndroid) },
        onCancel = { updateController?.cancel() },
        onRequestPermission = {
            openAndroid(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
        },
        onOpenReleasePage = { openDocsUrl("${FaserfGithubLinks.releasesUrl(ecoCfg.launcherRepo)}/latest") },
        fleetTabContent = fleetContent,
        onIgnoreVersion = {
            updateController?.ignoreAvailableVersion()
            ignoredVer = prefs.ignoredVersion
            onMessage("Skipped v${updateState.release?.version.orEmpty()}")
        },
        onTogglePrerelease = { enabled ->
            includePre = enabled
            updateController?.setIncludePrerelease(enabled)
            rescheduleWorker(pre = enabled)
            settingsTick++
        },
        settingsModel = settingsModel,
        onSelectInterval = { newInterval ->
            interval = newInterval
            prefs.scheduleInterval = newInterval
            rescheduleWorker(newInterval = newInterval)
            settingsTick++
        },
        onToggleBackgroundNotifications = { enabled ->
            bgNotifs = enabled
            prefs.backgroundNotificationsEnabled = enabled
            rescheduleWorker(enabled = enabled)
            settingsTick++
        },
        onRequestNotificationPermission = {
            val activity = UpdateForegroundCoordinator.currentActivity() ?: return@FaserfOtaUpdateScreen
            when (UpdateNotificationPermissionHelper.currentStep(activity)) {
                NotificationPermissionStep.REQUEST_SYSTEM -> UpdateNotificationPermissionHelper.requestSystemPrompt(activity)
                NotificationPermissionStep.SHOW_RATIONALE -> AlertDialog.Builder(activity)
                    .setTitle(de.faserf.updater.ui.R.string.update_settings_bg_notifs_title)
                    .setMessage(de.faserf.updater.ui.R.string.update_settings_bg_notifs_summary)
                    .setPositiveButton(android.R.string.ok) { _, _ -> UpdateNotificationPermissionHelper.requestSystemPrompt(activity) }
                    .setNegativeButton(android.R.string.cancel, null)
                    .setNeutralButton("Don't ask") { _, _ -> UpdateNotificationPermissionHelper.dismissPromptsForever(activity) }
                    .show()
                NotificationPermissionStep.OPEN_SETTINGS -> UpdateNotificationPermissionHelper.openAppNotificationSettings(activity)
                else -> notifGranted = UpdateNotificationPermissionHelper.isGranted(context)
            }
            notifGranted = UpdateNotificationPermissionHelper.isGranted(context)
        },
        onToggleMeteredGuard = { enabled ->
            meteredGuard = enabled
            prefs.wifiOnlyMeteredGuard = enabled
            rescheduleWorker(wifiOnly = enabled)
            settingsTick++
        },
        onRequestLocalNetworkPermission = {
            localNetLauncher.launch(LocalNetworkGuard.PERMISSION_ACCESS_LOCAL_NETWORK)
        },
        onResetIgnoredVersion = {
            updateController?.resetIgnoredVersion()
            ignoredVer = null
            settingsTick++
        },
        initialTabIndex = initialTabIndex,
        focusChangelog = focusChangelog,
    )

    if (showMeteredDialog) {
        OtaMeteredConfirmDialog(
            sizeLabel = sizeLabel,
            onConfirm = {
                showMeteredDialog = false
                updateController?.download(ignoreMetered = true)
            },
            onDismiss = { showMeteredDialog = false },
        )
    }
}

/** Lightweight transient holder passing deep-link query params (`?tab=fleet&changelog=1`) into the Updates hub. */
object UpdatesDeepLinkState {
    @Volatile var pendingTabIndex: Int = 0
    @Volatile var pendingFocusChangelog: Boolean = false

    fun set(tabParam: String?, changelogParam: String?) {
        pendingTabIndex = when (tabParam?.lowercase()) {
            "fleet", "apps" -> 1
            "sources", "settings" -> 2
            else -> 0
        }
        pendingFocusChangelog = changelogParam == "1" || changelogParam.equals("true", ignoreCase = true)
    }

    fun consume() {
        pendingTabIndex = 0
        pendingFocusChangelog = false
    }
}
