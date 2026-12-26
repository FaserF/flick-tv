// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.faserf.antigravity.ui.AgentsControlCenterScreen
import de.faserf.antigravity.ui.AgyHomeAlertPill
import de.faserf.antigravity.ui.AgyMinusOneCard
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.designsystem.agy.CompanionQuickAction
import de.faserf.designsystem.agy.TamagotchiCompanionOverlay
import de.faserf.hamqtt.LauncherNotificationListenerService
import java.util.Locale

internal const val AGY_COMPANION_PREFS = "agy_companion_prefs"

internal fun resolveEffectiveLang(ecoCfg: FaserfRuntimeConfig, systemLang: String = Locale.getDefault().language): String =
    ecoCfg.appLanguage.takeIf { it.isNotBlank() && !it.equals("system", ignoreCase = true) }
        ?: systemLang.ifBlank { "en" }

internal fun buildCompanionStatusSummary(
    runningCount: Int,
    attentionCount: Int,
    onlineCount: Int,
    totalNodes: Int,
    paseoWorkersCount: Int,
    hasPendingAlert: Boolean,
    configured: Boolean,
    musicPlaying: Boolean,
    cinemaPlaying: Boolean,
    de: Boolean,
): String {
    val active = runningCount + paseoWorkersCount
    return when {
        hasPendingAlert || attentionCount > 0 ->
            if (de) "Agent wartet auf Bestätigung" else "Agent needs your attention"
        active > 0 ->
            if (de) "$active Agent(en) aktiv · $onlineCount/$totalNodes online" else "$active agent(s) running · $onlineCount/$totalNodes online"
        cinemaPlaying ->
            if (de) "Kino-Modus aktiv" else "Cinema mode active"
        musicPlaying ->
            if (de) "Musik läuft" else "Music playing"
        configured && totalNodes > 0 ->
            if (de) "$onlineCount/$totalNodes Nodes bereit" else "$onlineCount/$totalNodes nodes ready"
        configured ->
            if (de) "Verbunden · tippe für Agenten" else "Connected · tap for agents"
        else ->
            if (de) "Home Assistant nicht eingerichtet" else "Not connected · local buddy mode"
    }
}

/**
 * Keeps `TvShellCoordinator`, `PixelPhoneShell`, and `FaserfOverlayHost` compact while
 * binding media playback context (music vibe / cinema DND + sleepy mood), alert pills,
 * and the opt-in global Tamagotchi companion overlay.
 */
@Composable
internal fun AgyCompanionHost(
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    isTv: Boolean,
    cinemaPlaying: Boolean,
    weatherCondition: String? = null,
    bottomClearanceDp: Dp = if (isTv) 24.dp else 180.dp,
    onOpenAi: (() -> Unit)? = null,
    onOpenSmartHome: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    onDisableCompanion: (() -> Unit)? = null,
    onOpenAgents: () -> Unit,
) {
    // Early return BEFORE touching ecosystem.agyController so disabled plugin avoids Keystore/client boot.
    if (!ecoCfg.agyPluginEnabled && !ecoCfg.agyGlobalCompanionEnabled) return

    val context = LocalContext.current
    val controller = ecosystem.agyController
    val agyState by controller.state.collectAsStateWithLifecycle()
    val mediaState by ecosystem.playbackController.uiState.collectAsStateWithLifecycle()
    val sysMedia by LauncherNotificationListenerService.media.collectAsStateWithLifecycle()
    val musicPlaying = mediaState.isPlaying || sysMedia.state == "playing"

    LaunchedEffect(musicPlaying, cinemaPlaying, weatherCondition, ecoCfg.agyPluginEnabled, ecoCfg.agyGlobalCompanionEnabled) {
        controller.startRealtimeListeners()
        controller.updateMediaContext(
            musicPlaying = musicPlaying,
            cinemaPlaying = cinemaPlaying,
            weatherCondition = weatherCondition,
        )
    }

    if (ecoCfg.agyGlobalCompanionEnabled) {
        val lang = resolveEffectiveLang(ecoCfg)
        val de = lang.startsWith("de", ignoreCase = true)
        val prefs = remember(context) { context.getSharedPreferences(AGY_COMPANION_PREFS, Context.MODE_PRIVATE) }
        var edgeRight by remember { mutableStateOf(prefs.getBoolean("edge_right", true)) }
        var vFraction by remember { mutableFloatStateOf(prefs.getFloat("vertical_fraction", 0f)) }
        var tucked by remember { mutableStateOf(prefs.getBoolean("tucked", false)) }

        val configured = controller.anyBackendConfigured(ecoCfg)
        val onlineCount = agyState.snapshot.instances.count { it.online || it.sleepingIdle }
        val statusSummary = buildCompanionStatusSummary(
            runningCount = agyState.snapshot.runningCount,
            attentionCount = agyState.snapshot.attentionCount,
            onlineCount = onlineCount,
            totalNodes = agyState.snapshot.instances.size,
            paseoWorkersCount = agyState.paseoWorkers.size,
            hasPendingAlert = agyState.pendingAlert != null,
            configured = configured,
            musicPlaying = musicPlaying,
            cinemaPlaying = cinemaPlaying,
            de = de,
        )
        val statusAlert = agyState.pendingAlert != null || agyState.snapshot.attentionCount > 0
        val quickActions = remember(de, onOpenAi, onOpenSmartHome, onOpenAgents) {
            buildList {
                if (onOpenAi != null) add(CompanionQuickAction("ai", if (de) "KI fragen" else "Ask AI", "ai", onOpenAi))
                add(CompanionQuickAction("agents", if (de) "Agenten" else "Agents", "agents", onOpenAgents))
                if (onOpenSmartHome != null) add(CompanionQuickAction("home", "Smart Home", "home", onOpenSmartHome))
            }
        }

        TamagotchiCompanionOverlay(
            soul = agyState.soul,
            isTv = isTv,
            menuOpen = agyState.companionMenuOpen,
            onToggleMenu = { controller.setCompanionMenuOpen(it) },
            onPet = { controller.petCompanion(lang) },
            onFeedCube = { controller.feedCodeCube(lang) },
            onEquipHat = { controller.equipHat(it) },
            onOpenWardrobe = {
                controller.setCompanionMenuOpen(false)
                controller.setWardrobeOpen(true)
                onOpenAgents()
            },
            onOpenAgents = onOpenAgents,
            season = agyState.season,
            weather = agyState.weather,
            lang = lang,
            quipOverride = agyState.aiQuip,
            bottomClearanceDp = bottomClearanceDp,
            initialEdgeRight = edgeRight,
            initialVerticalFraction = vFraction,
            initialTucked = tucked,
            onPositionChanged = { nextRight, nextFrac ->
                edgeRight = nextRight
                vFraction = nextFrac
                prefs.edit().putBoolean("edge_right", nextRight).putFloat("vertical_fraction", nextFrac).apply()
            },
            onTuckedChanged = { nextTucked ->
                tucked = nextTucked
                prefs.edit().putBoolean("tucked", nextTucked).apply()
            },
            statusSummary = statusSummary,
            statusAlert = statusAlert,
            quickActions = quickActions,
            onHideCompanion = onDisableCompanion,
            onOpenSettings = onOpenSettings,
        )
    }
}

@Composable
internal fun AgyConditionalAlertPill(
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    onClick: () -> Unit,
) {
    if (!ecoCfg.agyPluginEnabled) return
    val agyState by ecosystem.agyController.state.collectAsStateWithLifecycle()
    AgyHomeAlertPill(
        snapshot = agyState.snapshot,
        pendingAlert = agyState.pendingAlert,
        onClick = onClick,
    )
}

@Composable
internal fun AgyMinusOneCardHost(
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    onOpenAgents: () -> Unit,
) {
    if (!ecoCfg.agyPluginEnabled) return
    val agyState by ecosystem.agyController.state.collectAsStateWithLifecycle()
    AgyMinusOneCard(
        snapshot = agyState.snapshot,
        pendingAlert = agyState.pendingAlert,
        onOpenAgents = onOpenAgents,
        haConfigured = ecosystem.agyController.haConfigured(ecoCfg),
    )
}

@Composable
internal fun AgyControlCenterOverlay(
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    isTv: Boolean,
    onBack: (() -> Unit)?,
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
    isTabActive: Boolean = true,
) {
    val lang = resolveEffectiveLang(ecoCfg)
    AgentsControlCenterScreen(
        controller = ecosystem.agyController,
        ecoCfg = ecoCfg,
        isTv = isTv,
        lang = lang,
        onOpenHomeAssistantSetup = {
            ecosystem.pluginStoreController.selectPlugin("homeassistant")
            ecosystem.openOverlay(EcosystemOverlay.StoreAndPlugins(initialTab = "official"))
        },
        onBack = onBack,
        onBindFocusAction = onBindFocusAction,
        isTabActive = isTabActive,
    )
}
