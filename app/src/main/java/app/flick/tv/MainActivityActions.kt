// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import app.flick.tv.apps.AppActionUtils
import app.flick.tv.apps.ForceStopOutcome
import app.flick.tv.home.HomeActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import app.flick.tv.profiles.Profile
import app.flick.tv.settings.ProjectLinks
import app.flick.tv.themes.ThemeDefinition

private const val ACTION_READ_TV_LISTINGS = "android.permission.READ_TV_LISTINGS"

internal data class MainActivityLaunchers(
    val openAndroid: (Intent) -> Unit,
    val openHomeCamera: (String) -> Unit,
    val chooseProfilePhoto: (Profile) -> Unit,
    val chooseProfileWallpaper: (Profile) -> Unit,
    val launchFolderPicker: () -> Unit,
    val launchWallpaperPicker: () -> Unit,
    val launchNotificationPermission: () -> Unit,
    val launchThemePicker: () -> Unit,
    val launchThemeWriter: (ThemeDefinition) -> Unit,
    val launchBackupWriter: () -> Unit,
    val launchBackupPicker: () -> Unit,
    val launchContinuePermission: () -> Unit,
)

/** Builds the complete [HomeActions] delegate table for [MainActivity]. */
internal fun createMainActivityActions(
    context: Context,
    model: LauncherViewModel,
    runtime: FlickRuntime,
    launchers: MainActivityLaunchers,
): HomeActions = HomeActions(
    launchApp = model::launchApp,
    openContinue = model::openContinue,
    updateSettings = model::updateSettings,
    appInfo = { app ->
        if (model.canManage()) launchers.openAndroid(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}")))
    },
    uninstallApp = { app ->
        if (model.canUninstall(app)) launchers.openAndroid(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}")))
    },
    forceStopApp = { app ->
        if (model.canManage()) {
            val scope = (context as? LifecycleOwner)?.lifecycleScope
                ?: CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            scope.launch {
                val outcome = AppActionUtils.forceStopApp(context, app.packageName) {
                    launchers.openAndroid(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}")))
                }
                when (outcome) {
                    is ForceStopOutcome.StoppedSilently ->
                        model.message(context.getString(R.string.app_action_force_stopped_toast, app.name))
                    ForceStopOutcome.OpenedAppInfoFallback ->
                        model.message(context.getString(R.string.app_action_force_stop_fallback_toast, app.name))
                    ForceStopOutcome.Skipped -> Unit
                }
            }
        }
    },
    openInStore = { app ->
        if (model.canManage()) {
            val opened = AppActionUtils.openInSmartStore(context, app.packageName)
            if (!opened) model.message(context.getString(R.string.app_action_store_unavailable, app.name))
        }
    },
    removeContinue = model::removeContinue,
    openProjectLink = { url ->
        if (model.canManage() && ProjectLinks.allowed(url)) launchers.openAndroid(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    },
    chooseProfile = model::chooseProfile,
    cancelProfileSelection = model::cancelProfileSelection,
    chooseProfilePhoto = launchers.chooseProfilePhoto,
    removeProfilePhoto = { model.saveProfilePhoto(it, null) },
    chooseProfileWallpaper = launchers.chooseProfileWallpaper,
    removeProfileWallpaper = { model.saveProfileWallpaper(it, null) },
    setProfileWallpaper = model::saveProfileWallpaper,
    searchPlaces = model::searchPlaces,
    rotateWallpaper = model::rotateWallpaper,
    saveWallpaperSettings = model::saveWallpaperSettings,
    chooseWallpaperFolder = {
        if (model.canManage()) runCatching { launchers.launchFolderPicker() }
            .onFailure { model.message("No folder picker is installed") }
    },
    chooseWallpaperPhotos = {
        if (model.canManage()) runCatching { launchers.launchWallpaperPicker() }
            .onFailure { model.message("No photo picker is installed on this TV") }
    },
    setHomePower = model::setHomePower,
    runHomeScene = model::runHomeScene,
    openHomeCamera = launchers.openHomeCamera,
    configureHomeAssistant = model::configureHomeAssistant,
    discoverDisplayPlayers = model::discoverDisplayPlayers,
    saveDisplayPowerEntity = model::saveDisplayPowerEntity,
    discoverHomeEntities = model::discoverHomeEntities,
    retryHomeAssistant = model::retryHomeAssistant,
    pairHomeAssistant = {
        if (model.canManage()) {
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                launchers.launchNotificationPermission()
            }
            model.pairHomeAssistant()
        }
    },
    setIntegrationEnabled = model::setIntegrationEnabled,
    setHomeTextEnabled = model::setHomeTextEnabled,
    forgetIntegration = model::forgetIntegration,
    setNotificationsEnabled = model::setNotificationsEnabled,
    setLauncherManagement = model::setLauncherManagement,
    requestOverlayPermission = { if (model.canManage()) launchers.openAndroid(runtime.notifications.overlayPermissionIntent()) },
    clearProfileError = model::clearProfileError,
    setHomeControl = model::setHomeControl,
    openAndroidSettings = { if (model.canManage()) launchers.openAndroid(Intent(Settings.ACTION_SETTINGS)) },
    openScreensaverSettings = { if (model.canManage()) launchers.openAndroid(Intent(Settings.ACTION_DREAM_SETTINGS)) },
    importTheme = {
        if (model.canManage()) runCatching { launchers.launchThemePicker() }
            .onFailure { model.message("No file picker is installed") }
    },
    exportTheme = { theme ->
        if (model.canManage()) runCatching { launchers.launchThemeWriter(theme) }
            .onFailure { model.message("No file picker is installed") }
    },
    selectTheme = model::selectTheme,
    removeTheme = model::removeTheme,
    prepareBackup = model::prepareBackup,
    saveBackup = {
        if (model.canManage()) runCatching { launchers.launchBackupWriter() }
            .onFailure { model.message("No file picker is installed") }
    },
    chooseBackup = {
        if (model.canManage()) runCatching { launchers.launchBackupPicker() }
            .onFailure { model.message("No file picker is installed") }
    },
    restoreBackup = model::restoreBackup,
    discardBackup = model::discardBackup,
    dismissMessage = model::dismissMessage,
    saveProfile = model::saveProfile,
    setProfileApp = model::setProfileApp,
    reorderApps = model::reorderApps,
    deleteProfile = model::deleteProfile,
    showMessage = model::message,
    openRecoverySettings = {
        if (model.state.value.recoveryRequired) {
            launchers.openAndroid(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
        }
    },
    requestContinueAccess = {
        if (model.canManage()) runCatching { launchers.launchContinuePermission() }
            .onFailure { model.message("TV listing access is unavailable on this device") }
    },
    checkUpdates = model::checkUpdates,
    downloadUpdate = model::downloadUpdate,
    cancelUpdate = model::cancelUpdate,
    installUpdate = { if (model.canManage()) runtime.updates.install(onPermissionRequired = launchers.openAndroid) },
)

internal const val READ_TV_LISTINGS_PERMISSION = ACTION_READ_TV_LISTINGS
