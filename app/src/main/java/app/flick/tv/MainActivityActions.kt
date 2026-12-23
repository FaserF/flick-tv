package app.flick.tv

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import app.flick.tv.home.HomeActions
import app.flick.tv.homeassistant.HaCamera
import app.flick.tv.profiles.Profile
import app.flick.tv.settings.ProjectLinks

internal fun MainActivity.openHomeCamera(entityId: String) {
    if (!model.canManage() || runtime.switchingProfile || !runtime.isScreenOn() || !HaCamera.isEntity(entityId)) return
    val camera = runtime.homeAssistant.configuration.value.controls.firstOrNull { it.entityId == entityId } ?: return
    if (!runtime.notifications.showCamera(camera.name, camera.entityId, activity = this)) {
        model.message("The camera viewer could not open.")
    }
}

internal fun MainActivity.createHomeActions() = HomeActions(
    launchApp = model::launchApp,
    openContinue = model::openContinue,
    updateSettings = model::updateSettings,
    appInfo = { app ->
        if (model.canManage()) openAndroid(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}")))
    },
    uninstallApp = { app ->
        if (model.canUninstall(app)) openAndroid(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}")))
    },
    removeContinue = model::removeContinue,
    openProjectLink = { url ->
        if (model.canManage() && ProjectLinks.allowed(url)) openAndroid(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    },
    chooseProfile = model::chooseProfile,
    cancelProfileSelection = model::cancelProfileSelection,
    chooseProfilePhoto = { profile: Profile ->
        if (model.canManage()) {
            photoProfileId = profile.id
            choosingProfileWallpaper = false
            runCatching { photoPicker.launch(arrayOf("image/*")) }.onFailure { model.message("No photo picker is installed") }
        }
    },
    removeProfilePhoto = { model.saveProfilePhoto(it, null) },
    chooseProfileWallpaper = { profile: Profile ->
        if (model.canManage()) {
            photoProfileId = profile.id
            choosingProfileWallpaper = true
            runCatching { photoPicker.launch(arrayOf("image/*")) }.onFailure { model.message("No photo picker is installed") }
        }
    },
    removeProfileWallpaper = { model.saveProfileWallpaper(it, null) },
    setProfileWallpaper = model::saveProfileWallpaper,
    searchPlaces = model::searchPlaces,
    rotateWallpaper = model::rotateWallpaper,
    saveWallpaperSettings = model::saveWallpaperSettings,
    chooseWallpaperFolder = {
        if (model.canManage()) runCatching { folderPicker.launch(null) }.onFailure { model.message("No folder picker is installed") }
    },
    chooseWallpaperPhotos = {
        if (model.canManage()) runCatching { wallpaperPicker.launch(arrayOf("image/*")) }.onFailure { model.message("No photo picker is installed on this TV") }
    },
    setHomePower = model::setHomePower,
    runHomeScene = model::runHomeScene,
    openHomeCamera = ::openHomeCamera,
    configureHomeAssistant = model::configureHomeAssistant,
    discoverDisplayPlayers = model::discoverDisplayPlayers,
    saveDisplayPowerEntity = model::saveDisplayPowerEntity,
    discoverHomeEntities = model::discoverHomeEntities,
    retryHomeAssistant = model::retryHomeAssistant,
    pairHomeAssistant = {
        if (model.canManage()) {
            if (!MainActivity.hasNotificationPermission(this)) {
                notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
            model.pairHomeAssistant()
        }
    },
    setIntegrationEnabled = model::setIntegrationEnabled,
    setHomeTextEnabled = model::setHomeTextEnabled,
    forgetIntegration = model::forgetIntegration,
    setNotificationsEnabled = model::setNotificationsEnabled,
    setLauncherManagement = model::setLauncherManagement,
    requestOverlayPermission = { if (model.canManage()) openAndroid(runtime.notifications.overlayPermissionIntent()) },
    clearProfileError = model::clearProfileError,
    setHomeControl = model::setHomeControl,
    openAndroidSettings = { if (model.canManage()) openAndroid(Intent(Settings.ACTION_SETTINGS)) },
    openScreensaverSettings = { if (model.canManage()) openAndroid(Intent(Settings.ACTION_DREAM_SETTINGS)) },
    importTheme = {
        if (model.canManage()) runCatching { themePicker.launch(arrayOf("application/json", "text/plain")) }.onFailure { model.message("No file picker is installed") }
    },
    exportTheme = { theme ->
        if (model.canManage()) {
            exportingTheme = theme
            runCatching { themeWriter.launch("Flick.theme.json") }.onFailure { exportingTheme = null; model.message("No file picker is installed") }
        }
    },
    selectTheme = model::selectTheme,
    removeTheme = model::removeTheme,
    prepareBackup = model::prepareBackup,
    saveBackup = {
        if (model.canManage()) runCatching { backupWriter.launch("Flick-backup.zip") }.onFailure { model.message("No file picker is installed") }
    },
    chooseBackup = {
        if (model.canManage()) runCatching { backupPicker.launch(arrayOf("*/*")) }.onFailure { model.message("No file picker is installed") }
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
        if (model.state.value.recoveryRequired) openAndroid(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    },
    requestContinueAccess = {
        if (model.canManage()) runCatching { continuePermission.launch(MainActivity.READ_TV_LISTINGS) }.onFailure { model.message("TV listing access is unavailable on this device") }
    },
    checkUpdates = model::checkUpdates,
    downloadUpdate = model::downloadUpdate,
    cancelUpdate = model::cancelUpdate,
    installUpdate = { if (model.canManage()) runtime.updates.install(onPermissionRequired = ::openAndroid) },
)
