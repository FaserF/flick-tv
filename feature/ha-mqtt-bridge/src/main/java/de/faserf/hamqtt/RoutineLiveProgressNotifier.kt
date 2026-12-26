// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import de.faserf.automation.ActionSpec
import de.faserf.automation.ActionStepResult
import de.faserf.automation.AudioControlKind
import de.faserf.automation.AutomationRule
import de.faserf.automation.DeviceControlKind
import de.faserf.automation.MediaActionKind
import de.faserf.notify.NotificationStyle
import de.faserf.notify.android.FaserfNotificationChannelRegistry
import de.faserf.notify.android.ProgressPointSpec
import de.faserf.notify.android.ProgressSegmentSpec
import de.faserf.notify.android.RichNotificationAction
import de.faserf.notify.android.RichNotificationDispatcher
import de.faserf.notify.android.RichNotificationRequest
import kotlinx.coroutines.CancellationException
import java.util.concurrent.ConcurrentHashMap

internal enum class StepOutcome { SUCCEEDED, FAILED, SKIPPED }

internal data class RoutineStepCopy(
    val title: String,
    val subText: String,
    val body: String,
    val bigText: String,
    val shortText: String,
)

internal data class RoutineSummaryCopy(
    val title: String,
    val subText: String,
    val body: String,
    val bigText: String,
    val inboxLines: List<String>,
)

/**
 * Publishes informative Android 16–18 segmented `ProgressStyle` Live Updates for multi-step
 * automation runs with branded icons, trigger context, color-coded step segments, and one
 * cohesive failure summary (never flickering or overwriting errors mid-run).
 */
internal object RoutineLiveProgressNotifier {
    private const val PROGRESS_TIMEOUT_MS = 45_000L
    private const val FAILURE_SUMMARY_TIMEOUT_MS = 120_000L
    private const val COLOR_OK = 0xFF10B981.toInt()
    private const val COLOR_ACTIVE = 0xFF38BDF8.toInt()
    private const val COLOR_FAIL = 0xFFF97316.toInt()
    private const val COLOR_SKIP = 0xFF94A3B8.toInt()
    private const val COLOR_PENDING = 0xFF334155.toInt()

    private class RunTracker(
        val totalSteps: Int,
        val isExitPhase: Boolean,
        val stepStatuses: MutableMap<Int, StepOutcome> = ConcurrentHashMap(),
        val failures: MutableList<Pair<String, String>> = mutableListOf(),
    )

    private val activeRuns = ConcurrentHashMap<String, RunTracker>()

    fun notificationIdFor(ruleId: String): Int = 7100 + (ruleId.hashCode() and 0x0FFF)

    suspend fun runWithProgress(
        context: Context,
        rule: AutomationRule,
        action: ActionSpec,
        block: suspend () -> ActionStepResult,
    ): ActionStepResult {
        val mainIdx = rule.actions.indexOfFirst { it === action }
        val exitIdx = if (mainIdx < 0) rule.exitActions.indexOfFirst { it === action } else -1
        val isExitPhase = exitIdx >= 0
        val totalSteps = if (isExitPhase) rule.exitActions.size else rule.actions.size
        val stepIndex = (if (isExitPhase) exitIdx else mainIdx).takeIf { it >= 0 } ?: 0
        val isDe = NotificationUxHelpers.isGermanLocale()
        val runKey = "${rule.id}:${if (isExitPhase) "exit" else "main"}"

        if (totalSteps >= 2) {
            val tracker = if (stepIndex == 0) {
                RunTracker(totalSteps, isExitPhase).also { activeRuns[runKey] = it }
            } else {
                activeRuns.getOrPut(runKey) { RunTracker(totalSteps, isExitPhase) }
            }
            publishStep(context, rule, action, stepIndex, totalSteps, isExitPhase, isDe, tracker.stepStatuses)
        }

        val result = try {
            block()
        } catch (err: Exception) {
            if (err is CancellationException) {
                activeRuns.remove(runKey)
                runCatching { RichNotificationDispatcher.cancel(context, notificationIdFor(rule.id)) }
                throw err
            }
            ActionStepResult(action::class.java.simpleName, false, err.message ?: "Action failed")
        }

        if (totalSteps >= 2) {
            val tracker = activeRuns.getOrPut(runKey) { RunTracker(totalSteps, isExitPhase) }
            val actionLabel = describeAction(action, isDe)
            when {
                result.succeeded && result.detail.startsWith("skipped_", ignoreCase = true) ->
                    tracker.stepStatuses[stepIndex] = StepOutcome.SKIPPED
                result.succeeded ->
                    tracker.stepStatuses[stepIndex] = StepOutcome.SUCCEEDED
                else -> {
                    tracker.stepStatuses[stepIndex] = StepOutcome.FAILED
                    val reason = formatFailureReason(result.detail.ifBlank { result.actionSummary }, isDe)
                    synchronized(tracker.failures) { tracker.failures.add(actionLabel to reason) }
                }
            }
            if (stepIndex >= totalSteps - 1) {
                activeRuns.remove(runKey)
                val failuresSnapshot = synchronized(tracker.failures) { tracker.failures.toList() }
                val succeededCount = tracker.stepStatuses.values.count { it == StepOutcome.SUCCEEDED }
                val skippedCount = tracker.stepStatuses.values.count { it == StepOutcome.SKIPPED }
                finish(
                    context = context,
                    rule = rule,
                    succeededSteps = succeededCount,
                    skippedSteps = skippedCount,
                    totalSteps = totalSteps,
                    failures = failuresSnapshot,
                    isExitPhase = isExitPhase,
                    isGerman = isDe,
                )
            }
        }
        return result
    }

    fun publishStep(
        context: Context,
        rule: AutomationRule,
        action: ActionSpec,
        stepIndex: Int,
        totalSteps: Int,
        isExitPhase: Boolean = false,
        isGerman: Boolean = NotificationUxHelpers.isGermanLocale(),
        stepStatuses: Map<Int, StepOutcome> = emptyMap(),
    ) {
        if (totalSteps < 2) return
        val batteryPct = if (rule.tags.any { it.equals("battery", ignoreCase = true) || it.equals("power", ignoreCase = true) }) {
            NotificationUxHelpers.batteryPercent(context)
        } else null
        val copy = buildStepCopy(
            ruleName = rule.name,
            ruleDescription = rule.description,
            action = action,
            stepIndex = stepIndex,
            totalSteps = totalSteps,
            isExitPhase = isExitPhase,
            isGerman = isGerman,
            batteryPct = batteryPct,
        )
        val currentStep = (stepIndex + 1).coerceIn(1, totalSteps)
        val clampedTotal = totalSteps.coerceAtMost(8)
        val scaledProgress = if (totalSteps > clampedTotal) {
            ((currentStep * clampedTotal) / totalSteps).coerceIn(1, clampedTotal)
        } else currentStep
        val id = notificationIdFor(rule.id)
        val openPi = NotificationUxHelpers.deepLinkIntent(context, "faserf-app://routines", id)
        val segments = buildSegments(clampedTotal, stepStatuses, (scaledProgress - 1).coerceAtLeast(0))
        val points = (1 until clampedTotal).map { ProgressPointSpec(position = it) }
        runCatching {
            RichNotificationDispatcher.publish(
                context,
                RichNotificationRequest(
                    channelId = FaserfNotificationChannelRegistry.CH_LIVE_UPDATES,
                    notificationId = id,
                    groupKey = "live_updates:routines",
                    groupSummaryTitle = if (isGerman) "Automationen" else "Automations",
                    smallIconRes = NotificationUxHelpers.resolveSmallIcon(context),
                    subText = copy.subText,
                    title = copy.title,
                    body = copy.body,
                    bigText = copy.bigText,
                    ongoing = true,
                    silent = true,
                    timeoutMs = PROGRESS_TIMEOUT_MS,
                    progress = scaledProgress,
                    progressMax = clampedTotal,
                    promotedShortText = copy.shortText,
                    contentIntent = openPi,
                    actionReceiverPackage = context.packageName,
                    progressSegments = segments,
                    progressPoints = points,
                    style = NotificationStyle.PROGRESS,
                    actions = listOf(
                        RichNotificationAction("auto:disable:${rule.id}", if (isGerman) "Deaktivieren" else "Disable"),
                        RichNotificationAction("dismiss", if (isGerman) "Schließen" else "Dismiss"),
                    ),
                ),
            )
        }
    }

    fun finish(
        context: Context,
        rule: AutomationRule,
        succeededSteps: Int,
        skippedSteps: Int = 0,
        totalSteps: Int,
        failures: List<Pair<String, String>>,
        isExitPhase: Boolean = false,
        isGerman: Boolean = NotificationUxHelpers.isGermanLocale(),
    ) {
        val id = notificationIdFor(rule.id)
        val batteryPct = if (rule.tags.any { it.equals("battery", ignoreCase = true) || it.equals("power", ignoreCase = true) }) {
            NotificationUxHelpers.batteryPercent(context)
        } else null
        val summary = buildCompletionSummaryCopy(
            ruleName = rule.name,
            succeededSteps = succeededSteps,
            skippedSteps = skippedSteps,
            totalSteps = totalSteps,
            failures = failures,
            isExitPhase = isExitPhase,
            isGerman = isGerman,
            batteryPct = batteryPct,
        )
        if (summary == null) {
            runCatching { RichNotificationDispatcher.endLiveUpdate(context, id, cancelAfter = true) }
            return
        }
        val openPi = NotificationUxHelpers.deepLinkIntent(context, "faserf-app://routines", id)
        runCatching {
            RichNotificationDispatcher.endLiveUpdate(
                context = context,
                notificationId = id,
                cancelAfter = false,
                forceFinalIfMissing = true,
                finalRequest = RichNotificationRequest(
                    channelId = FaserfNotificationChannelRegistry.CH_AUTO_SILENT,
                    notificationId = id,
                    groupKey = "live_updates:routines",
                    groupSummaryTitle = if (isGerman) "Automationen" else "Automations",
                    smallIconRes = NotificationUxHelpers.resolveSmallIcon(context),
                    subText = summary.subText,
                    title = summary.title,
                    body = summary.body,
                    bigText = summary.bigText,
                    inboxLines = summary.inboxLines,
                    style = if (summary.inboxLines.size >= 2) NotificationStyle.INBOX else NotificationStyle.BIG_TEXT,
                    ongoing = false,
                    silent = true,
                    timeoutMs = FAILURE_SUMMARY_TIMEOUT_MS,
                    contentIntent = openPi,
                    actionReceiverPackage = context.packageName,
                    actions = listOf(
                        RichNotificationAction("auto:open_routines", if (isGerman) "Öffnen" else "Open"),
                        RichNotificationAction("auto:disable:${rule.id}", if (isGerman) "Deaktivieren" else "Disable"),
                        RichNotificationAction("dismiss", if (isGerman) "Schließen" else "Dismiss"),
                    ),
                ),
            )
        }
    }

    internal fun buildSegments(
        clampedTotal: Int,
        stepStatuses: Map<Int, StepOutcome>,
        activeIndex: Int,
    ): List<ProgressSegmentSpec> = List(clampedTotal) { idx ->
        val color = when (stepStatuses[idx]) {
            StepOutcome.SUCCEEDED -> COLOR_OK
            StepOutcome.FAILED -> COLOR_FAIL
            StepOutcome.SKIPPED -> COLOR_SKIP
            null -> if (idx == activeIndex) COLOR_ACTIVE else COLOR_PENDING
        }
        ProgressSegmentSpec(length = 1, colorArgb = color)
    }

    internal fun buildSubText(batteryPct: Int?, isExitPhase: Boolean, isGerman: Boolean): String {
        val base = when {
            isExitPhase -> if (isGerman) "Wiederherstellen" else "Restoring"
            else -> "Automation"
        }
        return if (batteryPct != null) {
            val batt = if (isGerman) "$batteryPct% Akku" else "$batteryPct% Battery"
            "$base · $batt"
        } else base
    }

    fun buildStepCopy(
        ruleName: String,
        ruleDescription: String,
        action: ActionSpec,
        stepIndex: Int,
        totalSteps: Int,
        isExitPhase: Boolean = false,
        isGerman: Boolean = true,
        batteryPct: Int? = null,
    ): RoutineStepCopy {
        val safeTotal = totalSteps.coerceAtLeast(1)
        val currentStep = (stepIndex + 1).coerceIn(1, safeTotal)
        val actionText = describeAction(action, isGerman)
        val phaseLabel = if (isExitPhase) {
            if (isGerman) "Wiederherstellen" else "Restoring"
        } else {
            if (isGerman) "Schritt" else "Step"
        }
        val body = "$phaseLabel $currentStep/$safeTotal · $actionText"
        val bigText = buildString {
            append(body)
            val desc = ruleDescription.trim()
            if (desc.isNotEmpty()) {
                append("\n")
                append(desc)
            }
        }
        return RoutineStepCopy(
            title = ruleName.ifBlank { if (isGerman) "Automation aktiv" else "Automation active" },
            subText = buildSubText(batteryPct, isExitPhase, isGerman),
            body = body,
            bigText = bigText,
            shortText = "$currentStep/$safeTotal",
        )
    }

    internal fun buildCompletionSummaryCopy(
        ruleName: String,
        succeededSteps: Int,
        skippedSteps: Int,
        totalSteps: Int,
        failures: List<Pair<String, String>>,
        isExitPhase: Boolean,
        isGerman: Boolean,
        batteryPct: Int? = null,
    ): RoutineSummaryCopy? {
        if (failures.isEmpty()) return null
        val failCount = failures.size
        val firstNames = failures.take(2).joinToString(", ") { it.first }
        val more = if (failCount > 2) " (+${failCount - 2})" else ""
        val skipNote = if (skippedSteps > 0) {
            if (isGerman) " · $skippedSteps übersprungen" else " · $skippedSteps skipped"
        } else ""
        val verb = if (isExitPhase) {
            if (isGerman) "wiederhergestellt" else "restored"
        } else {
            if (isGerman) "ausgeführt" else "applied"
        }
        val body = if (isGerman) {
            "$succeededSteps/$totalSteps $verb$skipNote · $failCount fehlgeschlagen: $firstNames$more"
        } else {
            "$succeededSteps/$totalSteps $verb$skipNote · $failCount failed: $firstNames$more"
        }
        val lines = failures.take(6).map { (label, reason) -> "✗ $label — $reason" }
        val bigText = buildString {
            append(body)
            lines.forEach { append("\n").append(it) }
        }
        return RoutineSummaryCopy(
            title = ruleName.ifBlank { if (isGerman) "Automation" else "Automation" },
            subText = buildSubText(batteryPct, isExitPhase, isGerman),
            body = body,
            bigText = bigText,
            inboxLines = lines,
        )
    }

    internal fun formatFailureReason(detail: String, isGerman: Boolean): String {
        val raw = detail.trim()
        val low = raw.lowercase()
        return when {
            low.contains("permission") || low.contains("denied") || low.contains("security") || low.contains("write_secure") ->
                if (isGerman) "Berechtigung fehlt (Shizuku/ADB)" else "Permission missing (Shizuku/ADB)"
            low.contains("adb") || low.contains("shizuku") || low.contains("unavailable") || low.contains("not connected") ->
                if (isGerman) "Shizuku/ADB nicht verbunden" else "Shizuku/ADB not connected"
            low.contains("dnd") || low.contains("policy") ->
                if (isGerman) "DND-Zugriff fehlt" else "DND access missing"
            low.contains("timeout") || low.contains("timed out") ->
                if (isGerman) "Zeitüberschreitung" else "Timed out"
            low.startsWith("skipped_") ->
                if (isGerman) "Übersprungen" else "Skipped"
            raw.isEmpty() -> if (isGerman) "Fehlgeschlagen" else "Failed"
            else -> raw.take(60)
        }
    }

    fun describeAction(action: ActionSpec, isGerman: Boolean): String = when (action) {
        is ActionSpec.DeviceControlAction -> describeDeviceControl(action.kind, action.value, isGerman)
        is ActionSpec.AudioVolumeDnd -> when (action.control) {
            AudioControlKind.MUTE_MEDIA -> if (isGerman) "Medien stumm schalten" else "Mute media"
            AudioControlKind.RESTORE_MEDIA -> if (isGerman) "Medienlautstärke wiederherstellen" else "Restore media volume"
            AudioControlKind.SET_MEDIA_VOLUME -> if (isGerman) "Medienlautstärke auf ${action.volumePercent ?: 0}%" else "Set media volume to ${action.volumePercent ?: 0}%"
            AudioControlKind.ENABLE_DND -> if (isGerman) "Bitte nicht stören an" else "Enable Do Not Disturb"
            AudioControlKind.DISABLE_DND -> if (isGerman) "Bitte nicht stören aus" else "Disable Do Not Disturb"
        }
        is ActionSpec.MediaTransportAction -> when (action.action) {
            MediaActionKind.PLAY_PAUSE -> if (isGerman) "Wiedergabe umschalten" else "Toggle playback"
            MediaActionKind.PAUSE -> if (isGerman) "Wiedergabe pausieren" else "Pause media"
            MediaActionKind.RESUME -> if (isGerman) "Wiedergabe fortsetzen" else "Resume media"
            MediaActionKind.NEXT -> if (isGerman) "Nächster Titel" else "Next track"
            MediaActionKind.PREVIOUS -> if (isGerman) "Vorheriger Titel" else "Previous track"
        }
        is ActionSpec.TorchToggle -> if (action.enabled) {
            if (isGerman) "Taschenlampe an" else "Turn flashlight on"
        } else {
            if (isGerman) "Taschenlampe aus" else "Turn flashlight off"
        }
        is ActionSpec.LauncherSurfaceOrAmbilight -> when (action.target) {
            "webhook_saver" -> if (action.value == "zero_wake") {
                if (isGerman) "Hintergrund-Webhooks pausieren" else "Pause background webhooks"
            } else {
                if (isGerman) "Webhook-Sparmodus: ${action.value}" else "Webhook saver: ${action.value}"
            }
            else -> if (isGerman) "Launcher: ${action.target}" else "Launcher: ${action.target}"
        }
        is ActionSpec.HaServiceCall -> "Home Assistant: ${action.domain}.${action.service}"
        is ActionSpec.LoopbackAdbCommand -> if (isGerman) "Systembefehl (ADB)" else "System command (ADB)"
        is ActionSpec.LocalOrTvNotice -> if (isGerman) "Hinweis anzeigen" else "Show notice"
        is ActionSpec.ExplicitBroadcastIntent -> if (isGerman) "System-Aktion ausführen" else "Run system action"
        is ActionSpec.WaitDelay -> if (isGerman) "Warte ${(action.millis / 1000L).coerceAtLeast(1L)}s" else "Wait ${(action.millis / 1000L).coerceAtLeast(1L)}s"
        is ActionSpec.TailscaleToggle -> if (action.connect) {
            if (isGerman) "Tailscale verbinden" else "Connect Tailscale"
        } else {
            if (isGerman) "Tailscale trennen" else "Disconnect Tailscale"
        }
        is ActionSpec.SetPrivateDns -> if (isGerman) "Private DNS anpassen" else "Update Private DNS"
        is ActionSpec.AppLaunchOrStop -> if (action.stop) {
            if (isGerman) "App beenden: ${action.packageName}" else "Stop app: ${action.packageName}"
        } else {
            if (isGerman) "App öffnen: ${action.packageName}" else "Open app: ${action.packageName}"
        }
        else -> action::class.simpleName.orEmpty().ifBlank { if (isGerman) "Aktion" else "Action" }
    }

    private fun describeDeviceControl(kind: DeviceControlKind, value: String, de: Boolean): String {
        val on = value.equals("on", ignoreCase = true) || value.equals("true", ignoreCase = true)
        val off = value.equals("off", ignoreCase = true) || value.equals("false", ignoreCase = true)
        return when (kind) {
            DeviceControlKind.BATTERY_SAVER -> when {
                on -> if (de) "Energiesparmodus an" else "Battery Saver ON"
                off -> if (de) "Energiesparmodus aus" else "Battery Saver OFF"
                else -> if (de) "Energiesparmodus: $value" else "Battery Saver: $value"
            }
            DeviceControlKind.SUPPRESS_AOD -> when {
                on -> if (de) "Always-On-Display aus" else "Always-On Display OFF"
                off -> if (de) "Always-On-Display an" else "Always-On Display ON"
                else -> if (de) "Always-On-Display: $value" else "Always-On Display: $value"
            }
            DeviceControlKind.REFRESH_RATE -> if (de) "Bildrate ${value} Hz" else "Refresh rate ${value} Hz"
            DeviceControlKind.BRIGHTNESS -> {
                val pct = value.toIntOrNull()?.let { ((it.coerceIn(0, 255) * 100) / 255) }
                val label = if (pct != null) "$pct%" else value
                if (de) "Helligkeit $label" else "Brightness $label"
            }
            DeviceControlKind.SCREEN_TIMEOUT -> if (de) "Timeout ${value}s" else "Screen timeout ${value}s"
            DeviceControlKind.AUTO_SYNC -> when {
                on -> if (de) "Auto-Sync an" else "Auto-Sync ON"
                off -> if (de) "Auto-Sync aus" else "Auto-Sync OFF"
                else -> if (de) "Auto-Sync: $value" else "Auto-Sync: $value"
            }
            DeviceControlKind.BLUETOOTH_TOGGLE -> when {
                value.equals("off_if_idle", ignoreCase = true) -> if (de) "Bluetooth aus (frei)" else "Bluetooth off if idle"
                on -> if (de) "Bluetooth an" else "Bluetooth ON"
                off -> if (de) "Bluetooth aus" else "Bluetooth OFF"
                else -> if (de) "Bluetooth: $value" else "Bluetooth: $value"
            }
            DeviceControlKind.WIFI_TOGGLE -> if (on) {
                if (de) "WLAN an" else "Wi-Fi ON"
            } else if (off) {
                if (de) "WLAN aus" else "Wi-Fi OFF"
            } else {
                if (de) "WLAN: $value" else "Wi-Fi: $value"
            }
            DeviceControlKind.AIRPLANE_MODE -> if (on) {
                if (de) "Flugmodus an" else "Airplane mode ON"
            } else if (off) {
                if (de) "Flugmodus aus" else "Airplane mode OFF"
            } else {
                if (de) "Flugmodus: $value" else "Airplane mode: $value"
            }
            DeviceControlKind.AUTO_ROTATE -> if (on) {
                if (de) "Auto-Drehen an" else "Auto-Rotate ON"
            } else {
                if (de) "Auto-Drehen aus" else "Auto-Rotate OFF"
            }
            DeviceControlKind.LOCK_SCREEN -> if (de) "Bildschirm sperren" else "Lock screen"
            DeviceControlKind.VIBRATE -> if (de) "Vibration" else "Vibrate"
            DeviceControlKind.RING_MODE -> if (de) "Klingelton: $value" else "Ring mode: $value"
        }
    }
}
