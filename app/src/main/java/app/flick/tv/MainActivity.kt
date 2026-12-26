// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import app.flick.tv.homeassistant.HaCamera
import app.flick.tv.profiles.Profile
import app.flick.tv.themes.ThemeCodec
import app.flick.tv.themes.ThemeDefinition
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfLocaleManager
import de.faserf.common.UnifiedWallpaperStore
import de.faserf.common.withAppLocale
import de.faserf.ecosystem.platform.Android18PlatformCompat
import de.faserf.feature.pixelai.LauncherAppFunctionsBridge
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var model: LauncherViewModel
    private var photoProfileId: String? = null
    private var choosingProfileWallpaper = false
    private val homeShortcutVersion = MutableStateFlow(0)
    private val searchShortcutVersion = MutableStateFlow(0)
    private var lastTvAliasSyncKey: String? = null
    private val runtime get() = (application as FlickApplication).runtime
    private val ecosystem get() = (application as FlickApplication).ecosystem
    private var exportingTheme: ThemeDefinition? = null

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val continuePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        model.setContinueAccess(granted)
        if (granted) {
            val before = model.state.value.settings
            model.updateSettings(before, before.copy(showContinue = true))
        } else {
            model.message(tr(R.string.msg_allow_tv_listings))
        }
    }
    private val photoPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val profile = model.state.value.settings.profiles.firstOrNull { it.id == photoProfileId }
        val wallpaper = choosingProfileWallpaper
        photoProfileId = null
        choosingProfileWallpaper = false
        if (uri != null && profile != null && model.canManage()) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                .onSuccess { if (wallpaper) model.saveProfileWallpaper(profile, uri.toString()) else model.saveProfilePhoto(profile, uri.toString()) }
                .onFailure { model.message(tr(R.string.msg_photo_provider_fail)) }
        }
    }
    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && model.canManage()) model.selectWallpaperFolder(uri.toString())
    }
    private val wallpaperPicker = activityResultRegistry.register("wallpaper.photos", this, ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty() && model.canManage()) model.addWallpaperPhotos(uris.map(Uri::toString))
    }
    private val themePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && model.canManage()) model.importTheme(uri)
    }
    private val themeWriter = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val theme = exportingTheme
        exportingTheme = null
        if (uri != null && theme != null && model.canManage()) model.exportTheme(theme, uri)
    }
    private val backupPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && model.canManage()) model.readBackup(uri)
    }
    private val backupWriter = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        model.saveBackup(uri)
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase.withAppLocale(FaserfLocaleManager.readPersistedMode(newBase)))
    }

    private fun tr(@StringRes id: Int, vararg args: Any): String {
        val ctx = withAppLocale(runCatching { ecosystem.configStore.current.appLanguage }.getOrDefault(FaserfLocaleManager.MODE_SYSTEM))
        return if (args.isEmpty()) ctx.getString(id) else ctx.getString(id, *args)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (runCatching { DeviceModeHelper.isPhoneMode(this, de.faserf.common.EcosystemConfigStore.readFastBootstrap(this).deviceRole) }.getOrDefault(false)) {
            setTheme(R.style.Theme_Flick_Phone)
        }
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        Android18PlatformCompat.enableUltraHdrIfSupported(window)
        UnifiedWallpaperStore.init(this)
        model = ViewModelProvider(this)[LauncherViewModel::class.java]
        exportingTheme = savedInstanceState?.getString("exportingTheme")?.let { runCatching { ThemeCodec.read(it) }.getOrNull() }
        photoProfileId = savedInstanceState?.getString("photoProfileId")
        choosingProfileWallpaper = savedInstanceState?.getBoolean("choosingProfileWallpaper") ?: false

        val launchers = MainActivityLaunchers(
            openAndroid = ::openAndroid,
            openHomeCamera = ::openHomeCamera,
            chooseProfilePhoto = ::chooseProfilePhoto,
            chooseProfileWallpaper = ::chooseProfileWallpaper,
            launchFolderPicker = { folderPicker.launch(null) },
            launchWallpaperPicker = { wallpaperPicker.launch(arrayOf("image/*")) },
            launchNotificationPermission = { notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS) },
            launchThemePicker = { themePicker.launch(arrayOf("application/json", "text/plain")) },
            launchThemeWriter = { theme -> exportingTheme = theme; themeWriter.launch("Flick.theme.json") },
            launchBackupWriter = { backupWriter.launch("Flick-backup.zip") },
            launchBackupPicker = { backupPicker.launch(arrayOf("*/*")) },
            launchContinuePermission = { continuePermission.launch(READ_TV_LISTINGS_PERMISSION) },
        )

        setContent {
            MainActivityRootContent(
                activity = this,
                model = model,
                runtime = runtime,
                ecosystem = ecosystem,
                homeShortcutVersion = homeShortcutVersion,
                searchShortcutVersion = searchShortcutVersion,
                launchers = launchers,
                openAndroid = ::openAndroid,
                openHomeCamera = ::openHomeCamera,
                configureWindowMode = ::configureWindowMode,
            )
        }
        ecosystem.handleIncomingIntent(intent)
    }

    private fun configureWindowMode(isPhoneMode: Boolean) {
        val isPhone = isPhoneMode
        requestedOrientation = if (isPhone) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        Android18PlatformCompat.enableUltraHdrIfSupported(window)
        LauncherAppFunctionsBridge.setLocusContext(this, if (isPhone) "locus:phone_home" else "locus:tv_home")
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (isPhoneMode) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            controller.show(WindowInsetsCompat.Type.systemBars())
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
            ViewCompat.setSystemGestureExclusionRects(window.decorView, emptyList())
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setBackgroundDrawable(ColorDrawable(0xFF10141A.toInt()))
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Always clear overrides so SystemUI owns native Home <-> App <-> Recents Shell Transitions.
            runCatching {
                clearOverrideActivityTransition(OVERRIDE_TRANSITION_OPEN)
                clearOverrideActivityTransition(OVERRIDE_TRANSITION_CLOSE)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                // Phones use 0 (default LTPO 1-120Hz adaptive); TVs only switch mode if currently > 60.5Hz to prevent HDMI blanking.
                if (isPhoneMode) {
                    if (window.attributes.preferredDisplayModeId != 0) {
                        window.attributes = window.attributes.apply { preferredDisplayModeId = 0 }
                    }
                } else {
                    val curRate = display?.refreshRate ?: 60f
                    if (curRate > 60.5f) {
                        val targetId = display?.supportedModes.orEmpty().filter { it.refreshRate <= 60.5f }.maxByOrNull { it.refreshRate }?.modeId ?: 0
                        if (targetId != 0 && window.attributes.preferredDisplayModeId != targetId) {
                            window.attributes = window.attributes.apply { preferredDisplayModeId = targetId }
                        }
                    }
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_SEARCH && (event?.repeatCount ?: 0) == 0) {
            val isPhone = runCatching { DeviceModeHelper.isPhoneMode(this, ecosystem.configStore.current.formFactorOverride) }.getOrDefault(false)
            if (isPhone) {
                ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "search"))
            } else {
                searchShortcutVersion.value += 1
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)) {
            setIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
            if (ecosystem.overlay.value != EcosystemOverlay.None) {
                ecosystem.closeOverlay()
            }
            homeShortcutVersion.value += 1
            runtime.notifications.closeLauncherCamera()
            model.requestHome()
            return
        }
        setIntent(intent)
        ecosystem.handleIncomingIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        exportingTheme?.let { outState.putString("exportingTheme", ThemeCodec.write(it)) }
        photoProfileId?.let { outState.putString("photoProfileId", it) }
        outState.putBoolean("choosingProfileWallpaper", choosingProfileWallpaper)
        super.onSaveInstanceState(outState)
    }

    private var aliasSyncJob: kotlinx.coroutines.Job? = null
    private fun scheduleAliasSync() {
        val cfg = runCatching { ecosystem.configStore.current }.getOrNull() ?: return
        val isTv = BuildConfig.TV_ONLY || !DeviceModeHelper.isPhoneMode(this, cfg.formFactorOverride)
        val key = if (isTv) "${cfg.agyPluginEnabled}|${cfg.mediaHubNativeEnabled}|${cfg.tvHomeTabEnabled}|${cfg.tvHermesTabEnabled}" else null
        if (isTv && lastTvAliasSyncKey == key) return
        aliasSyncJob?.cancel()
        aliasSyncJob = lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            delay(250L)
            runCatching {
                AliasIconManager.sync(this@MainActivity, cfg)
                if (isTv) lastTvAliasSyncKey = key
            }
        }
    }

    private var resumeRefreshJob: kotlinx.coroutines.Job? = null
    override fun onStart() {
        super.onStart()
        if (::model.isInitialized) {
            model.setActive(true)
            runCatching { ecosystem.eyeCare.setLauncherForeground(true) }
            app.flick.tv.platform.TvIdlePowerController.markActive()
            resumeRefreshJob?.cancel()
            resumeRefreshJob = lifecycleScope.launch {
                // Allow Frame 1 of cached Home to paint with zero binder/IPC stall.
                kotlinx.coroutines.delay(90L)
                model.setContinueAccess(checkSelfPermission(READ_TV_LISTINGS_PERMISSION) == PackageManager.PERMISSION_GRANTED)
                runtime.resume()
                runtime.homeAssistant.resume()
                runtime.bridge.resume()
                kotlinx.coroutines.withContext(app.flick.tv.platform.TvBackgroundDispatcher.dispatcher) {
                    app.flick.tv.platform.TvLowRamInteractionGuard.awaitIdleWindow(this@MainActivity, 1_500L)
                    kotlinx.coroutines.delay(3_000L)
                    app.flick.tv.platform.TvIdlePowerController.awaitActive()
                    ecosystem.onForegroundChanged(true)
                    runCatching { ecosystem.startBridge() }
                    runCatching { runtime.updates.refresh() }
                }
            }
        }
    }

    override fun onResume() { super.onResume(); scheduleAliasSync() }
    override fun onPause() { if (::model.isInitialized) runtime.notifications.closeLauncherCamera(); super.onPause() }
    override fun onStop() {
        resumeRefreshJob?.cancel()
        app.flick.tv.platform.TvIdlePowerController.setIdle(false)
        runCatching { ecosystem.eyeCare.setLauncherForeground(false) }
        if (::model.isInitialized) { model.setActive(false); runtime.pause(); runtime.homeAssistant.pause(); runtime.bridge.pause() }
        ecosystem.onForegroundChanged(false)
        scheduleAliasSync()
        super.onStop()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        runCatching { app.flick.tv.phone.PhoneIconCache.trim(level) }
    }

    override fun finish() {
        if (isDefaultHomeLauncher()) {
            ecosystem.closeOverlay()
            return
        }
        super.finish()
    }

    private fun isDefaultHomeLauncher(): Boolean =
        packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName == packageName

    private fun openAndroid(intent: Intent) {
        runCatching { startActivity(intent) }.onFailure { model.message("This Android screen is unavailable") }
    }

    private fun openHomeCamera(entityId: String) {
        if (!model.canManage() || runtime.switchingProfile || !runtime.isScreenOn() || !HaCamera.isEntity(entityId)) return
        val camera = runtime.homeAssistant.configuration.value.controls.firstOrNull { it.entityId == entityId } ?: return
        if (!runtime.notifications.showCamera(camera.name, camera.entityId, activity = this)) model.message("The camera viewer could not open.")
    }

    private fun chooseProfilePhoto(profile: Profile) {
        if (!model.canManage()) return
        photoProfileId = profile.id
        choosingProfileWallpaper = false
        runCatching { photoPicker.launch(arrayOf("image/*")) }.onFailure { model.message("No photo picker is installed") }
    }

    private fun chooseProfileWallpaper(profile: Profile) {
        if (!model.canManage()) return
        photoProfileId = profile.id
        choosingProfileWallpaper = true
        runCatching { photoPicker.launch(arrayOf("image/*")) }.onFailure { model.message("No photo picker is installed") }
    }
}
