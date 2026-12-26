// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.widget.Toast
import de.faserf.automation.ActionSpec
import de.faserf.automation.ActionStepResult
import de.faserf.automation.AlarmEventKind
import de.faserf.automation.AudioControlKind
import de.faserf.automation.AutomationActionExecutor
import de.faserf.automation.AutomationEngine
import de.faserf.automation.AutomationEvent
import de.faserf.automation.AutomationKeyValueStore
import de.faserf.automation.AutomationRule
import de.faserf.automation.AutomationRuleStore
import de.faserf.automation.AutomationVariableStore
import de.faserf.automation.IntentTargetKind
import de.faserf.automation.MediaActionKind
import de.faserf.automation.MediaLifecycleKind
import de.faserf.automation.PermissionsHealthInspector
import de.faserf.automation.SensorGestureKind
import de.faserf.automation.SmartAutomationPresets
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.HaMqttDiscovery
import de.faserf.common.MqttClientManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Calendar

private class PrefsAutomationStore(context: Context) : AutomationKeyValueStore {
    private val prefs = context.applicationContext.getSharedPreferences("faserf_automation_rules", Context.MODE_PRIVATE)
    override fun getString(key: String, defaultValue: String): String = prefs.getString(key, defaultValue) ?: defaultValue
    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }
}

/**
 * Process-wide event-driven bridge connecting Android triggers (`Accessibility`, `NotificationListener`,
 * `NetworkCallback`, battery/screen, `fullFleet` telephony) to [AutomationEngine] with `0%` idle polling.
 */
object AutomationRuntimeBridge {
    private const val TAG = "AutomationBridge"
    private val fallbackScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var appContext: Context? = null
    @Volatile private var activeScope: CoroutineScope = fallbackScope
    @Volatile private var configStore: EcosystemConfigStore? = null
    @Volatile private var adbClient: LoopbackAdbClient? = null
    @Volatile private var mqttClient: MqttClientManager? = null
    @Volatile private var savedMediaVolume: Int? = null

    @Volatile
    var engine: AutomationEngine? = null
        private set

    @Synchronized
    fun ensureInitialized(context: Context): AutomationEngine {
        val ctx = context.applicationContext
        this.appContext = ctx
        if (this.configStore == null) {
            this.configStore = EcosystemConfigStore.get(ctx)
        }
        if (this.adbClient == null) {
            this.adbClient = LoopbackAdbClient(java.io.File(ctx.filesDir, "adb"))
        }
        engine?.let { return it }
        val kv = PrefsAutomationStore(ctx)
        val ruleStore = AutomationRuleStore(kv)
        val eng = AutomationEngine(
            scope = activeScope,
            executor = AutomationActionExecutor(::executeAction),
            ruleStore = ruleStore,
            variables = AutomationVariableStore(kv),
            confirmationRequester = { rule, onApprove ->
                AutomationConfirmationBroker.requestConfirmation(ctx, rule, onApprove)
            },
        )
        val existing = eng.rules.value
        val defaults = SmartAutomationPresets.all() + DevAccessPresenceCoordinator.buildDefaultRules()
        if (existing.isEmpty()) {
            eng.setRules(defaults)
        } else {
            val existingIds = existing.map { it.id }.toSet()
            val missing = defaults.filter { it.id !in existingIds }
            if (missing.isNotEmpty()) eng.setRules(existing + missing)
        }
        engine = eng
        runCatching { AutomationSensorMonitor.syncWithRules(ctx, eng.rules.value) }
        runCatching { AutomationScheduleReceiver.syncWithRules(ctx, eng.rules.value) }
        runCatching { GoogleClockAlarmMonitor.register(ctx) }
        runCatching { DistinctChimePlayer.ensureDoorbellChannel(ctx) }
        runCatching { HomePresenceMonitor.evaluateCurrentState(ctx, configStore?.current, activeScope) }
        runCatching { AutomationPhoneObservers.registerOnce(ctx, configStore, activeScope) }
        FaserfLogger.i(TAG, "AutomationRuntimeBridge initialized (${eng.rules.value.size} rules)")
        return eng
    }

    fun init(
        context: Context,
        configStore: EcosystemConfigStore,
        adb: LoopbackAdbClient,
        mqtt: MqttClientManager,
        scope: CoroutineScope,
    ) {
        val ctx = context.applicationContext
        this.appContext = ctx
        this.configStore = configStore
        this.adbClient = adb
        this.mqttClient = mqtt
        this.activeScope = scope
        ensureInitialized(ctx)
        HomePresenceMonitor.evaluateCurrentState(ctx, configStore.current, scope)
    }

    fun dispatchForegroundApp(packageName: String) {
        if (packageName.isBlank()) return
        evaluateAsync(AutomationEvent(foregroundPackage = packageName, hourOfDay = currentHour()))
    }

    fun dispatchNotification(packageName: String, text: String) {
        if (text.isBlank()) return
        evaluateAsync(AutomationEvent(notificationPackage = packageName, notificationText = text, hourOfDay = currentHour()))
    }

    fun dispatchMediaMetadata(title: String, artist: String) {
        val combined = "$title $artist".trim()
        if (combined.isBlank()) return
        evaluateAsync(AutomationEvent(mediaTitleOrText = combined, hourOfDay = currentHour()))
    }

    fun dispatchNetworkTransport(transport: String, ssid: String = "", atHome: Boolean = false) =
        evaluateAsync(
            AutomationEvent(networkTransport = transport, wifiSsid = ssid, isAtHomeWifi = atHome, tailscaleConnected = HomePresenceMonitor.lastTailnetActive, hourOfDay = currentHour()),
        )

    fun dispatchBatteryState(percent: Int, isCharging: Boolean) {
        evaluateAsync(AutomationEvent(batteryPercent = percent, isCharging = isCharging, hourOfDay = currentHour()))
    }

    fun dispatchScreenState(screenOn: Boolean) {
        evaluateAsync(AutomationEvent(screenOn = screenOn, hourOfDay = currentHour()))
    }

    fun dispatchBootCompleted() {
        evaluateAsync(AutomationEvent(isBoot = true, hourOfDay = currentHour()))
        dispatchBootOrWake("boot")
    }

    fun dispatchBootOrWake(kind: String) {
        val eng = engine ?: return
        BootIdleMonitor.arm(kind, eng.rules.value, activeScope) { firedKind, idleSec ->
            evaluateAsync(
                AutomationEvent(
                    bootOrWakeKind = firedKind,
                    bootOrWakeIdleSeconds = idleSec,
                    isAtHomeWifi = HomePresenceMonitor.lastAtHome,
                    wifiSsid = HomePresenceMonitor.lastSsid,
                    hourOfDay = currentHour(),
                ),
            )
        }
    }

    fun notifyUserInteraction(reason: String) {
        BootIdleMonitor.recordInteraction(reason)
    }

    fun dispatchTelephonyEvent(incomingCall: Boolean, smsText: String = "") {
        evaluateAsync(AutomationEvent(incomingCall = incomingCall, smsText = smsText, hourOfDay = currentHour()))
    }

    fun dispatchCustomBroadcast(action: String) {
        if (action.isBlank()) return
        evaluateAsync(AutomationEvent(broadcastAction = action, shortcutOrNfcId = action, hourOfDay = currentHour()))
    }

    fun dispatchSensorGesture(kind: SensorGestureKind, value: Float) {
        evaluateAsync(AutomationEvent(sensorGesture = kind, sensorValue = value, hourOfDay = currentHour()))
    }

    fun dispatchCronFired(expression: String) {
        if (expression.isBlank()) return
        evaluateAsync(AutomationEvent(cronFiredExpression = expression, hourOfDay = currentHour()))
    }

    fun dispatchQuickTileTapped(slot: Int) {
        evaluateAsync(AutomationEvent(quickTileSlot = slot, hourOfDay = currentHour()))
    }

    fun dispatchAlarmClockEvent(event: AlarmEventKind, packageName: String, label: String = "") =
        evaluateAsync(
            AutomationEvent(alarmEvent = event, alarmPackage = packageName, alarmLabel = label, isAtHomeWifi = HomePresenceMonitor.lastAtHome, wifiSsid = HomePresenceMonitor.lastSsid, hourOfDay = currentHour()),
        )

    fun dispatchHaEntityState(entityId: String, state: String) {
        if (entityId.isBlank()) return
        evaluateAsync(
            AutomationEvent(haEntityId = entityId, haEntityState = state, isAtHomeWifi = HomePresenceMonitor.lastAtHome, wifiSsid = HomePresenceMonitor.lastSsid, dayOfWeek = AutomationSystemMonitors.currentDayOfWeekToken(), hourOfDay = currentHour()),
        )
    }

    fun dispatchUrlDomain(urlOrDomain: String) {
        if (urlOrDomain.isBlank()) return
        evaluateAsync(
            AutomationEvent(
                activeUrlOrDomain = urlOrDomain,
                isAtHomeWifi = HomePresenceMonitor.lastAtHome,
                wifiSsid = HomePresenceMonitor.lastSsid,
                dayOfWeek = AutomationSystemMonitors.currentDayOfWeekToken(),
                hourOfDay = currentHour(),
            ),
        )
    }

    fun dispatchBedtimeMode(active: Boolean) {
        evaluateAsync(
            AutomationEvent(
                bedtimeModeActive = active,
                isAtHomeWifi = HomePresenceMonitor.lastAtHome,
                wifiSsid = HomePresenceMonitor.lastSsid,
                dayOfWeek = AutomationSystemMonitors.currentDayOfWeekToken(),
                hourOfDay = currentHour(),
            ),
        )
    }

    fun dispatchHaNumericState(entityId: String, value: Double) {
        if (entityId.isBlank()) return
        evaluateAsync(
            AutomationEvent(
                haEntityId = entityId,
                haNumericValue = value,
                isAtHomeWifi = HomePresenceMonitor.lastAtHome,
                wifiSsid = HomePresenceMonitor.lastSsid,
                dayOfWeek = AutomationSystemMonitors.currentDayOfWeekToken(),
                hourOfDay = currentHour(),
            ),
        )
    }

    fun dispatchNotificationActionButton(actionId: String) {
        if (actionId.isBlank()) return
        evaluateAsync(
            AutomationEvent(
                notificationActionId = actionId,
                isAtHomeWifi = HomePresenceMonitor.lastAtHome,
                wifiSsid = HomePresenceMonitor.lastSsid,
                dayOfWeek = AutomationSystemMonitors.currentDayOfWeekToken(),
                hourOfDay = currentHour(),
            ),
        )
    }

    fun dispatchMediaPlaybackLifecycle(kind: MediaLifecycleKind, source: String = "") {
        evaluateAsync(
            AutomationMediaExecutor.buildMediaLifecycleEvent(
                kind, source, HomePresenceMonitor.lastAtHome, HomePresenceMonitor.lastSsid,
                AutomationSystemMonitors.currentDayOfWeekToken(), currentHour(),
            ),
        )
    }

    fun dispatchSponsorBlockTriggered(category: String) {
        if (category.isBlank()) return
        evaluateAsync(
            AutomationMediaExecutor.buildSponsorBlockEvent(
                category, HomePresenceMonitor.lastAtHome, HomePresenceMonitor.lastSsid,
                AutomationSystemMonitors.currentDayOfWeekToken(), currentHour(),
            ),
        )
    }

    fun dispatchSleepTimerFinished() {
        evaluateAsync(
            AutomationMediaExecutor.buildSleepTimerFinishedEvent(
                HomePresenceMonitor.lastAtHome, HomePresenceMonitor.lastSsid,
                AutomationSystemMonitors.currentDayOfWeekToken(), currentHour(),
            ),
        )
    }

    fun dispatchCastSessionChanged(connected: Boolean, targetName: String = "") {
        evaluateAsync(
            AutomationMediaExecutor.buildCastSessionChangedEvent(
                connected, targetName, HomePresenceMonitor.lastAtHome, HomePresenceMonitor.lastSsid,
                AutomationSystemMonitors.currentDayOfWeekToken(), currentHour(),
            ),
        )
    }

    suspend fun executeApprovedRule(ruleId: String) {
        engine?.executeApprovedRule(ruleId)
    }

    fun syncMonitors() {
        val ctx = appContext ?: return
        val rules = engine?.rules?.value.orEmpty()
        AutomationSensorMonitor.syncWithRules(ctx, rules)
        AutomationScheduleReceiver.syncWithRules(ctx, rules)
    }

    suspend fun autoGrantAllPermissions(isFullFleet: Boolean = false): Map<String, Boolean> {
        val ctx = appContext ?: return emptyMap()
        val cfg = configStore?.current
        val isTv = ctx.packageManager.hasSystemFeature("android.software.leanback")
        val cmds = buildList {
            if (isTv) {
                addAll(DefaultHomePersistence.resolveDefaultHomeCommands(ctx.packageName))
            }
            addAll(
                PermissionsHealthInspector.buildAutoGrantCommands(
                    packageName = ctx.packageName,
                    accessibilityServiceComponent = "${ctx.packageName}/${LauncherAccessibilityService::class.java.name}",
                    notificationListenerComponent = "${ctx.packageName}/${LauncherNotificationListenerService::class.java.name}",
                    isFullFleet = isFullFleet,
                ),
            )
        }
        val out = linkedMapOf<String, Boolean>()
        for (cmd in cmds) {
            val res = PrivilegeCommandExecutor.execute(
                context = ctx,
                command = cmd,
                preferredMode = PrivilegeMode.AUTO,
                adbClient = adbClient,
                adbHost = cfg?.localAdbHost?.ifBlank { "127.0.0.1" } ?: "127.0.0.1",
                adbPort = cfg?.localAdbPort?.takeIf { it > 0 } ?: 5555,
            )
            out[cmd] = res.succeeded
        }
        if (isTv && (DefaultHomePersistence.isHomeRoleOrDefaultHeld(ctx) || out.entries.any { it.key.contains("ROLE_HOME") || it.key.contains("set-home-activity") && it.value })) {
            DefaultHomePersistence.markConfigured(ctx, true)
        }
        return out
    }

    suspend fun restoreDefaultHomeOnTvIfNeeded(): Boolean {
        val ctx = appContext ?: return false
        val isTv = ctx.packageManager.hasSystemFeature("android.software.leanback")
        if (!isTv) return false
        if (DefaultHomePersistence.isHomeRoleOrDefaultHeld(ctx)) {
            DefaultHomePersistence.markConfigured(ctx, true)
            return true
        }
        if (!DefaultHomePersistence.isConfigured(ctx)) return false
        val cfg = configStore?.current
        return DefaultHomePersistence.attemptPrivilegedRestore(
            context = ctx,
            adbClient = adbClient,
            adbHost = cfg?.localAdbHost?.ifBlank { "127.0.0.1" } ?: "127.0.0.1",
            adbPort = cfg?.localAdbPort?.takeIf { it > 0 } ?: 5555,
        )
    }

    suspend fun autoGrantTvPermissions(): Map<String, Boolean> {
        val ctx = appContext ?: return emptyMap()
        val adb = adbClient ?: return emptyMap()
        val cfg = configStore?.current ?: return emptyMap()
        val host = cfg.localAdbHost.ifBlank { "127.0.0.1" }
        val port = cfg.localAdbPort.takeIf { it > 0 } ?: 5555
        return PermissionsHealthInspector.autoGrantOnTvViaLoopbackAdb(
            packageName = ctx.packageName,
            accessibilityServiceComponent = "${ctx.packageName}/${LauncherAccessibilityService::class.java.name}",
            notificationListenerComponent = "${ctx.packageName}/${LauncherNotificationListenerService::class.java.name}",
            shellExecutor = { cmd -> adb.shell(cmd, host, port) },
        )
    }

    private fun evaluateAsync(event: AutomationEvent) {
        val eng = engine ?: return
        val enriched = if (event.dayOfWeek.isBlank()) event.copy(dayOfWeek = AutomationSystemMonitors.currentDayOfWeekToken()) else event
        activeScope.launch {
            runCatching { eng.evaluate(enriched) }
                .onFailure { err -> FaserfLogger.w(TAG, "Rule evaluation warning: ${err.message}", err) }
        }
    }

    private suspend fun executeAction(rule: AutomationRule, action: ActionSpec): ActionStepResult {
        val ctx = appContext ?: return ActionStepResult(action::class.java.simpleName, false, "Context not ready")
        val totalSteps = rule.actions.size
        val stepIndex = rule.actions.indexOfFirst { it === action }.takeIf { it >= 0 } ?: 0
        if (totalSteps >= 2) RoutineLiveProgressNotifier.publishStep(ctx, rule.id, rule.name, stepIndex, totalSteps)
        val result = when (action) {
            is ActionSpec.ExplicitBroadcastIntent -> executeExplicitIntent(ctx, action)
            is ActionSpec.AudioVolumeDnd -> executeAudioControl(ctx, action)
            is ActionSpec.MediaTransportAction -> executeMediaAction(ctx, action)
            is ActionSpec.LocalOrTvNotice -> {
                activeScope.launch(Dispatchers.Main) { Toast.makeText(ctx, action.message, Toast.LENGTH_SHORT).show() }
                ActionStepResult("notice", true, action.message)
            }
            is ActionSpec.LoopbackAdbCommand -> {
                val cfg = configStore?.current
                val adb = adbClient
                if (adb == null || cfg == null) return ActionStepResult("adb", false, "ADB unavailable")
                val res = adb.shell(action.command, cfg.localAdbHost.ifBlank { "127.0.0.1" }, cfg.localAdbPort.takeIf { it > 0 } ?: 5555)
                ActionStepResult("adb", res.isSuccess, res.getOrDefault(res.exceptionOrNull()?.message.orEmpty()))
            }
            is ActionSpec.HaServiceCall -> executeHaCall(action)
            else -> AutomationActionExecutors.executeExtended(ctx, action, engine?.variables ?: AutomationVariableStore(), configStore, adbClient, mqttClient)
        }
        if (totalSteps >= 2 && stepIndex >= totalSteps - 1) RoutineLiveProgressNotifier.finish(ctx, rule.id)
        return result
    }

    private suspend fun executeExplicitIntent(ctx: Context, spec: ActionSpec.ExplicitBroadcastIntent): ActionStepResult {
        val intent = Intent(spec.action).apply {
            setClassName(spec.targetPackage, spec.targetClass)
            spec.extras.forEach { (k, v) -> putExtra(k, v) }
        }
        val ok = runCatching {
            when (spec.target) {
                IntentTargetKind.BROADCAST_RECEIVER -> ctx.sendBroadcast(intent)
                IntentTargetKind.ACTIVITY -> ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                IntentTargetKind.SERVICE -> ctx.startService(intent)
            }
            true
        }.getOrElse { err ->
            FaserfLogger.w(TAG, "Explicit intent failed for ${spec.targetClass}", err)
            false
        }
        if (ok) return ActionStepResult("intent:${spec.action}", true, spec.targetClass)
        if (spec.quickTileFallback.isNotBlank()) {
            val adb = adbClient
            val cfg = configStore?.current
            if (adb != null && cfg != null) {
                val res = adb.shell(spec.quickTileFallback, cfg.localAdbHost.ifBlank { "127.0.0.1" }, cfg.localAdbPort.takeIf { it > 0 } ?: 5555)
                return ActionStepResult("quick_tile_fallback", res.isSuccess, spec.quickTileFallback)
            }
        }
        return ActionStepResult("intent:${spec.action}", false, "No fallback available")
    }

    private fun executeAudioControl(ctx: Context, spec: ActionSpec.AudioVolumeDnd): ActionStepResult {
        val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return when (spec.control) {
            AudioControlKind.MUTE_MEDIA -> {
                if (savedMediaVolume == null) savedMediaVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                ActionStepResult("mute_media", true)
            }
            AudioControlKind.RESTORE_MEDIA -> {
                savedMediaVolume?.let { audio.setStreamVolume(AudioManager.STREAM_MUSIC, it, 0) }
                savedMediaVolume = null
                ActionStepResult("restore_media", true)
            }
            AudioControlKind.SET_MEDIA_VOLUME -> {
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val target = ((spec.volumePercent ?: 50).coerceIn(0, 100) * max) / 100
                if (target > 0) runCatching { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0) }
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                ActionStepResult("set_volume", true, "${spec.volumePercent}%")
            }
            AudioControlKind.ENABLE_DND -> {
                if (nm.isNotificationPolicyAccessGranted) nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                ActionStepResult("enable_dnd", nm.isNotificationPolicyAccessGranted)
            }
            AudioControlKind.DISABLE_DND -> {
                if (nm.isNotificationPolicyAccessGranted) nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                ActionStepResult("disable_dnd", nm.isNotificationPolicyAccessGranted)
            }
        }
    }

    private fun executeMediaAction(ctx: Context, spec: ActionSpec.MediaTransportAction): ActionStepResult {
        val cmd = when (spec.action) {
            MediaActionKind.PLAY_PAUSE -> "play_pause"
            MediaActionKind.PAUSE -> "pause"
            MediaActionKind.RESUME -> "play"
            MediaActionKind.NEXT -> "next"
            MediaActionKind.PREVIOUS -> "prev"
        }
        if (spec.action == MediaActionKind.RESUME) {
            return executeResumeMusicHubFirst(ctx)
        }
        val ok = LauncherNotificationListenerService.sendTransportCommand(ctx, cmd)
        return ActionStepResult("media:$cmd", ok)
    }

    private fun executeResumeMusicHubFirst(ctx: Context): ActionStepResult {
        // Priority 1: Native Music Hub deep-link / internal playback
        val hubLaunched = runCatching {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("faserf-app://music?autoplay=1")).setPackage(ctx.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
        val sessionPlayed = LauncherNotificationListenerService.sendTransportCommand(ctx, "play")
        if (hubLaunched || sessionPlayed) return ActionStepResult("media:resume_music_hub", true, if (hubLaunched) "faserf-app://music" else "media_session")
        for (pkg in listOf("com.spotify.tv.android", "com.google.android.youtube.tvmusic")) {
            val launch = (ctx.packageManager.getLeanbackLaunchIntentForPackage(pkg) ?: ctx.packageManager.getLaunchIntentForPackage(pkg)) ?: continue
            runCatching { ctx.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return ActionStepResult("media:resume_fallback", true, pkg)
        }
        return ActionStepResult("media:resume", false, "No music player available")
    }

    private suspend fun executeHaCall(spec: ActionSpec.HaServiceCall): ActionStepResult =
        AutomationHaExecutor.executeHaServiceCall(spec, configStore, mqttClient)

    private fun currentHour(): Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
}
