// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis.suite

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.PredictiveBackHandler
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.stage.FaserfGlassAmbientStage
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.ecosystem.hermes.HermesCapabilities
import de.faserf.ecosystem.hermes.HermesDomainClient
import de.faserf.ecosystem.hermes.HermesHubClient
import de.faserf.ecosystem.hermes.HermesOfflineCache
import de.faserf.hermes.apps.HermesVirtualAppEnv
import de.faserf.hermes.apps.HermesVirtualAppId
import de.faserf.hermes.apps.HermesVirtualAppRouter
import de.faserf.virtualapps.VirtualAppRegistry
import de.faserf.virtualapps.VirtualAppShortcutBridge
import de.faserf.virtualapps.VirtualAppsHubGrid
import java.io.File
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Adaptive TV + Phone workspace hosting the universal [VirtualAppsHubGrid] and all
 * 13 interactive native Hermes Virtual Apps via [HermesVirtualAppRouter].
 * Enforces `0%` idle background drain via [HermesEnergyPolicy].
 */
@Composable
fun HermesSuperAppScreen(
    configStore: EcosystemConfigStore,
    onOpenSettings: () -> Unit,
    onConfigureSection: ((String) -> Unit)? = null,
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
    initialVirtualAppId: String? = null,
    isFullFleet: Boolean = false,
    onOpenCoreSurface: ((String) -> Unit)? = null,
    onExitHost: (() -> Unit)? = null,
    sharedDomainClient: HermesDomainClient? = null,
) {
    val context = LocalContext.current
    val cfg = configStore.current
    val isTv = remember(cfg.formFactorOverride) { !DeviceModeHelper.isPhoneMode(context, cfg.formFactorOverride) }
    val domainClient = sharedDomainClient ?: remember(cfg.hermesHubUrl, cfg.hermesUrl, cfg.hermesToken) {
        val hub = HermesHubClient(
            baseUrlProvider = { configStore.current.hermesHubUrl.ifBlank { configStore.current.hermesUrl } },
            tokenProvider = { configStore.current.hermesToken },
        )
        val cache = HermesOfflineCache(File(context.filesDir, "hermes_domain_cache.json"))
        HermesDomainClient(hub = hub, cache = cache)
    }
    val shortcutBridge = remember(context) {
        VirtualAppShortcutBridge(context = context, hostPackage = context.packageName)
    }

    val UNIFIED_AGY_IDS = remember { setOf("agy_headless", "coding_fleet", "agents", "agy", "antigravity") }
    LaunchedEffect(initialVirtualAppId) {
        val clean = initialVirtualAppId?.trim()?.lowercase()
        if (clean != null && clean in UNIFIED_AGY_IDS && onOpenCoreSurface != null) {
            onOpenCoreSurface("agents")
        }
    }
    var activeAppId by remember(initialVirtualAppId) {
        mutableStateOf(
            initialVirtualAppId?.takeIf {
                val clean = it.trim().lowercase()
                clean !in UNIFIED_AGY_IDS && (it == "remote_devices" || it == "phone_link" || HermesVirtualAppId.fromId(it) != null)
            },
        )
    }
    var capabilities by remember { mutableStateOf(domainClient.peekCapabilities() ?: HermesCapabilities()) }
    var isSyncing by remember { mutableStateOf(false) }
    var isOnline by remember { mutableStateOf(cfg.hermesConfigured || cfg.hermesHubUrl.isNotBlank()) }
    var pendingOutbox by remember { mutableIntStateOf(domainClient.hub.pendingOfflineCount()) }

    LaunchedEffect(onBindFocusAction) {
        onBindFocusAction?.invoke { activeAppId = null }
    }

    LaunchedEffect(domainClient) {
        isSyncing = true
        val res = domainClient.getCapabilities()
        capabilities = res.data
        isOnline = !res.fromCache
        isSyncing = false
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            background = M3ExpressiveTokens.SurfaceBase,
            surface = M3ExpressiveTokens.SurfaceContainerLow,
            surfaceVariant = M3ExpressiveTokens.SurfaceContainer,
            secondaryContainer = M3ExpressiveTokens.SurfaceContainerHigh,
            onSecondaryContainer = M3ExpressiveTokens.OnSurface,
            primary = FaserfDarkColors.Info,
            onBackground = M3ExpressiveTokens.OnSurface,
            onSurface = M3ExpressiveTokens.OnSurface,
            onSurfaceVariant = M3ExpressiveTokens.OnSurfaceSubtle,
        ),
    ) {
        Surface(color = Color.Transparent, modifier = Modifier.fillMaxSize()) {
            FaserfGlassAmbientStage(
                modifier = Modifier.fillMaxSize(),
                accentPrimary = FaserfEcoAccents.App.accent,
                accentSecondary = M3ExpressiveTokens.AccentPrimary,
            ) {
            val currentApp = activeAppId
            if (currentApp != null) {
                PredictiveBackHandler(enabled = true) { progressFlow ->
                    try {
                        progressFlow.collect { }
                        if (initialVirtualAppId != null && onExitHost != null) onExitHost()
                        else activeAppId = null
                    } catch (_: CancellationException) {
                        // Gesture cancelled; remain inside virtual app.
                    }
                }
                val env = remember(domainClient, capabilities, isTv, isOnline, pendingOutbox) {
                    HermesVirtualAppEnv(
                        client = domainClient,
                        capabilities = capabilities,
                        isTv = isTv,
                        glassTier = if (isTv) FaserfGlassTier.TV_TONAL_GLASS else FaserfGlassTier.FROST_BLUR,
                        isOnline = isOnline,
                        pendingOutboxCount = pendingOutbox,
                        onBack = {
                            if (initialVirtualAppId != null && onExitHost != null) onExitHost()
                            else activeAppId = null
                        },
                        onOutboxChanged = { pendingOutbox = it },
                        onPinShortcut = { appId, title, _ ->
                            val manifest = VirtualAppRegistry.findById(appId)
                            if (manifest != null) {
                                shortcutBridge.requestPinShortcut(manifest)
                            } else {
                                FaserfLogger.i("HermesSuperApp", "Pin shortcut requested for custom panel '$title'")
                            }
                        },
                        onOpenExternalUrl = { url, _ ->
                            runCatching {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(intent)
                            }.onFailure {
                                FaserfLogger.w("HermesSuperApp", "Failed opening URL $url", it)
                            }
                        },
                    )
                }
                if (currentApp == "remote_devices" || currentApp == "phone_link") {
                    de.faserf.hermesjarvis.phonelink.PhoneLinkCompanionScreen(
                        onBack = {
                            if (initialVirtualAppId != null && onExitHost != null) onExitHost()
                            else activeAppId = null
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else if (currentApp == de.faserf.hermes.apps.HermesVirtualAppId.AUTOMATIONS.id) {
                    de.faserf.hermes.apps.AutomationsApp(
                        env = env,
                        isFullFleet = isFullFleet,
                        onTvAutoGrantAdb = { de.faserf.hamqtt.AutomationRuntimeBridge.autoGrantTvPermissions() },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    HermesVirtualAppRouter(
                        appId = currentApp,
                        env = env,
                        onOpenAntigravity = { onOpenCoreSurface?.invoke("agents") },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else {
                VirtualAppsHubGrid(
                    apps = VirtualAppRegistry.hermesDomainApps.filter { app ->
                        !cfg.hideUnavailableFeatures || de.faserf.common.FeatureAvailabilityResolver.forVirtualApp(cfg, app.id).available
                    },
                    availableCapabilities = capabilities.enabled,
                    isOnline = isOnline,
                    isTv = isTv,
                    title = "Hermes Apps",
                    isSyncing = isSyncing,
                    isAliasEnabled = { shortcutBridge.isAliasEnabled(it, isTv) },
                    onOpenApp = { manifest ->
                        val avail = de.faserf.common.FeatureAvailabilityResolver.forVirtualApp(cfg, manifest.id)
                        if (!avail.available && onConfigureSection != null) {
                            onConfigureSection(avail.settingsSectionId)
                        } else when (manifest.id) {
                            VirtualAppRegistry.CORE_SETTINGS -> onOpenSettings()
                            VirtualAppRegistry.CORE_TV_REMOTE,
                            VirtualAppRegistry.CORE_CINEMA,
                            VirtualAppRegistry.CORE_MUSIC,
                            VirtualAppRegistry.CORE_VIDEO,
                            VirtualAppRegistry.CORE_HERMES -> onOpenCoreSurface?.invoke(manifest.id)
                            "agy_headless", "coding_fleet", "agents", "agy", "antigravity" -> onOpenCoreSurface?.invoke("agents")
                            else -> activeAppId = manifest.id
                        }
                    },
                    onPinShortcut = { manifest -> shortcutBridge.requestPinShortcut(manifest) },
                    onToggleAlias = { manifest, enabled -> shortcutBridge.setAliasEnabled(manifest, enabled) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            }
        }
    }
}
