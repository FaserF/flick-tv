// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import app.flick.tv.home.HermesDjHandler
import app.flick.tv.phone.PhoneLauncherPrefsStore
import app.flick.tv.phone.PhoneWorkspaceStore
import app.flick.tv.ui.theme.FlickTheme
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.platform.Android18PlatformCompat
import de.faserf.feature.pixelai.LauncherAppFunctionsBridge
import de.faserf.notify.android.VirtualAppNotificationRegistry
import de.faserf.virtualapps.VirtualAppRegistry
import de.faserf.virtualapps.VirtualAppSubAppInfoSheet
import de.faserf.virtualapps.VirtualAppTaskLauncher
import kotlinx.coroutines.launch

/**
 * Standalone multi-document Activity elevating every Virtual App to a first-class Android
 * Sub-App with a deduplicated Recents card, branded icon/title/accent color, `LocusId`,
 * process-death state restore, live `onNewIntent()` switching, and Sub-App Info sheet.
 */
class VirtualAppHostActivity : ComponentActivity() {
    private var currentSurfaceId by mutableStateOf(VirtualAppRegistry.CORE_SETTINGS)
    private var currentSectionId by mutableStateOf<String?>(null)
    private var currentIntentState by mutableStateOf<Intent?>(null)
    private var showSubAppInfo by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Android18PlatformCompat.enableUltraHdrIfSupported(window)
        if (Build.VERSION.SDK_INT >= 34) {
            runCatching {
                clearOverrideActivityTransition(OVERRIDE_TRANSITION_OPEN)
                clearOverrideActivityTransition(OVERRIDE_TRANSITION_CLOSE)
            }
        }

        val initialSurface = VirtualAppTaskLauncher.restoreSurfaceId(savedInstanceState)
            ?: resolveSurfaceId(intent)
        val initialSection = VirtualAppTaskLauncher.restoreSectionId(savedInstanceState)
            ?: intent?.getStringExtra(EXTRA_SECTION)
        applyActiveSurface(initialSurface, initialSection, intent)

        val app = application as FlickApplication
        val ecosystem = app.ecosystem
        val toastMsg: (String) -> Unit = { msg ->
            android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
        }

        setContent {
            val ecoCfg by ecosystem.configStore.state.collectAsState()
            val tuning by ecosystem.tuning.state.collectAsState()
            val djScope = rememberCoroutineScope()
            val djHandler = remember(djScope) {
                HermesDjHandler(djScope, ecosystem.configStore, ecosystem.tuning, { ecosystem.playbackController }, {}, toastMsg)
            }
            val baseDensity = LocalDensity.current
            val scaledDensity = remember(baseDensity, tuning.uiTextScale) {
                Density(baseDensity.density, baseDensity.fontScale * tuning.uiTextScale.coerceIn(0.8f, 1.6f))
            }
            val activeOverlay = remember(currentSurfaceId, currentSectionId, currentIntentState) {
                overlayForSurface(currentSurfaceId, currentSectionId, currentIntentState)
            }
            val isTv = BuildConfig.TV_ONLY || DeviceModeHelper.isTvHardware(this@VirtualAppHostActivity)

            androidx.compose.runtime.CompositionLocalProvider(LocalDensity provides scaledDensity) {
                FlickTheme(largeText = false, useDynamicColor = ecoCfg.dynamicColorEnabled) {
                    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF0A0F1A)) {
                        FaserfOverlayHost(
                            activity = this,
                            ecoOverlay = activeOverlay,
                            ecosystem = ecosystem,
                            ecoCfg = ecoCfg,
                            tuning = tuning,
                            djHandler = djHandler,
                            openAndroid = { target ->
                                runCatching { startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                    .onFailure { FaserfLogger.w("VirtualAppHost", "Failed opening intent", it) }
                            },
                            onSelectTab = { tab ->
                                startActivity(Intent(this, MainActivity::class.java).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                    putExtra("select_tab", tab.name)
                                })
                                finish()
                            },
                            onResetDefaultLayout = {
                                PhoneWorkspaceStore.clearDisk(this@VirtualAppHostActivity)
                                PhoneLauncherPrefsStore.get(this@VirtualAppHostActivity).resetToDefaults()
                                toastMsg("Home layout reset to default")
                            },
                            onTriggerBackup = {
                                djScope.launch {
                                    val res = EcosystemGlueHelpers.exportAndUploadPhoneBackup(this@VirtualAppHostActivity, ecosystem)
                                    toastMsg(res.fold({ "Backup uploaded ($it)" }, { "Backup failed: ${it.message}" }))
                                }
                            },
                            onTriggerRestore = {
                                djScope.launch {
                                    val res = EcosystemGlueHelpers.downloadAndRestorePhoneBackup(this@VirtualAppHostActivity, ecosystem)
                                    toastMsg(res.fold({ it }, { "Restore failed: ${it.message}" }))
                                }
                            },
                            onMessage = toastMsg,
                            updateController = app.runtime.updates,
                        )
                        if (showSubAppInfo) {
                            val manifest = VirtualAppRegistry.findById(currentSurfaceId)
                            if (manifest != null) {
                                val enriched = AliasIconManager.manifestWithResources(manifest)
                                val aliasEnabled = AliasIconManager.isAliasEnabled(
                                    this@VirtualAppHostActivity,
                                    manifest.id,
                                    defaultValue = manifest.defaultAliasEnabled(isTv),
                                )
                                VirtualAppSubAppInfoSheet(
                                    manifest = enriched,
                                    isTv = isTv,
                                    aliasEnabled = aliasEnabled,
                                    onToggleAlias = { enabled ->
                                        AliasIconManager.setAliasEnabled(this@VirtualAppHostActivity, manifest.id, enabled)
                                        toastMsg(if (enabled) "${manifest.title} shown in app drawer" else "${manifest.title} hidden from app drawer")
                                    },
                                    onPinShortcut = {
                                        val ok = AliasIconManager.shortcutBridge(this@VirtualAppHostActivity).requestPinShortcut(enriched)
                                        toastMsg(if (ok) "Pinned ${manifest.title}" else "Pinned shortcuts not supported")
                                    },
                                    onClearCache = {
                                        VirtualAppNotificationRegistry.clearBadge(manifest.id)
                                        toastMsg("Cleared state for ${manifest.title}")
                                    },
                                    onDismiss = { showSubAppInfo = false },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val surfaceId = resolveSurfaceId(intent)
        val sectionId = intent.getStringExtra(EXTRA_SECTION)
        applyActiveSurface(surfaceId, sectionId, intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        VirtualAppTaskLauncher.saveState(outState, currentSurfaceId, currentSectionId)
    }

    private fun applyActiveSurface(surfaceId: String, sectionId: String?, targetIntent: Intent?) {
        val canonicalId = VirtualAppRegistry.findById(surfaceId)?.id ?: surfaceId
        currentSurfaceId = surfaceId
        currentSectionId = sectionId
        currentIntentState = targetIntent
        LauncherAppFunctionsBridge.setLocusContext(this, "locus:vapp_$canonicalId")
        VirtualAppNotificationRegistry.clearBadge(canonicalId)
        Android18PlatformCompat.requestHighRefreshSpringBurst(window?.decorView, targetFps = 120f)
        applyTaskDescription(surfaceId)
    }

    private fun resolveSurfaceId(intent: Intent?): String {
        val fromUri = intent?.data?.takeIf { it.scheme.equals(SCHEME, ignoreCase = true) }?.host
        if (!fromUri.isNullOrBlank()) return fromUri.trim().lowercase()
        val fromExtra = intent?.getStringExtra(EXTRA_SURFACE) ?: intent?.getStringExtra(AliasIconManager.EXTRA_START_SURFACE)
        if (!fromExtra.isNullOrBlank()) return fromExtra.trim().lowercase()
        val fromMeta = intent?.component?.let { cmp ->
            runCatching {
                packageManager.getActivityInfo(cmp, PackageManager.GET_META_DATA)
                    .metaData?.getString(AliasIconManager.EXTRA_START_SURFACE)
            }.getOrNull()
        }
        if (!fromMeta.isNullOrBlank()) return fromMeta.trim().lowercase()
        return VirtualAppRegistry.CORE_SETTINGS
    }

    private fun applyTaskDescription(rawId: String) {
        val manifest = VirtualAppRegistry.findById(rawId)
        val label = when (rawId.lowercase()) {
            "pc-remote", "pc_remote", "pcremote", "windows-remote", "windows_remote" -> "PC Remote"
            "notification_blocker", "notif_blocker" -> "Notification Blocker"
            "private_dns", "privatedns", "dns" -> "Private DNS"
            "issue_reporter", "diagnostics" -> "Issue Reporter"
            "nexscore" -> "NexScore"
            else -> manifest?.title ?: getString(R.string.app_name)
        }
        val iconRes = AliasIconManager.iconResFor(rawId)
        val accentColor = manifest?.accentColorArgb ?: 0xFF0F172A.toInt()
        runCatching {
            setTaskDescription(VirtualAppTaskLauncher.buildTaskDescription(this, label, iconRes, accentColor))
        }.onFailure { FaserfLogger.d("VirtualAppHost", "TaskDescription update skipped: ${it.message}") }
    }

    fun openSubAppInfo() {
        showSubAppInfo = true
    }

    companion object {
        const val SCHEME = VirtualAppTaskLauncher.SCHEME
        const val EXTRA_SURFACE = VirtualAppTaskLauncher.EXTRA_SURFACE
        const val EXTRA_SECTION = VirtualAppTaskLauncher.EXTRA_SECTION

        /**
         * Launches any Virtual App surface as its own deduplicated document task in Android Recents.
         */
        fun launch(
            context: Context,
            surfaceId: String,
            sectionId: String? = null,
            preferFreeform: Boolean = false,
        ): Boolean = VirtualAppTaskLauncher.launch(
            context = context,
            hostActivityClass = VirtualAppHostActivity::class.java,
            surfaceId = surfaceId,
            sectionId = sectionId,
            preferFreeform = preferFreeform,
        )

        private fun overlayForSurface(
            rawId: String,
            sectionId: String?,
            intent: Intent?,
        ): EcosystemOverlay = when (rawId.lowercase()) {
            VirtualAppRegistry.CORE_MUSIC -> EcosystemOverlay.Music
            VirtualAppRegistry.CORE_SHORTS, "shorts", "shorts_hub", "reels" -> EcosystemOverlay.Shorts()
            VirtualAppRegistry.CORE_MEDIA -> EcosystemOverlay.Media()
            VirtualAppRegistry.CORE_CINEMA, "media_hub", "mediahub" -> EcosystemOverlay.Media(initialTab = "cinema")
            VirtualAppRegistry.CORE_VIDEO, "video" -> EcosystemOverlay.Media(initialTab = "videos")
            VirtualAppRegistry.CORE_TV_REMOTE, "remote" -> EcosystemOverlay.TvRemote
            "pc-remote", "pc_remote", "pcremote", "windows-remote", "windows_remote" -> EcosystemOverlay.PcRemote(
                host = intent?.getStringExtra("host"),
            )
            VirtualAppRegistry.CORE_HERMES -> EcosystemOverlay.HermesAgent
            VirtualAppRegistry.CORE_SETTINGS, "central_settings", "launcher_settings" ->
                EcosystemOverlay.LauncherSettings(sectionId ?: intent?.getStringExtra(EXTRA_SECTION))
            "store", "plugins", "plugin_store", "integrations" -> EcosystemOverlay.StoreAndPlugins()
            "streaming_hub", "streaming" -> EcosystemOverlay.Media(initialTab = "discover")
            "messaging_hub", "messaging", "messages" -> EcosystemOverlay.MessagingHub()
            "google_home", "googlehome" -> EcosystemOverlay.GoogleHome()
            VirtualAppRegistry.CORE_VIRTUAL_ANDROID, "virtual-android", "cloud_android", "cloud-android" ->
                EcosystemOverlay.VirtualAndroid(
                    initialPackage = intent?.getStringExtra("pkg"),
                    initialTab = intent?.getStringExtra("tab"),
                )
            "agents", "agy", "antigravity", "agy_headless", "coding_fleet" -> EcosystemOverlay.Agents()
            "notification_blocker", "notif_blocker" -> EcosystemOverlay.NotificationBlocker
            "ai_notifications", "ai-notifications", "notif_hub", "notification_hub" -> EcosystemOverlay.AiNotificationHub()
            "private_dns", "privatedns", "dns" -> EcosystemOverlay.PrivateDns
            "issue_reporter", "diagnostics" -> EcosystemOverlay.IssueReporter
            "updates", "fleet_updates" -> EcosystemOverlay.Updates
            "nexscore" -> EcosystemOverlay.NexScore(
                initialGameId = intent?.getStringExtra("game"),
                initialRoomCode = intent?.getStringExtra("room"),
            )
            else -> EcosystemOverlay.VirtualApp(rawId)
        }
    }
}
