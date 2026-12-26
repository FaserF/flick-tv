// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.eyecare

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Build
import android.os.PowerManager
import android.view.WindowManager
import app.flick.tv.BuildConfig
import app.flick.tv.FaserfEcosystemHost
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfLogger
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.android.eyecare.AndroidUsageBreakMonitor
import de.faserf.notify.android.eyecare.HybridEyeCareDriver
import de.faserf.notify.android.eyecare.Peripheral202020Overlay
import de.faserf.notify.android.eyecare.TvHardwareColorDriver
import de.faserf.notify.eyecare.CircadianEyeCareEngine
import de.faserf.notify.eyecare.CircadianTargetState
import de.faserf.notify.eyecare.EyeCareConfig
import de.faserf.notify.eyecare.MindfulSessionTracker
import de.faserf.notify.eyecare.MindfulTickInput
import de.faserf.notify.insights.LauncherEnrichmentProfile
import de.faserf.notify.insights.LauncherInsightDistiller
import de.faserf.notify.snooze.SnoozePreset
import de.faserf.notify.snooze.TopicSnoozeLedger
import de.faserf.notify.wellbeing.PresenceSuppression
import de.faserf.notify.wellbeing.WellbeingKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Process-level coordinator for Opt-In Eye-Care, Mindful Breaks, Universal Snooze,
 * HA Dark-Room Bias-Light, and Closed-Loop PG18 `pgvector` Enrichment.
 */
class EyeCareEcosystemCoordinator(
    context: Context,
    private val ecosystem: FaserfEcosystemHost,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val power = appContext.getSystemService(PowerManager::class.java)
    private val windowManager = appContext.getSystemService(WindowManager::class.java)

    val isTv: Boolean get() = BuildConfig.TV_ONLY || !DeviceModeHelper.isPhoneMode(appContext, ecosystem.configStore.current.formFactorOverride)
    val snoozeLedger = TopicSnoozeLedger()
    private val driver by lazy {
        HybridEyeCareDriver(
            appContext,
            isTvDevice = isTv,
            privilegedShellExecutor = ::executePrivilegedShellIfAvailable,
        )
    }

    /**
     * Optional non-blocking Shizuku/Root shell runner for Tier-2 hardware `SurfaceFlinger`
     * color matrix on Android TV. Returns false safely when neither privilege backend is ready.
     */
    private fun executePrivilegedShellIfAvailable(command: String): Boolean {
        if (!isTv) return false
        return runCatching {
            val rootProc = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
            val exit = rootProc.waitFor()
            exit == 0
        }.getOrDefault(false)
    }
    private val edgeDot by lazy { Peripheral202020Overlay(appContext) }
    private val usageMonitor by lazy { AndroidUsageBreakMonitor(appContext, isTvDevice = isTv) }
    val biasController by lazy { EyeCareHaBiasController(ecosystem.configStore, ecosystem.tuning, ecosystem.haLiveRepo) }
    private val tracker by lazy {
        MindfulSessionTracker(
            isTv = isTv,
            baseLimitMinutes = if (isTv) ecosystem.tuning.current.eyeCareTvLimitMin else ecosystem.tuning.current.eyeCarePhoneLimitMin,
            snoozeLedger = snoozeLedger,
        )
    }
    val distiller: LauncherInsightDistiller by lazy {
        val devId = ecosystem.configStore.current.deviceId.ifBlank { if (isTv) "android_tv" else "android_phone" }
        LauncherInsightDistiller(deviceId = devId, deviceRole = if (isTv) "tv" else "phone")
    }
    val wellbeingSync: WellbeingReminderSync by lazy {
        WellbeingReminderSync(
            baseUrlProvider = { ecosystem.configStore.current.hermesUrl },
            authTokenProvider = { ecosystem.configStore.current.hermesToken },
            persistJson = { json -> prefs.edit().putString(KEY_WELLBEING_STATE, json).apply() },
            loadJson = { prefs.getString(KEY_WELLBEING_STATE, null) },
            isTv = isTv,
        )
    }

    private val _targetState = MutableStateFlow(CircadianTargetState.INACTIVE)
    val targetState: StateFlow<CircadianTargetState> = _targetState.asStateFlow()
    private val _inWindowOverlayArgb = MutableStateFlow(0)
    val inWindowOverlayArgb: StateFlow<Int> = _inWindowOverlayArgb.asStateFlow()
    @Volatile
    private var launcherForeground: Boolean = false
    private val _enrichment = MutableStateFlow(LauncherEnrichmentProfile())
    val enrichment: StateFlow<LauncherEnrichmentProfile> = _enrichment.asStateFlow()

    private val breakPresenter by lazy {
        EyeCareBreakOverlayPresenter(
            appContext = appContext,
            windowManager = windowManager,
            isTvProvider = { isTv },
            onAcknowledge = { _, kind, isSnooze, minCooldownMinutes ->
                val nowMs = System.currentTimeMillis()
                tracker.onDismissed(nowMs)
                lastAnyBreakPromptMs = maxOf(lastAnyBreakPromptMs, nowMs)
                if (kind != null) {
                    if (isSnooze) snoozeWellbeing(kind, 5) else acknowledgeWellbeing(kind, minCooldownMinutes)
                }
            },
            onSnoozeTopic = { env, preset -> snoozeTopic(env.effectiveSnoozeTopic, preset) },
            onQuickDismissInsight = { env ->
                if (ecosystem.tuning.current.pgvectorEnrichmentEnabled) {
                    val zdt = Instant.now().atZone(ZoneId.systemDefault())
                    distiller.recordWellnessFeedback("quick_dismissed", tracker.sessionMinutes, zdt.dayOfWeek.value - 1, zdt.hour, topic = env.effectiveSnoozeTopic)
                }
            },
        )
    }
    private var lastWellbeingTickMs: Long = 0L
    private var lastAnyBreakPromptMs: Long = 0L
    private var screenOffSinceMs: Long = 0L
    private var activeSessionStartedMs: Long = 0L
    private var loopJob: Job? = null
    private var lastEnrichmentSyncMs: Long = 0L
    private var lastInsightFlushMs: Long = 0L
    private var started: Boolean = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val nowMs = System.currentTimeMillis()
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> scope.launch {
                    screenOffSinceMs = nowMs; lastWellbeingTickMs = 0L
                    biasController.restore("screen_off"); runTick()
                }
                Intent.ACTION_SCREEN_ON -> scope.launch {
                    if (screenOffSinceMs == 0L || nowMs - screenOffSinceMs >= WellbeingReminderSync.IDLE_RESET_MS) {
                        wellbeingSync.resetActiveSession(nowMs); activeSessionStartedMs = nowMs
                    }
                    screenOffSinceMs = 0L; lastWellbeingTickMs = nowMs; runTick()
                }
            }
        }
    }

    fun start() {
        if (started) return
        started = true
        snoozeLedger.loadFromJson(prefs.getString(KEY_SNOOZES, "").orEmpty())
        prefs.getString(KEY_ENRICHMENT, null)?.let { raw ->
            runCatching { applyEnrichment(LauncherEnrichmentProfile.fromJson(JSONObject(raw))) }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= 33) appContext.registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") appContext.registerReceiver(screenReceiver, filter)

        scope.launch {
            ecosystem.tuning.state.collectLatest { evaluateAndApplyFilter() }
        }
        loopJob = scope.launch {
            while (true) {
                runTick()
                delay(TICK_INTERVAL_MS)
            }
        }
        FaserfLogger.i("EyeCare", "Coordinator started (isTv=$isTv)")
    }

    /**
     * Switches EyeCare on Android TV between:
     * - In-window single-pass draw (detaches the separate `WindowManager` overlay so
     *   SurfaceFlinger can use HWC direct scanout with zero extra GLES alpha pass)
     * - System overlay (re-attaches seamlessly when leaving the launcher for YouTube/Jellyfin/etc.)
     */
    fun setLauncherForeground(foreground: Boolean) {
        if (launcherForeground == foreground) return
        launcherForeground = foreground
        applyDriverRouting(_targetState.value)
    }

    private fun applyDriverRouting(evaluated: CircadianTargetState) {
        val hwMode = driver.currentStatus.mode == "hardware_native" || driver.currentStatus.mode == "tv_hardware_matrix"
        if (hwMode) {
            _inWindowOverlayArgb.value = 0
            driver.apply(if (evaluated.active) evaluated else CircadianTargetState.INACTIVE)
            return
        }
        if (isTv && launcherForeground) {
            _inWindowOverlayArgb.value = if (evaluated.active) evaluated.overlayArgb else 0
            driver.apply(CircadianTargetState.INACTIVE)
        } else {
            _inWindowOverlayArgb.value = 0
            driver.apply(if (evaluated.active) evaluated else CircadianTargetState.INACTIVE)
        }
    }

    fun evaluateAndApplyFilter(): CircadianTargetState {
        if (!ecosystem.isPluginActive("eye-care-wellbeing")) {
            _targetState.value = CircadianTargetState.INACTIVE
            applyDriverRouting(CircadianTargetState.INACTIVE)
            return CircadianTargetState.INACTIVE
        }
        val tuning = ecosystem.tuning.current
        val nowMs = System.currentTimeMillis()
        val nowTime = LocalTime.now()
        val cfg = EyeCareConfig(
            enabled = tuning.eyeCareEnabled,
            profile = tuning.eyeCareProfile,
            cinemaPauseUntilMs = tuning.eyeCareCinemaPauseUntilMin.toLong() * 60_000L,
            windDownEnabled = tuning.eyeCareWindDown,
            readingComfortEnabled = tuning.eyeCareReadingComfort,
        )
        val evaluated = CircadianEyeCareEngine.evaluate(
            config = cfg,
            hour = nowTime.hour,
            minute = nowTime.minute,
            nowMs = nowMs,
            isDarkOutside = if (nowTime.hour >= 18 || nowTime.hour < 7) true else null,
            maxOverlayAlpha = driver.maxSafeOverlayAlpha(),
        )
        _targetState.value = evaluated
        applyDriverRouting(evaluated)
        return evaluated
    }

    private fun canPromptNow(nowMs: Long, sessionMin: Int, graceElapsed: Boolean): Boolean =
        graceElapsed &&
            !breakPresenter.hasActiveOverlay &&
            (lastAnyBreakPromptMs == 0L || nowMs - lastAnyBreakPromptMs >= MIN_GLOBAL_PROMPT_GAP_MS) &&
            (!isTv || sessionMin >= 20)

    private suspend fun runTick() {
        val tuning = ecosystem.tuning.current; val interactive = power?.isInteractive != false
        val state = evaluateAndApplyFilter(); val nowMs = System.currentTimeMillis()
        if (!interactive) {
            if (screenOffSinceMs == 0L) screenOffSinceMs = nowMs
            lastWellbeingTickMs = 0L
            if (nowMs - screenOffSinceMs >= WellbeingReminderSync.IDLE_RESET_MS) wellbeingSync.resetActiveSession(nowMs)
            tracker.tick(MindfulTickInput(nowMs, LocalDate.now().toString(), isInteractive = false), false, false)
            return
        }
        if (screenOffSinceMs > 0L) {
            if (nowMs - screenOffSinceMs >= WellbeingReminderSync.IDLE_RESET_MS) {
                wellbeingSync.resetActiveSession(nowMs); activeSessionStartedMs = nowMs
            }
            screenOffSinceMs = 0L; lastWellbeingTickMs = nowMs
        }
        if (activeSessionStartedMs == 0L) activeSessionStartedMs = nowMs
        val graceElapsed = nowMs - activeSessionStartedMs >= if (isTv) TV_POST_WAKE_GRACE_MS else PHONE_POST_WAKE_GRACE_MS
        val zdt = Instant.ofEpochMilli(nowMs).atZone(ZoneId.systemDefault())
        val usage = if (tuning.eyeCareBreakReminders || tuning.pgvectorEnrichmentEnabled || (isTv && tuning.eyeCareEnabled)) {
            usageMonitor.sample(nowMs, appContext.packageName)
        } else null
        if (isTv && usage != null) {
            driver.setSensitivePackagePaused(TvHardwareColorDriver.isSensitivePackage(usage.foregroundPackage))
        }

        if (tuning.pgvectorEnrichmentEnabled && usage != null && usage.appSwitched && usage.dwellSecondsOnPrevious >= 30) {
            distiller.recordTemporalRoutine(usage.previousPackage, usage.dwellSecondsOnPrevious, zdt.dayOfWeek.value - 1, zdt.hour)
        }

        val res = tracker.tick(
            MindfulTickInput(
                nowMs = nowMs,
                dayKey = LocalDate.now().toString(),
                isInteractive = true,
                suppressedByContext = usage?.suppressedByContext == true,
                naturalBreakSignal = usage?.naturalBreakSignal == true,
                haSuggestsVentilation = biasController.haSuggestsVentilation(),
                german = Locale.getDefault().language.equals("de", ignoreCase = true),
            ),
            breakRemindersEnabled = tuning.eyeCareEnabled && tuning.eyeCareBreakReminders && !state.cinemaPaused,
            dot202020Enabled = tuning.eyeCareEnabled && tuning.eyeCare202020Dot && !state.cinemaPaused,
        )

        if (res.acceptedOutcomeEvent && tuning.pgvectorEnrichmentEnabled) {
            distiller.recordWellnessFeedback("break_accepted", res.sessionMinutes, zdt.dayOfWeek.value - 1, zdt.hour)
        }
        if (res.pulse202020Dot) edgeDot.pulse()
        if (canPromptNow(nowMs, res.sessionMinutes, graceElapsed) && res.reminder != null) {
            lastAnyBreakPromptMs = nowMs; showBreakOverlay(res.reminder!!)
        }
        if (tuning.eyeCareEnabled && tuning.eyeCareBreakReminders) {
            if (lastWellbeingTickMs == 0L) lastWellbeingTickMs = nowMs
            // Clamp per-tick delta so standby/offline wall-clock gaps can never jump elapsed time.
            val deltaMin = ((nowMs - lastWellbeingTickMs) / 60_000L).toInt().coerceIn(0, 2)
            if (deltaMin > 0) {
                lastWellbeingTickMs = nowMs
                val suppression = PresenceSuppression(
                    cinema = state.cinemaPaused || (isTv && usage?.suppressedByContext == true),
                    quietHours = zdt.hour >= 23 || zdt.hour < 6,
                )
                val dueEnvs = wellbeingSync.evaluateTick(
                    deltaMinutes = deltaMin, nowMs = nowMs, suppression = suppression,
                    isGerman = Locale.getDefault().language.equals("de", ignoreCase = true),
                    canTrigger = { canPromptNow(nowMs, res.sessionMinutes, graceElapsed) },
                )
                dueEnvs.firstOrNull()?.let { env -> lastAnyBreakPromptMs = nowMs; showBreakOverlay(env) }
            }
        }

        biasController.evaluateDarkRoomBias(
            isTv = isTv,
            isInteractive = interactive,
            cinemaPaused = state.cinemaPaused,
            isEveningOrNight = zdt.hour >= 18 || zdt.hour < 7,
        )

        if (tuning.pgvectorEnrichmentEnabled) {
            if (nowMs - lastEnrichmentSyncMs > ENRICHMENT_SYNC_INTERVAL_MS) {
                lastEnrichmentSyncMs = nowMs
                syncEnrichmentFromHub(zdt.dayOfWeek.value - 1, zdt.hour)
            }
            if (distiller.pendingCount() >= 3 || (distiller.pendingCount() > 0 && nowMs - lastInsightFlushMs > FLUSH_INTERVAL_MS)) {
                flushInsightsAsync()
            }
        }
    }

    fun toggleCinemaPause2h(): Boolean {
        val nowMin = (System.currentTimeMillis() / 60_000L).toInt()
        val cur = ecosystem.tuning.current.eyeCareCinemaPauseUntilMin
        val pausing = cur <= nowMin
        val next = if (pausing) nowMin + 120 else 0
        ecosystem.tuning.setByKey("eye_care_cinema_pause_until_min", next.toString())
        if (pausing && ecosystem.tuning.current.pgvectorEnrichmentEnabled) {
            val zdt = Instant.now().atZone(ZoneId.systemDefault())
            distiller.recordWellnessFeedback("cinema_pause_2h", tracker.sessionMinutes, zdt.dayOfWeek.value - 1, zdt.hour)
        }
        evaluateAndApplyFilter()
        return pausing
    }

    fun snoozeTopic(topic: String, preset: SnoozePreset, sourceDevice: String = if (isTv) "tv" else "phone") {
        val entry = snoozeLedger.snooze(topic, preset, sourceDevice = sourceDevice)
        persistSnoozes()
        if (ecosystem.tuning.current.pgvectorEnrichmentEnabled) {
            val zdt = Instant.now().atZone(ZoneId.systemDefault())
            val action = if (preset == SnoozePreset.ONE_WEEK) "snoozed_week" else "snoozed_day"
            val ttl = if (preset == SnoozePreset.ONE_WEEK) 7 else 1
            distiller.recordWellnessFeedback(action, tracker.sessionMinutes, zdt.dayOfWeek.value - 1, zdt.hour, topic = entry.topic, ttlDays = ttl)
            scope.launch { flushInsightsAsync() }
        }
    }

    fun clearSnooze(topic: String) {
        snoozeLedger.clear(topic)
        persistSnoozes()
    }

    fun clearAllSnoozes() {
        snoozeLedger.clearAll()
        persistSnoozes()
    }

    fun triggerTestBreakReminder() {
        val isDe = Locale.getDefault().language.equals("de", ignoreCase = true)
        val env = tracker.buildReminderEnvelope(
            nowMs = System.currentTimeMillis(),
            sessionMin = maxOf(tracker.sessionMinutes, if (isTv) 92 else 47),
            haSuggestsVentilation = biasController.haSuggestsVentilation(),
            german = isDe,
            idOverride = "eye_care_test_${System.currentTimeMillis()}",
        )
        showBreakOverlay(env)
    }

    fun handleWellbeingAction(actionId: String): Boolean {
        val parsed = de.faserf.notify.wellbeing.WellbeingReminderEngine.parseAction(actionId) ?: return false
        val (verb, kind) = parsed
        if (verb == "ack") acknowledgeWellbeing(kind) else snoozeWellbeing(kind, 5)
        tracker.onDismissed(System.currentTimeMillis())
        dismissBreakOverlay()
        return true
    }

    fun showBreakOverlay(envelope: NotificationEnvelope) {
        breakPresenter.show(envelope)
    }

    fun dismissBreakOverlay(immediate: Boolean = false) {
        breakPresenter.dismiss(immediate)
    }

    suspend fun flushInsightsAsync(): JSONObject {
        lastInsightFlushMs = System.currentTimeMillis()
        val batch = distiller.drainBatchJson() ?: return JSONObject().put("ok", true).put("sent", 0)
        val resp = ecosystem.hermesDomainClient.hub.pushLauncherInsights(batch)
        return resp ?: JSONObject().put("ok", false).put("queued_offline", true)
    }

    private suspend fun syncEnrichmentFromHub(weekday: Int, hour: Int) {
        val obj = ecosystem.hermesDomainClient.getLauncherEnrichment(if (isTv) "tv" else "phone", weekday, hour) ?: return
        val profile = LauncherEnrichmentProfile.fromJson(obj)
        applyEnrichment(profile)
        prefs.edit().putString(KEY_ENRICHMENT, profile.toJson().toString()).apply()
    }

    private fun applyEnrichment(profile: LauncherEnrichmentProfile) {
        _enrichment.value = profile
        tracker.adaptiveOffsetMinutes = profile.adaptiveBreakOffsetMin
        snoozeLedger.mergeRemoteMap(profile.activeTopicSnoozes)
        persistSnoozes()
        app.flick.tv.phone.AtAGlanceIntelligenceEngine.closedLoopBoostedProviders = profile.boostedProviders.toSet()
        de.faserf.common.SmartFeedEngine.preferredEveningPreset = profile.preferredEveningPreset
    }

    private fun persistSnoozes() {
        prefs.edit().putString(KEY_SNOOZES, snoozeLedger.toJson().toString()).apply()
    }

    fun formattedSnoozes(): List<Pair<String, String>> {
        val fmt = DateTimeFormatter.ofPattern("dd.MM HH:mm")
        return snoozeLedger.activeSnoozes().map { s ->
            val lbl = Instant.ofEpochMilli(s.untilMs).atZone(ZoneId.systemDefault()).format(fmt)
            s.topic to lbl
        }
    }

    fun acknowledgeWellbeing(kind: WellbeingKind, minCooldownMinutes: Int = 0) {
        val devId = ecosystem.configStore.current.deviceId.ifBlank { if (isTv) "android_tv" else "android_phone" }
        wellbeingSync.acknowledge(kind, minCooldownMinutes = minCooldownMinutes)
        scope.launch { wellbeingSync.pushAcknowledge(kind, devId) }
    }

    fun snoozeWellbeing(kind: WellbeingKind, minutes: Int = 5) {
        val devId = ecosystem.configStore.current.deviceId.ifBlank { if (isTv) "android_tv" else "android_phone" }
        wellbeingSync.snooze(kind, minutes)
        scope.launch { wellbeingSync.pushSnooze(kind, devId, minutes) }
    }

    fun statusJson(): JSONObject {
        val drv = driver.currentStatus
        val tgt = _targetState.value
        return JSONObject()
            .put("ok", true)
            .put("is_tv", isTv)
            .put("enabled", ecosystem.tuning.current.eyeCareEnabled)
            .put("stage", tgt.stageLabel)
            .put("driver_mode", drv.mode)
            .put("driver_active", drv.active)
            .put("kelvin", drv.kelvin)
            .put("extra_dim_pct", drv.extraDimPct)
            .put("grayscale_active", drv.grayscaleActive)
            .put("overlay_attached", drv.overlayAttached)
            .put("reading_scale_multiplier", tgt.readingScaleMultiplier.toDouble())
            .put("cinema_paused", tgt.cinemaPaused)
            .put("session_minutes", tracker.sessionMinutes)
            .put("effective_limit_min", tracker.effectiveLimitMinutes)
            .put("adaptive_offset_min", tracker.adaptiveOffsetMinutes)
            .put("reminders_today", tracker.remindersTodayCount)
            .put("bias_light_active", biasController.isBiasActive)
            .put("ha_suggests_ventilation", biasController.haSuggestsVentilation())
            .put("has_write_secure_settings", drv.hasWriteSecureSettings)
            .put("has_overlay_permission", drv.hasOverlayPermission)
            .put("has_native_night_display", drv.hasNativeNightDisplay)
            .put("pending_insights", distiller.pendingCount())
            .put("wellbeing_reminders", wellbeingSync.snapshotJson().optJSONArray("reminders"))
            .put("active_snoozes", snoozeLedger.toJson().optJSONArray("snoozes"))
    }

    companion object {
        private const val PREFS_NAME = "faserf_eye_care_state"
        private const val KEY_SNOOZES = "topic_snoozes_json"
        private const val KEY_WELLBEING_STATE = "wellbeing_state_json"
        private const val KEY_ENRICHMENT = "enrichment_profile_json"
        private const val TICK_INTERVAL_MS = 30_000L
        private const val TV_POST_WAKE_GRACE_MS = 20L * 60_000L
        private const val PHONE_POST_WAKE_GRACE_MS = 10L * 60_000L
        private const val MIN_GLOBAL_PROMPT_GAP_MS = 15L * 60_000L
        private const val FLUSH_INTERVAL_MS = 15L * 60_000L
        private const val ENRICHMENT_SYNC_INTERVAL_MS = 4L * 3_600_000L
    }
}
