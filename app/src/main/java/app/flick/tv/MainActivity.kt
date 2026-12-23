package app.flick.tv

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.home.LauncherTab
import app.flick.tv.themes.ThemeCodec
import app.flick.tv.themes.ThemeDefinition
import app.flick.tv.ui.components.LocalNavigationFeedback
import app.flick.tv.ui.theme.FlickTheme
import de.faserf.common.UnifiedWallpaperStore
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    internal lateinit var model: LauncherViewModel
    internal val sounds get() = runtime.navigationSounds
    internal var photoProfileId: String? = null
    internal var choosingProfileWallpaper = false
    private val homeShortcutVersion = MutableStateFlow(0)
    internal val runtime get() = (application as FlickApplication).runtime
    internal val ecosystem get() = (application as FlickApplication).ecosystem

    internal val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    internal val continuePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        model.setContinueAccess(granted)
        if (granted) {
            val before = model.state.value.settings
            model.updateSettings(before, before.copy(showContinue = true))
        }
        if (!granted) model.message("Allow TV listings in Android app permissions to use Continue watching")
    }
    internal val photoPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val profile = model.state.value.settings.profiles.firstOrNull { it.id == photoProfileId }
        val wallpaper = choosingProfileWallpaper
        photoProfileId = null
        choosingProfileWallpaper = false
        if (uri != null && profile != null && model.canManage()) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                .onSuccess {
                    if (wallpaper) model.saveProfileWallpaper(profile, uri.toString())
                    else model.saveProfilePhoto(profile, uri.toString())
                }
                .onFailure { model.message("This photo provider cannot keep the image available. Choose another source.") }
        }
    }
    internal val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && model.canManage()) model.selectWallpaperFolder(uri.toString())
    }
    internal val wallpaperPicker = activityResultRegistry.register("wallpaper.photos", this, ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty() && model.canManage()) model.addWallpaperPhotos(uris.map(Uri::toString))
    }
    internal var exportingTheme: ThemeDefinition? = null
    internal val themePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && model.canManage()) model.importTheme(uri)
    }
    internal val themeWriter = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val theme = exportingTheme
        exportingTheme = null
        if (uri != null && theme != null && model.canManage()) model.exportTheme(theme, uri)
    }
    internal val backupPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && model.canManage()) model.readBackup(uri)
    }
    internal val backupWriter = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        model.saveBackup(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        UnifiedWallpaperStore.init(this)
        AliasIconManager.sync(this, ecosystem.configStore.current)
        model = ViewModelProvider(this)[LauncherViewModel::class.java]
        exportingTheme = savedInstanceState?.getString("exportingTheme")?.let { runCatching { ThemeCodec.read(it) }.getOrNull() }
        photoProfileId = savedInstanceState?.getString("photoProfileId")
        choosingProfileWallpaper = savedInstanceState?.getBoolean("choosingProfileWallpaper") ?: false

        val initialTab = resolveStartTab(intent)
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            val ecoOverlay by ecosystem.overlay.collectAsStateWithLifecycle()
            var selectedTab by remember { mutableStateOf(initialTab) }
            val actions = remember(model, sounds) { createHomeActions() }
            val feedback = remember(model, sounds) { { sounds.play(model.state.value.settings.navigationSound) } }
            var previousSound by remember { mutableStateOf(state.settings.navigationSound) }
            LaunchedEffect(state.settings.navigationSound) {
                if (previousSound != state.settings.navigationSound) {
                    previousSound = state.settings.navigationSound
                    sounds.play(state.settings.navigationSound, preview = true)
                }
            }
            CompositionLocalProvider(LocalNavigationFeedback provides feedback) {
                FlickTheme(
                    largeText = state.settings.largeText,
                    appearance = state.settings.appearance,
                    useDynamicColor = ecosystem.configStore.current.dynamicColorEnabled,
                ) {
                    MainActivityShellHost(
                        activity = this,
                        state = state,
                        ecoOverlay = ecoOverlay,
                        selectedTab = selectedTab,
                        onSelectTab = { selectedTab = it },
                        actions = actions,
                        homeShortcutVersion = homeShortcutVersion,
                        onOpenAndroid = ::openAndroid,
                    )
                }
            }
        }
        ecosystem.handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ecosystem.handleIncomingIntent(intent)
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)) {
            ecosystem.closeOverlay()
            runtime.notifications.closeLauncherCamera()
            homeShortcutVersion.value += 1
            model.requestHome()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        exportingTheme?.let { outState.putString("exportingTheme", ThemeCodec.write(it)) }
        photoProfileId?.let { outState.putString("photoProfileId", it) }
        outState.putBoolean("choosingProfileWallpaper", choosingProfileWallpaper)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (::model.isInitialized) {
            model.setContinueAccess(checkSelfPermission(READ_TV_LISTINGS) == PackageManager.PERMISSION_GRANTED)
            model.setActive(true)
            runtime.resume()
            runtime.updates.refresh()
            ecosystem.playback.flushOutboxAsync()
        }
    }

    override fun onPause() {
        if (::model.isInitialized) {
            runtime.notifications.closeLauncherCamera()
            model.setActive(false)
            runtime.pause()
        }
        super.onPause()
    }

    internal fun openAndroid(intent: Intent) {
        runCatching { startActivity(intent) }.onFailure { model.message("This Android screen is unavailable") }
    }

    private fun resolveStartTab(intent: Intent?): LauncherTab {
        val meta = runCatching {
            val comp = intent?.component ?: return@runCatching ""
            packageManager.getActivityInfo(comp, PackageManager.GET_META_DATA)
                .metaData?.getString(AliasIconManager.EXTRA_START_SURFACE).orEmpty()
        }.getOrDefault("")
        return when (meta) {
            "media_hub" -> LauncherTab.MusicAudio
            "hermes" -> LauncherTab.Hermes
            else -> LauncherTab.ForYou
        }
    }

    internal companion object {
        const val READ_TV_LISTINGS = "android.permission.READ_TV_LISTINGS"
        fun hasNotificationPermission(activity: MainActivity): Boolean =
            Build.VERSION.SDK_INT < 33 || activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
}
