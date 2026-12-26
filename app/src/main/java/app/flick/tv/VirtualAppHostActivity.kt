// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.flick.tv.home.HermesDjHandler
import app.flick.tv.home.LauncherTab
import app.flick.tv.phone.PhoneLauncherPrefsStore
import app.flick.tv.phone.PhoneWorkspaceStore
import app.flick.tv.ui.theme.FlickTheme
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.platform.Android18PlatformCompat
import de.faserf.feature.pixelai.LauncherAppFunctionsBridge
import de.faserf.virtualapps.VirtualAppRegistry

/**
 * Standalone multi-document Activity that elevates every Virtual App (Music Hub, Cinema,
 * TV Remote, Hermes, Messaging Hub, Streaming Hub, Google Home, Store, Settings, etc.)
 * to a first-class Android app with its own Recents card, icon, label, accent color,
 * and independent back stack.
 */
class VirtualAppHostActivity : ComponentActivity() {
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

        val surfaceId = resolveSurfaceId(intent)
        LauncherAppFunctionsBridge.setLocusContext(this, "locus:vapp_$surfaceId")
        val meta = VirtualAppMeta.forSurface(this, surfaceId)
        applyTaskDescription(meta)

        val app = application as FlickApplication
        val ecosystem = app.ecosystem
        val overlay = VirtualAppMeta.overlayForSurface(surfaceId, intent)
        val toastMsg: (String) -> Unit = { msg -> android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show() }

        setContent {
            val ecoCfg by ecosystem.configStore.state.collectAsState()
            val tuning by ecosystem.tuning.state.collectAsState()
            val djScope = rememberCoroutineScope()
            val djHandler = androidx.compose.runtime.remember(djScope) {
                HermesDjHandler(djScope, ecosystem.configStore, ecosystem.tuning, { ecosystem.playbackController }, {}, toastMsg)
            }
            val baseDensity = androidx.compose.ui.platform.LocalDensity.current
            val scaledDensity = androidx.compose.runtime.remember(baseDensity, tuning.uiTextScale) {
                androidx.compose.ui.unit.Density(baseDensity.density, baseDensity.fontScale * tuning.uiTextScale.coerceIn(0.8f, 1.6f))
            }
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides scaledDensity) {
            FlickTheme(largeText = false, useDynamicColor = ecoCfg.dynamicColorEnabled) {
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF0A0F1A)) {
                    FaserfOverlayHost(
                        activity = this,
                        ecoOverlay = overlay,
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
                }
            }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val surfaceId = resolveSurfaceId(intent)
        LauncherAppFunctionsBridge.setLocusContext(this, "locus:vapp_$surfaceId")
        applyTaskDescription(VirtualAppMeta.forSurface(this, surfaceId))
    }

    override fun finish() {
        super.finish()
    }

    private fun resolveSurfaceId(intent: Intent?): String {
        val dataHost = intent?.data?.takeIf { it.scheme.equals(SCHEME, ignoreCase = true) }?.host
        return dataHost?.takeIf { it.isNotBlank() }
            ?: intent?.getStringExtra(EXTRA_SURFACE)?.takeIf { it.isNotBlank() }
            ?: VirtualAppRegistry.CORE_SETTINGS
    }

    private fun applyTaskDescription(meta: VirtualAppMeta) {
        runCatching {
            val taskDesc = if (Build.VERSION.SDK_INT >= 33) {
                ActivityManager.TaskDescription.Builder()
                    .setLabel(meta.label)
                    .setIcon(meta.iconRes)
                    .setPrimaryColor(meta.accentColor)
                    .build()
            } else {
                val bmp = BitmapFactory.decodeResource(resources, meta.iconRes)
                @Suppress("DEPRECATION")
                ActivityManager.TaskDescription(meta.label, bmp, meta.accentColor)
            }
            setTaskDescription(taskDesc)
        }.onFailure { FaserfLogger.d("VirtualAppHost", "TaskDescription update skipped: ${it.message}") }
    }

    companion object {
        const val SCHEME = "faserf-vapp"
        const val EXTRA_SURFACE = "faserf.vapp.surface"
        const val EXTRA_SECTION = "faserf.vapp.section"

        /**
         * Launches any Virtual App surface as its own standalone document task in Android Recents.
         */
        fun launch(
            context: Context,
            surfaceId: String,
            sectionId: String? = null,
        ): Boolean {
            val normalized = surfaceId.trim().lowercase().ifBlank { return false }
            val intent = Intent(context, VirtualAppHostActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = Uri.parse("$SCHEME://$normalized")
                putExtra(EXTRA_SURFACE, normalized)
                if (!sectionId.isNullOrBlank()) putExtra(EXTRA_SECTION, sectionId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return runCatching {
                context.startActivity(intent)
                true
            }.onFailure {
                FaserfLogger.w("VirtualAppHost", "Failed launching virtual app $normalized", it)
            }.getOrDefault(false)
        }
    }
}

private data class VirtualAppMeta(
    val label: String,
    val iconRes: Int,
    val accentColor: Int,
) {
    companion object {
        fun forSurface(context: Context, rawId: String): VirtualAppMeta = when (rawId.lowercase()) {
            VirtualAppRegistry.CORE_MUSIC -> VirtualAppMeta("Music", R.drawable.ic_virtual_music, 0xFF064E3B.toInt())
            VirtualAppRegistry.CORE_SHORTS, "shorts", "shorts_hub", "reels" -> VirtualAppMeta("Shorts", R.drawable.ic_virtual_shorts, 0xFF4C0519.toInt())
            VirtualAppRegistry.CORE_MEDIA, VirtualAppRegistry.CORE_CINEMA, "media_hub", "mediahub" -> VirtualAppMeta("Media", R.drawable.ic_virtual_cinema, 0xFF1E1B4B.toInt())
            VirtualAppRegistry.CORE_VIDEO, "video" -> VirtualAppMeta("Media", R.drawable.ic_virtual_cinema, 0xFF1E1B4B.toInt())
            VirtualAppRegistry.CORE_TV_REMOTE, "remote" -> VirtualAppMeta("Remote", R.drawable.ic_virtual_remote, 0xFF083344.toInt())
            "pc-remote", "pc_remote", "pcremote", "windows-remote", "windows_remote" -> VirtualAppMeta("PC Remote", R.drawable.ic_virtual_remote, 0xFF0C4A6E.toInt())
            VirtualAppRegistry.CORE_HERMES -> VirtualAppMeta("Hermes", R.drawable.ic_virtual_hermes, 0xFF1E3A8A.toInt())
            "store", "plugin_store" -> VirtualAppMeta("Store", R.drawable.ic_virtual_store, 0xFF172554.toInt())
            "plugins", "integrations" -> VirtualAppMeta("Plugins", R.drawable.ic_virtual_integrations, 0xFF115E59.toInt())
            "streaming_hub", "streaming" -> VirtualAppMeta("Media", R.drawable.ic_virtual_cinema, 0xFF1E1B4B.toInt())
            "messaging_hub", "messaging", "messages" -> VirtualAppMeta("Messages", R.drawable.ic_virtual_messaging, 0xFF0C4A6E.toInt())
            "google_home", "googlehome" -> VirtualAppMeta("Google Home", R.drawable.ic_virtual_google_home, 0xFF1E3A8A.toInt())
            VirtualAppRegistry.CORE_VIRTUAL_ANDROID, "virtual-android", "cloud_android", "cloud-android" ->
                VirtualAppMeta("Virtual Android", R.drawable.ic_virtual_android, 0xFF1E3A8A.toInt())
            "agents", "agy", "antigravity", "agy_headless", "coding_fleet" -> VirtualAppMeta("Antigravity", R.drawable.ic_virtual_agents, 0xFF151924.toInt())
            "notification_blocker", "notif_blocker" -> VirtualAppMeta("Notification Blocker", R.drawable.ic_virtual_settings, 0xFF0F172A.toInt())
            "private_dns", "privatedns", "dns" -> VirtualAppMeta("Private DNS", R.drawable.ic_virtual_settings, 0xFF0F172A.toInt())
            "issue_reporter", "diagnostics" -> VirtualAppMeta("Issue Reporter", R.drawable.ic_virtual_settings, 0xFF0F172A.toInt())
            "updates", "fleet_updates" -> VirtualAppMeta("Updates", R.drawable.ic_virtual_updates, 0xFF14532D.toInt())
            "nexscore" -> VirtualAppMeta("NexScore", R.drawable.ic_virtual_integrations, 0xFF312E81.toInt())
            else -> VirtualAppMeta(
                VirtualAppRegistry.findById(rawId)?.title ?: context.getString(R.string.app_name),
                R.drawable.ic_virtual_hermes,
                0xFF0F172A.toInt(),
            )
        }

        fun overlayForSurface(rawId: String, intent: Intent?): EcosystemOverlay = when (rawId.lowercase()) {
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
                EcosystemOverlay.LauncherSettings(intent?.getStringExtra(VirtualAppHostActivity.EXTRA_SECTION))
            "store", "plugins", "plugin_store" -> EcosystemOverlay.StoreAndPlugins()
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
