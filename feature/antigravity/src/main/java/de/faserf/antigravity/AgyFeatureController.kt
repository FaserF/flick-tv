// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity

import android.content.Context
import de.faserf.agy.client.HaAgyServiceClient
import de.faserf.agy.client.HaAgyWsClient
import de.faserf.agy.mascot.AgyOnboardingState
import de.faserf.agy.mascot.AgyOnboardingTips
import de.faserf.agy.mascot.MascotHat
import de.faserf.agy.mascot.TamagotchiSoulEngine
import de.faserf.agy.mascot.TamagotchiSoulState
import de.faserf.agy.mascot.ZeroGSeason
import de.faserf.agy.mascot.ZeroGTimeOfDay
import de.faserf.agy.mascot.ZeroGWeather
import de.faserf.agy.mascot.ZeroGGreetings
import de.faserf.agy.model.AgyAlertEvent
import de.faserf.agy.model.AgyChatMessage
import de.faserf.agy.model.AgyChatSession
import de.faserf.agy.model.AgyLocalAndroidStatus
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
    val activeSessionId: String? = null,
    val selectedEntryId: String? = null,
    val messages: List<AgyChatMessage> = emptyList(),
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
 * Coordinates `ha-agy-headless` WS/REST, native Android 17 AVF control, Shared-Soul Tamagotchi
 * state sync, progressive onboarding tips, and Cinema/Video DND suppression.
 */
class AgyFeatureController(
    context: Context,
    private val configProvider: () -> FaserfRuntimeConfig,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    val wsClient: HaAgyWsClient = HaAgyWsClient(),
    val serviceClient: HaAgyServiceClient = HaAgyServiceClient(),
    val avfController: AvfNodeController = AvfNodeController(context.applicationContext),
) {
    private val soulFile = File(context.applicationContext.filesDir, SOUL_FILE_NAME)
    private val tipsFile = File(context.applicationContext.filesDir, TIPS_FILE_NAME)
    private val _state = MutableStateFlow(
        AgyUiState(
            soul = loadSoul(),
            onboarding = loadOnboarding(),
        ),
    )
    val state: StateFlow<AgyUiState> = _state.asStateFlow()

    @Volatile private var listenersStarted = false

    fun haConfigured(cfg: FaserfRuntimeConfig = configProvider()): Boolean =
        cfg.haUrl.isNotBlank() && cfg.haToken.isNotBlank()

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
        scope.launch {
            wsClient.remoteSoulJson.collect { remoteRaw ->
                mergeRemoteSoul(remoteRaw)
            }
        }
        scope.launch {
            wsClient.fleetStateChanged.collect {
                if (haConfigured()) refreshSnapshot()
            }
        }
    }

    fun updateMediaContext(musicPlaying: Boolean, cinemaPlaying: Boolean, weatherCondition: String? = null) {
        val nextWeather = if (weatherCondition != null) ZeroGWeather.fromCondition(weatherCondition) else _state.value.weather
        _state.update {
            it.copy(
                musicPlaying = musicPlaying,
                cinemaPlaying = cinemaPlaying,
                weather = nextWeather,
                season = ZeroGGreetings.currentSeason(),
                timeOfDay = ZeroGGreetings.currentTimeOfDay(),
            )
        }
        refreshMood()
    }

    fun clearToast() = _state.update { it.copy(toastMessage = null) }
    fun clearAlert() = _state.update { it.copy(pendingAlert = null) }
    fun setCompanionMenuOpen(open: Boolean) = _state.update { it.copy(companionMenuOpen = open) }
    fun setWardrobeOpen(open: Boolean) = _state.update { it.copy(wardrobeOpen = open) }
    fun selectNode(entryId: String) {
        _state.update { it.copy(selectedEntryId = entryId, activeSessionId = null, messages = emptyList()) }
        scope.launch { refreshSessions(entryId) }
    }

    fun selectProject(project: String) = _state.update { it.copy(selectedProject = project) }
    fun setAutoRouteNewTasks(enabled: Boolean) = _state.update { it.copy(autoRouteNewTasks = enabled) }
    fun startNewSession() = _state.update { it.copy(activeSessionId = null, messages = emptyList()) }

    /**
     * Adaptive foreground live-sync loop: polls every 2.5s while an agent is working or waiting,
     * and every 12s when idle. Cancelled automatically when leaving the Agents screen.
     */
    suspend fun runForegroundSyncLoop() {
        while (currentCoroutineContext().isActive) {
            val cur = _state.value
            val intervalMs = if (cur.isSending || cur.snapshot.runningCount > 0 || cur.pendingAlert != null) {
                2_500L
            } else {
                12_000L
            }
            delay(intervalMs)
            if (haConfigured()) {
                refreshSnapshot()
                cur.activeSessionId?.let { sid -> openSession(sid, cur.selectedEntryId, silent = true) }
            }
        }
    }

    suspend fun dispatchSmartTask(prompt: String, lang: String = "en"): Boolean {
        val cur = _state.value
        val clean = prompt.trim()
        if (clean.isEmpty()) return false
        val cfg = configProvider()
        if (cur.activeSessionId == null && cur.autoRouteNewTasks && haConfigured(cfg)) {
            _state.update { it.copy(isSending = true) }
            val routed = serviceClient.routeTask(
                haUrl = cfg.haUrl,
                haToken = cfg.haToken,
                prompt = clean,
                project = cur.selectedProject.ifBlank { null },
                autoWake = true,
            )
            if (routed.getOrDefault(false)) {
                val msg = if (lang.startsWith("de")) "Smart geroutet & gestartet" else "Smart-routed & started"
                _state.update {
                    it.copy(
                        isSending = false,
                        toastMessage = msg,
                        messages = it.messages + AgyChatMessage("local_${System.currentTimeMillis()}", "user", clean),
                    )
                }
                refreshSnapshot()
                return true
            }
        }
        return sendPrompt(clean, cur.activeSessionId, cur.selectedEntryId)
    }

    suspend fun executeSmartAction(action: AgySmartAction, lang: String = "en") {
        val cur = _state.value
        val node = cur.activeNode ?: return
        when (action.kind) {
            AgySmartAction.Kind.FAILOVER_AND_RESUME -> {
                switchAccount(action.payload, node.entryId)
                nodeService("resume_task", node.entryId, cur.activeSessionId)
                val msg = if (lang.startsWith("de")) {
                    "Account gewechselt (${action.payload}) & fortgesetzt"
                } else {
                    "Switched to ${action.payload} & resumed"
                }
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
        if (!haConfigured(cfg)) {
            _state.update { it.copy(error = "Configure Home Assistant plugin first.") }
            return
        }
        _state.update { it.copy(isLoading = true, error = null) }
        val prevRunning = _state.value.snapshot.runningCount
        wsClient.fetchSnapshot(cfg.haUrl, cfg.haToken).fold(
            onSuccess = { snap ->
                val cur = _state.value
                val bestNode = AgySmartSuggestions.pickBestFocusNode(snap, cur.pendingAlert, cur.selectedEntryId)
                val targetId = bestNode?.entryId
                _state.update {
                    it.copy(
                        snapshot = snap,
                        selectedEntryId = targetId,
                        isLoading = false,
                        error = null,
                    )
                }
                if (prevRunning > 0 && snap.runningCount == 0 && snap.attentionCount == 0) {
                    applySoulUpdate(TamagotchiSoulEngine.onHealthyAgentRun(_state.value.soul, System.currentTimeMillis()))
                }
                refreshMood()
                if (targetId != null && _state.value.sessions.isEmpty()) refreshSessions(targetId)
                val autoSid = bestNode?.activeSessionId
                if (_state.value.activeSessionId == null && !autoSid.isNullOrBlank() && (bestNode.waitingForUser || bestNode.running)) {
                    openSession(autoSid, targetId, silent = true)
                }
            },
            onFailure = { err ->
                FaserfLogger.w(TAG, "HA agy_headless/snapshot failed", err)
                _state.update { it.copy(isLoading = false, error = err.message ?: "Home Assistant unavailable") }
            },
        )
    }

    suspend fun refreshSessions(entryId: String? = _state.value.selectedEntryId, query: String = "") {
        val cfg = configProvider()
        if (!haConfigured(cfg)) return
        wsClient.fetchSessionsWithProjects(cfg.haUrl, cfg.haToken, entryId, query = query).onSuccess { payload ->
            _state.update {
                it.copy(
                    sessions = payload.sessions,
                    projects = payload.projects.ifEmpty { it.projects },
                )
            }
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
        val ok = wsClient.sendPrompt(cfg.haUrl, cfg.haToken, clean, entryId, sessionId).fold(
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
        return ok
    }

    suspend fun sessionAction(action: String, sessionId: String, pinned: Boolean? = null, title: String? = null) {
        val cfg = configProvider()
        if (!haConfigured(cfg)) return
        wsClient.sessionAction(cfg.haUrl, cfg.haToken, action, sessionId, _state.value.selectedEntryId, pinned, title)
            .onSuccess { refreshSessions() }
    }

    suspend fun switchAccount(email: String, entryId: String? = _state.value.selectedEntryId) {
        val cfg = configProvider()
        if (!haConfigured(cfg)) return
        wsClient.switchAccount(cfg.haUrl, cfg.haToken, email, entryId).onSuccess {
            _state.update { it.copy(toastMessage = "Switched account to $email") }
            refreshSnapshot()
        }.onFailure { err -> _state.update { it.copy(error = err.message) } }
    }

    suspend fun forceQuotaProbe(entryId: String? = _state.value.selectedEntryId) {
        val cfg = configProvider()
        if (!haConfigured(cfg)) return
        wsClient.forceQuotaProbe(cfg.haUrl, cfg.haToken, entryId).onSuccess { refreshSnapshot() }
    }

    suspend fun nodeService(service: String, entryId: String, sessionId: String? = null) {
        val cfg = configProvider()
        if (!haConfigured(cfg)) return
        val res = when (service) {
            "wake_node" -> serviceClient.wakeNode(cfg.haUrl, cfg.haToken, entryId)
            "restart_instance" -> serviceClient.restartInstance(cfg.haUrl, cfg.haToken, entryId)
            "resume_task" -> serviceClient.resumeTask(cfg.haUrl, cfg.haToken, entryId, sessionId)
            "compact_session" -> if (sessionId != null) serviceClient.compactSession(cfg.haUrl, cfg.haToken, entryId, sessionId) else Result.success(false)
            else -> serviceClient.refreshQuota(cfg.haUrl, cfg.haToken, entryId)
        }
        res.onSuccess { refreshSnapshot() }.onFailure { err -> _state.update { it.copy(error = err.message) } }
    }

    fun petCompanion(lang: String = "en") {
        val next = TamagotchiSoulEngine.pet(_state.value.soul, System.currentTimeMillis(), lang)
        applySoulUpdate(next)
        maybeFetchAiQuip(lang)
    }

    fun feedCodeCube(lang: String = "en") {
        val next = TamagotchiSoulEngine.feedCodeCube(_state.value.soul, System.currentTimeMillis(), lang)
        applySoulUpdate(next)
        maybeFetchAiQuip(lang)
    }

    fun equipHat(hat: MascotHat) {
        applySoulUpdate(TamagotchiSoulEngine.equipHat(_state.value.soul, hat, System.currentTimeMillis()))
    }

    fun soulBackupFile(): File = soulFile

    private fun maybeFetchAiQuip(lang: String) {
        val cfg = configProvider()
        if (!cfg.agyCompanionAiQuipsEnabled || !haConfigured(cfg)) return
        val cur = _state.value
        scope.launch {
            serviceClient.fetchShortAiQuip(
                haUrl = cfg.haUrl,
                haToken = cfg.haToken,
                moodName = cur.soul.mood.wire,
                contextHint = "running=${cur.snapshot.runningCount}, attention=${cur.snapshot.attentionCount}, music=${cur.musicPlaying}, cinema=${cur.cinemaPlaying}",
                lang = lang,
                omniRouteUrl = cfg.omniRouteUrl,
                omniRouteApiKey = cfg.omniRouteApiKey,
            ).onSuccess { quip -> _state.update { it.copy(aiQuip = quip) } }
        }
    }

    private fun refreshMood() {
        val cur = _state.value
        val nextMood = TamagotchiSoulEngine.evaluateMood(
            state = cur.soul,
            nowMs = System.currentTimeMillis(),
            agentRunning = cur.snapshot.runningCount > 0,
            agentNeedsAttention = cur.snapshot.attentionCount > 0 || cur.pendingAlert != null,
            allQuotaExhausted = cur.snapshot.allAccountsExhausted,
            musicPlaying = cur.musicPlaying,
            cinemaPlaying = cur.cinemaPlaying,
        )
        if (nextMood != cur.soul.mood) {
            _state.update { it.copy(soul = it.soul.copy(mood = nextMood)) }
        }
    }

    private fun applySoulUpdate(next: TamagotchiSoulState) {
        _state.update { it.copy(soul = next, aiQuip = null) }
        persistSoul(next)
        val cfg = configProvider()
        if (haConfigured(cfg)) {
            scope.launch {
                serviceClient.pushCompanionSoulJson(
                    cfg.haUrl,
                    cfg.haToken,
                    next.toJson(),
                    "lv${next.level}_${next.mood.wire}",
                )
            }
        }
    }

    private suspend fun pullRemoteSoul() {
        val cfg = configProvider()
        if (!haConfigured(cfg)) return
        serviceClient.pullCompanionSoulJson(cfg.haUrl, cfg.haToken).onSuccess { raw ->
            if (!raw.isNullOrBlank()) mergeRemoteSoul(raw)
        }
    }

    private fun mergeRemoteSoul(remoteRaw: String) {
        val merged = TamagotchiSoulEngine.mergeSouls(_state.value.soul, TamagotchiSoulState.fromJson(remoteRaw))
        _state.update { it.copy(soul = merged) }
        persistSoul(merged)
    }

    private fun loadSoul(): TamagotchiSoulState =
        runCatching { if (soulFile.isFile) TamagotchiSoulState.fromJson(soulFile.readText(Charsets.UTF_8)) else TamagotchiSoulState() }
            .getOrDefault(TamagotchiSoulState())

    private fun persistSoul(soul: TamagotchiSoulState) {
        runCatching { soulFile.writeText(soul.toJson(), Charsets.UTF_8) }
            .onFailure { FaserfLogger.w(TAG, "Failed saving companion soul", it) }
    }

    private fun loadOnboarding(): AgyOnboardingState =
        runCatching { if (tipsFile.isFile) AgyOnboardingState.fromJson(tipsFile.readText(Charsets.UTF_8)) else AgyOnboardingState() }
            .getOrDefault(AgyOnboardingState())

    private fun persistOnboarding(state: AgyOnboardingState) {
        runCatching { tipsFile.writeText(state.toJson(), Charsets.UTF_8) }
            .onFailure { FaserfLogger.w(TAG, "Failed saving onboarding tips", it) }
    }

    companion object {
        const val SOUL_FILE_NAME = "agy_companion_soul.json"
        const val TIPS_FILE_NAME = "agy_onboarding_tips.json"
        private const val TAG = "AgyFeatureController"

        fun shouldEmitProactiveToast(alertsEnabled: Boolean, cinemaOrVideoPlaying: Boolean): Boolean =
            alertsEnabled && !cinemaOrVideoPlaying
    }
}
