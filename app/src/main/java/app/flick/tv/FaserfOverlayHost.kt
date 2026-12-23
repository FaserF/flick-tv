// SPDX-License-Identifier: MIT
package app.flick.tv

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import app.flick.tv.home.LauncherTab
import app.flick.tv.settings.UnifiedFaserfSettingsHost
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.TuningConfig

/**
 * Extracted overlay router keeping `MainActivity.kt` compact and routing all Settings,
 * Virtual Apps, Remote Control, Media Hub, and Hermes surfaces uniformly.
 */
@Composable
internal fun FaserfOverlayHost(
    activity: Activity,
    ecoOverlay: EcosystemOverlay,
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    tuning: TuningConfig,
    djHandler: app.flick.tv.home.HermesDjHandler,
    openAndroid: (Intent) -> Unit,
    onSelectTab: (LauncherTab) -> Unit,
    onResetDefaultLayout: () -> Unit,
    onTriggerBackup: () -> Unit,
    onTriggerRestore: () -> Unit,
    onMessage: (String) -> Unit,
    pendingMusicAiMood: String = "",
    onMusicAiMoodConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val dismissOverlay: () -> Unit = {
        val standalone = ecosystem.launchedStandalone
        ecosystem.closeOverlay()
        if (standalone) activity.finish()
    }
    val openDocsUrl: (String) -> Unit = { url ->
        if (url.startsWith("faserf-app://")) {
            val id = url.removePrefix("faserf-app://").trim('/')
            ecosystem.openSurfaceById(id, standalone = false)
        } else {
            runCatching {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { FaserfLogger.w("OverlayHost", "Failed opening docs URL $url", it) }
        }
    }

    when (ecoOverlay) {
        EcosystemOverlay.LauncherThreeWay,
        EcosystemOverlay.LauncherSettings,
        -> {
            val ambiStatus = remember(tuning.ambilightEnabled, tuning.ambilightProfile, ecosystem.ambilight) {
                val st = ecosystem.ambilightStatus()
                val ctrl = st.optString("controller", "Idle / HA Controlled")
                "$ctrl · ${st.optInt("budget_used")}/${st.optInt("budget_daily")}"
            }
            UnifiedFaserfSettingsHost(
                configStore = ecosystem.configStore,
                tuningStore = ecosystem.tuning,
                ambilightStatusText = ambiStatus,
                openIntent = openAndroid,
                onOpenCoreSettings = { ecosystem.closeOverlay(); onSelectTab(LauncherTab.ForYou) },
                onOpenRemote = { ecosystem.openOverlay(EcosystemOverlay.TvRemote) },
                onOpenMediaHub = { ecosystem.openOverlay(EcosystemOverlay.MediaHub) },
                onOpenHermes = { ecosystem.openOverlay(EcosystemOverlay.HermesAgent) },
                onOpenQrLogin = { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
                onOpenUpdates = { ecosystem.openOverlay(EcosystemOverlay.Updates) },
                onOpenScreensaverSettings = { openAndroid(Intent(Settings.ACTION_DREAM_SETTINGS)) },
                onResetDefaultLayout = onResetDefaultLayout,
                onTriggerBackup = onTriggerBackup,
                onTriggerRestore = onTriggerRestore,
                onAmbilightCalibrate = { ecosystem.triggerAmbilightCalibrate() },
                onAmbilightRestore = { ecosystem.triggerAmbilightRestore() },
                onOpenDocsUrl = openDocsUrl,
                onMessage = onMessage,
                onExit = dismissOverlay,
            )
        }
        EcosystemOverlay.HermesAgent -> {
            BackHandler { dismissOverlay() }
            de.faserf.hermesjarvis.suite.HermesSuperAppScreen(
                configStore = ecosystem.configStore,
                onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings) },
                isFullFleet = BuildConfig.FULL_FLEET,
                onOpenCoreSurface = { id -> ecosystem.openSurfaceById(id, standalone = false) },
                onExitHost = dismissOverlay,
                sharedDomainClient = ecosystem.hermesDomainClient,
            )
        }
        is EcosystemOverlay.VirtualApp -> {
            BackHandler { dismissOverlay() }
            de.faserf.hermesjarvis.suite.HermesSuperAppScreen(
                configStore = ecosystem.configStore,
                onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings) },
                initialVirtualAppId = ecoOverlay.appId,
                isFullFleet = BuildConfig.FULL_FLEET,
                onOpenCoreSurface = { id -> ecosystem.openSurfaceById(id, standalone = false) },
                onExitHost = dismissOverlay,
                sharedDomainClient = ecosystem.hermesDomainClient,
            )
        }
        EcosystemOverlay.Cinema,
        EcosystemOverlay.Music,
        EcosystemOverlay.Video,
        EcosystemOverlay.MediaHub -> {
            if (ecoCfg.mediaHubNativeEnabled) {
                BackHandler { dismissOverlay() }
                de.faserf.mediahub.tv.MusicAudioTvScreen(
                    controller = ecosystem.playbackController,
                    onBackHome = dismissOverlay,
                    onOpenQrLogin = { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
                    configStore = ecosystem.configStore,
                    onOpenSpotify = { q -> app.flick.tv.home.routeMusicQueryNatively(ecosystem.playbackController, q) { ecosystem.openOverlay(EcosystemOverlay.Music) } },
                    initialAiMood = pendingMusicAiMood,
                    onAiMoodConsumed = onMusicAiMoodConsumed,
                )
            } else {
                de.faserf.mediahub.MediaHubEcosystemScreen(
                    configStore = ecosystem.configStore,
                    onPlayStream = { _, streamUrl ->
                        app.flick.tv.home.openExternalVideo(context, ecosystem.configStore, streamUrl, onMessage)
                    },
                    onBack = dismissOverlay,
                    videoPlayerMode = ecoCfg.mediaHubVideoPlayerMode,
                    onOpenExternalVideo = { _, streamUrl ->
                        app.flick.tv.home.openExternalVideo(context, ecosystem.configStore, streamUrl, onMessage)
                    },
                    controller = ecosystem.playbackController,
                )
            }
        }
        EcosystemOverlay.QrSsoLogin -> app.flick.tv.home.QrSsoLoginDialog(
            configStore = ecosystem.configStore,
            onAuthenticated = { user -> onMessage("Signed in as $user") },
            onDismiss = dismissOverlay,
        )
        EcosystemOverlay.SetupWizard -> app.flick.tv.home.SetupWizardDialog(
            configStore = ecosystem.configStore,
            onOpenQrLogin = { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
            onRestoreBackup = { onMessage("Checking latest Media Hub backup...") },
            onFinish = dismissOverlay,
        )
        EcosystemOverlay.TvRemote -> de.faserf.launcherux.TvRemoteScreen(
            configStore = ecosystem.configStore,
            onSendRemote = { payload -> de.faserf.hamqtt.HaMqttBridgeService.publishToPairedTv("remote/command", payload.toString()) },
            onSendMedia = { payload -> de.faserf.hamqtt.HaMqttBridgeService.publishToPairedTv("media_player/command", payload.toString()) },
            onBack = dismissOverlay,
        )
        EcosystemOverlay.Updates -> {
            val scope = rememberCoroutineScope()
            val fleet = de.faserf.hamqtt.HaMqttBridgeService.fleetUpdaterOrNull()
            val items by (fleet?.allItems ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList()) }).collectAsState()
            val checking by (fleet?.isChecking ?: remember { kotlinx.coroutines.flow.MutableStateFlow(false) }).collectAsState()
            val morpheRun by (fleet?.morpheLastRun ?: remember { kotlinx.coroutines.flow.MutableStateFlow(null) }).collectAsState()
            val installedApps = remember(fleet) { fleet?.installedAppSummaries().orEmpty() }
            LaunchedEffect(fleet) {
                if (fleet != null && items.isEmpty()) fleet.checkAll()
            }
            de.faserf.updater.ui.CentralizedUpdateScreen(
                items = items,
                localDeviceId = ecoCfg.deviceId,
                isChecking = checking,
                morpheConfigured = ecoCfg.morpheConfigured,
                morpheLastRun = morpheRun,
                installedApps = installedApps,
                onBack = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings) },
                onCheckAll = { scope.launch { fleet?.checkAll() } },
                onUpdateItem = { item -> scope.launch { fleet?.runUpdate(item) } },
                onCancelItem = { onMessage("Cancellation requested") },
                onSkipItem = { item -> scope.launch { fleet?.haClient?.callUpdateService("skip", item.id) } },
                onUpdateAll = { pending -> scope.launch { pending.forEach { fleet?.runUpdate(it) } } },
                onTriggerMorpheRebuild = { scope.launch { fleet?.triggerMorpheRebuild(); onMessage("Morphe rebuild triggered") } },
                onAddCustomSource = { src ->
                    fleet?.addAndSyncCustomSource(src)
                    scope.launch { fleet?.checkAll() }
                    onMessage("Added ${src.name} and synced across fleet")
                },
                onOpenUrl = openDocsUrl,
            )
        }
        EcosystemOverlay.PrivateDns -> {
            BackHandler { dismissOverlay() }
            de.faserf.feature.privatedns.PrivateDnsScreen(
                defaultCustomHostname = ecoCfg.shieldDnsDotHost,
            )
        }
        EcosystemOverlay.IntegrationsHub -> {
            BackHandler { dismissOverlay() }
            de.faserf.integrations.IntegrationsHubScreen(
                configStore = ecosystem.configStore,
            )
        }
        EcosystemOverlay.Tailscale -> {
            BackHandler { dismissOverlay() }
            de.faserf.integrations.tailscale.TailscaleScreen(
                apiBaseUrl = ecoCfg.tailscaleApiUrl,
                apiKey = ecoCfg.tailscaleApiKey,
            )
        }
        EcosystemOverlay.DbfDepartures -> {
            BackHandler { dismissOverlay() }
            val firstStation = ecoCfg.dbfFavoriteStations.split(",").map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
            de.faserf.integrations.dbf.DbfDeparturesScreen(
                baseUrl = ecoCfg.dbfBaseUrl,
                station = firstStation,
            )
        }
        EcosystemOverlay.None -> Unit
    }
}
