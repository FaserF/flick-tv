// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity

import android.content.Context
import de.faserf.agy.client.AgyHubBridgeClient
import de.faserf.agy.client.HaAgyServiceClient
import de.faserf.agy.client.HaAgyWsClient
import de.faserf.agy.mascot.AgyOnboardingState
import de.faserf.agy.mascot.AgyOnboardingTips
import de.faserf.agy.mascot.MascotHat
import de.faserf.agy.mascot.TamagotchiSoulEngine
import de.faserf.agy.mascot.TamagotchiSoulState
import de.faserf.agy.mascot.ZeroGGreetings
import de.faserf.agy.mascot.ZeroGSeason
import de.faserf.agy.mascot.ZeroGTimeOfDay
import de.faserf.agy.mascot.ZeroGWeather
import de.faserf.agy.model.AgyAlertEvent
import de.faserf.agy.model.AgyChatMessage
import de.faserf.agy.model.AgyChatSession
import de.faserf.agy.model.AgyExecutionMode
import de.faserf.agy.model.AgyLocalAndroidStatus
import de.faserf.agy.model.AgyPaseoWorker
import de.faserf.agy.model.AgyRelayFallback
import de.faserf.agy.model.AgySnapshot
import de.faserf.agy.smart.AgySmartAction
import de.faserf.agy.smart.AgySmartSuggestions
import de.faserf.antigravity.android.AvfNodeController
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class AgyUiState(
    val snapshot: AgySnapshot = AgySnapshot(),
    val sessions: List<AgyChatSession> = emptyList(),
    val projects: List<String> = emptyList(),
    val selectedProject: String = "",
    val autoRouteNewTasks: Boolean = true,
    val executionMode: AgyExecutionMode = AgyExecutionMode.STANDARD,
    val relayFallback: AgyRelayFallback = AgyRelayFallback.OFF,
    val activeSessionId: String? = null,
    val selectedEntryId: String? = null,
    val messages: List<AgyChatMessage> = emptyList(),
    val paseoWorkers: List<AgyPaseoWorker> = emptyList(),
    val hubConnected: Boolean = false,
    val backendSource: String = "ha",
    val pendingAlert: AgyAlertEvent? = null,
    val toastMessage: String? = null,
    val localAndroidStatus: AgyLocalAndroidStatus = AgyLocalAndroidStatus(),
    val soul: TamagotchiSoulState = TamagotchiSoulState(),
    val onboarding: AgyOnboardingState = AgyOnboardingState(),
    val isLoading: Boolean = false,
    val isSending: Boolean = false,
    val error: String? = null,
    val musicPlaying: Boolean = false,
    val cinemaPlaying: Boolean = false,
    val companionMenuOpen: Boolean = false,
    val wardrobeOpen: Boolean = false,
    val weather: ZeroGWeather = ZeroGWeather.CLEAR,
    val season: ZeroGSeason = ZeroGGreetings.currentSeason(),
    val timeOfDay: ZeroGTimeOfDay = ZeroGGreetings.currentTimeOfDay(),
    val aiQuip: String? = null,
) {
    val activeNode get() = snapshot.instances.firstOrNull { it.entryId == selectedEntryId }
        ?: snapshot.instances.firstOrNull()
}

/**
 * Coordinates hybrid `ha-agy-headless` (primary WS/REST) + Hermes Hub fallback (`/api/agy/quotas`)
 * + Paseo/Code Agents (`/api/paseo/agents`), native Android 17 AVF control, Shared-Soul Tamagotchi
 * state sync, progressive onboarding tips, and Cinema/Video DND suppression.
 */
class AgyFeatureController(
    context: Context,
    private val configProvider: () -> FaserfRuntimeConfig,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    val wsClient: HaAgyWsClient = HaAgyWsClient(),
    val serviceClient: HaAgyServiceClient = HaAgyServiceClient(),
    val hubClient: AgyHubBridgeClient = AgyHubBridgeClient(),
    val avfController: AvfNodeController = AvfNodeController(context.applicationContext),
) {
    private val soulFile = File(context.applicationContext.filesDir, SOUL_FILE_NAME)
    private val tipsFile = File(context.applicationContext.filesDir, TIPS_FILE_NAME)
    private val _state = MutableStateFlow(AgyUiState(soul = loadSoul(), onboarding = loadOnboarding()))
    val state: StateFlow<AgyUiState> = _state.asStateFlow()

    @Volatile private var listenersStarted = false

    fun haConfigured(cfg: FaserfRuntimeConfig = configProvider()): Boolean =
        cfg.haUrl.isNotBlank() && cfg.haToken.isNotBlank()

    fun hubConfigured(cfg: FaserfRuntimeConfig = configProvider()): Boolean =
        resolveHubUrl(cfg).isNotBlank()

    fun anyBackendConfigured(cfg: FaserfRuntimeConfig = configProvider()): Boolean =
        haConfigured(cfg) || hubConfigured(cfg)

    private fun resolveHubUrl(cfg: FaserfRuntimeConfig): String =
        cfg.hermesHubUrl.ifBlank { cfg.hermesUrl }.trim()

    fun startRealtimeListeners() {
        if (listenersStarted) return
        listenersStarted = true
        scope.launch {
            wsClient.alerts.collect { alert ->
                val cfg = configProvider()
                val cur = _state.value
                _state.update { it.copy(pendingAlert = alert) }
                refreshMood()
                if (shouldEmitProactiveToast(cfg.agyProactiveAlertsEnabled, cur.cinemaPlaying)) {
                    _state.update { it.copy(toastMessage = "${alert.nodeName}: ${alert.title}") }
                }
            }
        }
        scope.launch { wsClient.remoteSoulJson.collect { mergeRemoteSoul(it) } }
        scope.launch { wsClient.fleetStateChanged.collect { if (anyBackendConfigured()) refreshSnapshot() } }
    }

    fun updateMediaContext(musicPlaying: Boolean, cinemaPlaying: Boolean, weatherCondition: String? = null) {
        val nextWeather = if (weatherCondition != null) ZeroGWeather.fromCondition(weatherCondition) else _state.value.weather
        _state.update { it.copy(musicPlaying = musicPlaying, cinemaPlaying = cinemaPlaying, weather = nextWeather, season = ZeroGGreetings.currentSeason(), timeOfDay = ZeroGGreetings.currentTimeOfDay()) }
        refreshMood()
    }

    fun clearToast() = _state.update { it.copy(toastMessage = null) }
    fun clearAlert() = _state.update { it.copy(pendingAlert = null) }
    fun setCompanionMenuOpen(open: Boolean) = _state.update { it.copy(companionMenuOpen = open) }
    fun setWardrobeOpen(open: Boolean) = _state.update { it.copy(wardrobeOpen = open) }
    fun selectProject(project: String) = _state.update { it.copy(selectedProject = project) }
    fun setAutoRouteNewTasks(enabled: Boolean) = _state.update { it.copy(autoRouteNewTasks = enabled) }
    fun setExecutionMode(mode: AgyExecutionMode) = _state.update { it.copy(executionMode = mode) }
    fun setRelayFallback(fallback: AgyRelayFallback) = _state.update { it.copy(relayFallback = fallback) }
    fun startNewSession() = _state.update { it.copy(activeSessionId = null, messages = emptyList()) }

    fun selectNode(entryId: String) {
        _state.update { it.copy(selectedEntryId = entryId, activeSessionId = null, messages = emptyList()) }
        scope.launch { refreshSessions(entryId) }
    }

    suspend fun runForegroundSyncLoop() {
        while (currentCoroutineContext().isActive) {
            val cur = _state.value
            val busy = cur.isSending || cur.snapshot.runningCount > 0 || cur.paseoWorkers.isNotEmpty() || cur.pendingAlert != null
            delay(if (busy) 2_500L else 12_000L)
            if (anyBackendConfigured()) {
                refreshSnapshot()
                cur.activeSessionId?.let { sid -> openSession(sid, cur.selectedEntryId, silent = true) }
            }
        }
    }

    suspend fun dispatchSmartTask(prompt: String, lang: String = "en"): Boolean {
        val cur = _state.value
        val rawClean = prompt.trim()
        if (rawClean.isEmpty()) return false
        val clean = cur.executionMode.formatPrompt(rawClean)
        val cfg = configProvider()
        if (cur.activeSessionId == null && cur.autoRouteNewTasks && haConfigured(cfg)) {
            _state.update { it.copy(isSending = true) }
            val routed = serviceClient.routeTask(cfg.haUrl, cfg.haToken, clean, cur.selectedProject.ifBlank { null }, true)
            if (routed.getOrDefault(false)) {
                val msg = if (lang.startsWith("de")) "Smart geroutet & gestartet" else "Smart-routed & started"
                _state.update { it.copy(isSending = false, toastMessage = msg, messages = it.messages + AgyChatMessage("local_${System.currentTimeMillis()}", "user", clean)) }
                refreshSnapshot()
                return true
            }
        }
        return if (haConfigured(cfg)) sendPrompt(clean, cur.activeSessionId, cur.selectedEntryId) else dispatchPaseoTask(clean)
    }

    suspend fun dispatchPaseoTask(prompt: String): Boolean {
        val cfg = configProvider()
        val hubUrl = resolveHubUrl(cfg)
        val clean = prompt.trim()
        if (clean.isEmpty() || hubUrl.isBlank()) return false
        _state.update { it.copy(isSending = true) }
        val ok = hubClient.dispatchPaseoTask(hubUrl, cfg.hermesToken, clean).fold(
            onSuccess = {
                _state.update { it.copy(isSending = false, toastMessage = "Dispatched to Code Agents") }
                refreshPaseoWorkers(cfg)
                true
            },
            onFailure = { err ->
                _state.update { it.copy(isSending = false, error = err.message ?: "Dispatch failed") }
                false
            },
        )
        return ok
    }

    suspend fun stopPaseoWorker(agentId: String) {
        val cfg = configProvider()
        val hubUrl = resolveHubUrl(cfg)
        if (hubUrl.isBlank() || agentId.isBlank()) return
        hubClient.stopPaseoAgent(hubUrl, cfg.hermesToken, agentId)
            .onSuccess { refreshPaseoWorkers(cfg) }
            .onFailure { err -> _state.update { it.copy(error = err.message) } }
    }

    suspend fun executeSmartAction(action: AgySmartAction, lang: String = "en") {
        val cur = _state.value
        val node = cur.activeNode ?: return
        when (action.kind) {
            AgySmartAction.Kind.FAILOVER_AND_RESUME -> {
                switchAccount(action.payload, node.entryId)
                nodeService("resume_task", node.entryId, cur.activeSessionId)
                val msg = if (lang.startsWith("de")) "Account gewechselt (${action.payload}) & fortgesetzt" else "Switched to ${action.payload} & resumed"
                _state.update { it.copy(toastMessage = msg) }
            }
            AgySmartAction.Kind.COMPACT_AND_RESUME -> {
                val sid = action.payload.ifBlank { cur.activeSessionId.orEmpty() }
                if (sid.isNotBlank()) {
                    nodeService("compact_session", node.entryId, sid)
                    nodeService("resume_task", node.entryId, sid)
                }
            }
            AgySmartAction.Kind.WAKE_NODE -> nodeService("wake_node", node.entryId)
            AgySmartAction.Kind.APPROVE_PROMPT,
            AgySmartAction.Kind.DECLINE_PROMPT,
            AgySmartAction.Kind.ASK_SUMMARY,
            AgySmartAction.Kind.QUICK_PROMPT,
            -> sendPrompt(action.payload, cur.activeSessionId, node.entryId)
        }
    }

    fun recordAgentsVisit() {
        val next = AgyOnboardingTips.recordVisit(_state.value.onboarding)
        persistOnboarding(next)
        _state.update { it.copy(onboarding = next) }
    }

    fun dismissTip(tipId: String) {
        val next = AgyOnboardingTips.dismissTip(_state.value.onboarding, tipId)
        persistOnboarding(next)
        _state.update { it.copy(onboarding = next) }
    }

    fun refreshAll() {
        startRealtimeListeners()
        scope.launch {
            refreshSnapshot()
            if (configProvider().agyLocalAndroidNodeEnabled && avfController.isAndroid17OrAvfCapable()) {
                val local = avfController.queryLocalStatus()
                _state.update { it.copy(localAndroidStatus = local) }
            }
            pullRemoteSoul()
        }
    }

    suspend fun refreshSnapshot() {
        val cfg = configProvider()
        if (!anyBackendConfigured(cfg)) {
            _state.update { it.copy(error = "Configure Home Assistant or Hermes Hub first.") }
            return
        }
        _state.update { it.copy(isLoading = true, error = null) }
        val prevRunning = _state.value.snapshot.runningCount
        var haOk = false
        if (haConfigured(cfg)) {
            wsClient.fetchSnapshot(cfg.haUrl, cfg.haToken).fold(
                onSuccess = { snap ->
                    haOk = true
                    applySnapshot(snap, prevRunning, if (hubConfigured(cfg)) "hybrid" else "ha")
                },
                onFailure = { err -> FaserfLogger.w(TAG, "HA agy_headless/snapshot failed, trying hub fallback", err) },
            )
        }
        if (hubConfigured(cfg)) {
            refreshPaseoWorkers(cfg)
            if (!haOk) {
                hubClient.fetchAgyQuotas(resolveHubUrl(cfg), cfg.hermesToken).fold(
                    onSuccess = { snap ->
                        _state.update { it.copy(hubConnected = true) }
                        applySnapshot(snap, prevRunning, "hub")
                    },
                    onFailure = { err ->
                        _state.update { it.copy(hubConnected = false, isLoading = false, error = err.message ?: "No backend reachable") }
                    },
                )
            }
        } else if (!haOk) {
            _state.update { it.copy(isLoading = false, error = "Home Assistant unavailable") }
        }
    }

    private suspend fun refreshPaseoWorkers(cfg: FaserfRuntimeConfig) {
        val hubUrl = resolveHubUrl(cfg)
        if (hubUrl.isBlank()) return
        hubClient.fetchPaseoAgents(hubUrl, cfg.hermesToken)
            .onSuccess { list -> _state.update { it.copy(paseoWorkers = list, hubConnected = true) } }
            .onFailure { FaserfLogger.d(TAG, "Paseo workers fetch skipped: ${it.message}") }
    }

    private suspend fun applySnapshot(snap: AgySnapshot, prevRunning: Int, source: String) {
        val cur = _state.value
        val bestNode = AgySmartSuggestions.pickBestFocusNode(snap, cur.pendingAlert, cur.selectedEntryId)
        val targetId = bestNode?.entryId
        _state.update { it.copy(snapshot = snap, selectedEntryId = targetId, backendSource = source, isLoading = false, error = null) }
        if (prevRunning > 0 && snap.runningCount == 0 && snap.attentionCount == 0) {
            applySoulUpdate(TamagotchiSoulEngine.onHealthyAgentRun(_state.value.soul, System.currentTimeMillis()))
        }
        refreshMood()
        if (source != "hub" && targetId != null && _state.value.sessions.isEmpty()) refreshSessions(targetId)
        val autoSid = bestNode?.activeSessionId
        if (source != "hub" && _state.value.activeSessionId == null && !autoSid.isNullOrBlank() && (bestNode.waitingForUser || bestNode.running)) {
            openSession(autoSid, targetId, silent = true)
        }
    }

    suspend fun refreshSessions(entryId: String? = _state.value.selectedEntryId, query: String = "") {
        val cfg = configProvider()
        if (!haConfigured(cfg)) return
        wsClient.fetchSessionsWithProjects(cfg.haUrl, cfg.haToken, entryId, query = query).onSuccess { payload ->
            _state.update { it.copy(sessions = payload.sessions, projects = payload.projects.ifEmpty { it.projects }) }
        }.onFailure { FaserfLogger.w(TAG, "Failed fetching AGY sessions", it) }
    }

    suspend fun openSession(sessionId: String, entryId: String? = _state.value.selectedEntryId, silent: Boolean = false) {
        val cfg = configProvider()
        if (!haConfigured(cfg)) return
        _state.update { it.copy(activeSessionId = sessionId, isLoading = if (silent) it.isLoading else true) }
        wsClient.fetchSessionHistory(cfg.haUrl, cfg.haToken, sessionId, entryId).fold(
            onSuccess = { msgs -> _state.update { it.copy(messages = msgs, isLoading = if (silent) it.isLoading else false) } },
            onFailure = { err -> if (!silent) _state.update { it.copy(isLoading = false, error = err.message) } },
        )
    }

    suspend fun sendPrompt(prompt: String, sessionId: String? = _state.value.activeSessionId, entryId: String? = _state.value.selectedEntryId): Boolean {
        val cfg = configProvider()
        val clean = prompt.trim()
        if (clean.isEmpty() || !haConfigured(cfg)) return false
        _state.update { it.copy(isSending = true) }
        return wsClient.sendPrompt(cfg.haUrl, cfg.haToken, clean, entryId, sessionId).fold(
            onSuccess = {
                val localTurn = AgyChatMessage("local_${System.currentTimeMillis()}", "user", clean)
                _state.update { it.copy(isSending = false, messages = it.messages + localTurn, pendingAlert = null) }
                if (!sessionId.isNullOrBlank()) openSession(sessionId, entryId)
                true
            },
            onFailure = { err ->
                _state.update { it.copy(isSending = false, error = err.message) }
                false
            },
        )
    }

    suspend fun sessionAction(action: String, sessionId: String, pinned: Boolean? = null, title: String? = null) {
        val cfg = configProvider()
        if (!haConfigured(cfg)) return
        wsClient.sessionAction(cfg.haUrl, cfg.haToken, action, sessionId, _state.value.selectedEntryId, pinned, title)
            .onSuccess { refreshSessions() }
    }

    suspend fun switchAccount(email: String, entryId: String? = _state.value.selectedEntryId) {
        val cfg = configProvider()
        val res = if (haConfigured(cfg)) {
            wsClient.switchAccount(cfg.haUrl, cfg.haToken, email, entryId)
        } else if (hubConfigured(cfg)) {
            hubClient.switchAccount(resolveHubUrl(cfg), cfg.hermesToken, email)
        } else return
        res.onSuccess {
            _state.update { it.copy(toastMessage = "Switched account to $email") }
            refreshSnapshot()
        }.onFailure { err -> _state.update { it.copy(error = err.message) } }
    }

    suspend fun forceQuotaProbe(entryId: String? = _state.value.selectedEntryId) {
        val cfg = configProvider()
        if (haConfigured(cfg)) wsClient.forceQuotaProbe(cfg.haUrl, cfg.haToken, entryId).onSuccess { refreshSnapshot() }
        else refreshSnapshot()
    }

    suspend fun nodeService(service: String, entryId: String, sessionId: String? = null) {
        val cfg = configProvider()
        val res = if (haConfigured(cfg)) {
            when (service) {
                "wake_node" -> serviceClient.wakeNode(cfg.haUrl, cfg.haToken, entryId)
                "restart_instance" -> serviceClient.restartInstance(cfg.haUrl, cfg.haToken, entryId)
                "resume_task" -> serviceClient.resumeTask(cfg.haUrl, cfg.haToken, entryId, sessionId)
                "compact_session" -> if (sessionId != null) serviceClient.compactSession(cfg.haUrl, cfg.haToken, entryId, sessionId) else Result.success(false)
                else -> serviceClient.refreshQuota(cfg.haUrl, cfg.haToken, entryId)
            }
        } else if (hubConfigured(cfg)) {
            val action = when (service) {
                "wake_node" -> "start"
                "restart_instance" -> "restart"
                else -> "refresh"
            }
            hubClient.nodeAction(resolveHubUrl(cfg), cfg.hermesToken, entryId, action)
        } else return
        res.onSuccess { refreshSnapshot() }.onFailure { err -> _state.update { it.copy(error = err.message) } }
    }

    fun petCompanion(lang: String = "en") {
        applySoulUpdate(TamagotchiSoulEngine.pet(_state.value.soul, System.currentTimeMillis(), lang))
        maybeFetchAiQuip(lang)
    }

    fun feedCodeCube(lang: String = "en") {
        applySoulUpdate(TamagotchiSoulEngine.feedCodeCube(_state.value.soul, System.currentTimeMillis(), lang))
        maybeFetchAiQuip(lang)
    }

    fun equipHat(hat: MascotHat) = applySoulUpdate(TamagotchiSoulEngine.equipHat(_state.value.soul, hat, System.currentTimeMillis()))
    fun soulBackupFile(): File = soulFile

    private fun maybeFetchAiQuip(lang: String) {
        val cfg = configProvider()
        if (!cfg.agyCompanionAiQuipsEnabled || !haConfigured(cfg)) return
        val cur = _state.value
        scope.launch {
            serviceClient.fetchShortAiQuip(
                cfg.haUrl, cfg.haToken, cur.soul.mood.wire,
                "running=${cur.snapshot.runningCount}, attention=${cur.snapshot.attentionCount}, music=${cur.musicPlaying}, cinema=${cur.cinemaPlaying}",
                lang, cfg.omniRouteUrl, cfg.omniRouteApiKey,
            ).onSuccess { quip ->
                if (!quip.isNullOrBlank()) _state.update { it.copy(aiQuip = quip.trim()) }
            }
        }
    }

    private fun refreshMood() {
        val cur = _state.value
        val nextMood = TamagotchiSoulEngine.evaluateMood(cur.soul, System.currentTimeMillis(), cur.snapshot.runningCount > 0, cur.snapshot.attentionCount > 0 || cur.pendingAlert != null, cur.snapshot.allAccountsExhausted, cur.musicPlaying, cur.cinemaPlaying)
        if (nextMood != cur.soul.mood) _state.update { it.copy(soul = it.soul.copy(mood = nextMood)) }
    }

    private fun applySoulUpdate(next: TamagotchiSoulState) {
        _state.update { it.copy(soul = next, aiQuip = null) }
        persistSoul(next)
        val cfg = configProvider()
        if (haConfigured(cfg)) scope.launch { serviceClient.pushCompanionSoulJson(cfg.haUrl, cfg.haToken, next.toJson(), "lv${next.level}_${next.mood.wire}") }
    }

    private suspend fun pullRemoteSoul() {
        val cfg = configProvider()
        if (haConfigured(cfg)) serviceClient.pullCompanionSoulJson(cfg.haUrl, cfg.haToken).onSuccess { if (!it.isNullOrBlank()) mergeRemoteSoul(it) }
    }

    private fun mergeRemoteSoul(remoteRaw: String) {
        val merged = TamagotchiSoulEngine.mergeSouls(_state.value.soul, TamagotchiSoulState.fromJson(remoteRaw))
        _state.update { it.copy(soul = merged) }
        persistSoul(merged)
    }

    private fun loadSoul(): TamagotchiSoulState =
        runCatching { if (soulFile.isFile) TamagotchiSoulState.fromJson(soulFile.readText(Charsets.UTF_8)) else TamagotchiSoulState() }.getOrDefault(TamagotchiSoulState())

    private fun persistSoul(soul: TamagotchiSoulState) {
        runCatching { soulFile.writeText(soul.toJson(), Charsets.UTF_8) }.onFailure { FaserfLogger.w(TAG, "Failed saving companion soul", it) }
    }

    private fun loadOnboarding(): AgyOnboardingState =
        runCatching { if (tipsFile.isFile) AgyOnboardingState.fromJson(tipsFile.readText(Charsets.UTF_8)) else AgyOnboardingState() }.getOrDefault(AgyOnboardingState())

    private fun persistOnboarding(state: AgyOnboardingState) {
        runCatching { tipsFile.writeText(state.toJson(), Charsets.UTF_8) }.onFailure { FaserfLogger.w(TAG, "Failed saving onboarding tips", it) }
    }

    companion object {
        const val SOUL_FILE_NAME = "agy_companion_soul.json"
        const val TIPS_FILE_NAME = "agy_onboarding_tips.json"
        private const val TAG = "AgyFeatureController"

        fun shouldEmitProactiveToast(alertsEnabled: Boolean, cinemaOrVideoPlaying: Boolean): Boolean =
            alertsEnabled && !cinemaOrVideoPlaying

        fun backendSourceLabel(haOk: Boolean, hubOk: Boolean): String = when {
            haOk && hubOk -> "hybrid"
            haOk -> "ha"
            hubOk -> "hub"
            else -> "offline"
        }
    }
}
