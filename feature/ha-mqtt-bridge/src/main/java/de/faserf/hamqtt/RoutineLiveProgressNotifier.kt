// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import de.faserf.automation.ActionSpec
import de.faserf.automation.ActionStepResult
import de.faserf.automation.AudioControlKind
import de.faserf.automation.AutomationRule
import de.faserf.automation.DeviceControlKind
import de.faserf.automation.MediaActionKind
import de.faserf.notify.android.FaserfNotificationChannelRegistry
import de.faserf.notify.android.ProgressPointSpec
import de.faserf.notify.android.ProgressSegmentSpec
import de.faserf.notify.android.RichNotificationDispatcher
import de.faserf.notify.android.RichNotificationRequest
import java.util.Locale

internal data class RoutineStepCopy(
    val title: String,
    val body: String,
    val bigText: String,
    val shortText: String,
)

/**
 * Publishes informative Android 16 / 17 / 18 segmented `ProgressStyle` Live Updates
 * for multi-step automation runs with clear human-readable step copy, trigger context,
 * exit/restore labeling, and an auto-expire timeout so stuck runs never linger in the shade.
 */
internal object RoutineLiveProgressNotifier {
    private const val PROGRESS_TIMEOUT_MS = 45_000L
    private const val FAILURE_SUMMARY_TIMEOUT_MS = 20_000L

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
        if (totalSteps >= 2) {
            publishStep(context, rule, action, stepIndex, totalSteps, isExitPhase = isExitPhase)
        }
        val result = try {
            block()
        } catch (err: Exception) {
            if (err is kotlinx.coroutines.CancellationException) throw err
            ActionStepResult(action::class.java.simpleName, false, err.message ?: "Action failed")
        }
        if (totalSteps >= 2 && (stepIndex >= totalSteps - 1 || !result.ok)) {
            finish(
                context = context,
                ruleId = rule.id,
                ruleName = rule.name,
                completedSteps = if (result.ok) stepIndex + 1 else stepIndex,
                totalSteps = totalSteps,
                failedReason = if (stepIndex >= totalSteps - 1 && result.ok) "" else result.detail.ifBlank { result.action },
                isExitPhase = isExitPhase,
            )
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
        isGerman: Boolean = Locale.getDefault().language.equals("de", ignoreCase = true),
    ) {
        if (totalSteps < 2) return
        val copy = buildStepCopy(
            ruleName = rule.name,
            ruleDescription = rule.description,
            action = action,
            stepIndex = stepIndex,
            totalSteps = totalSteps,
            isExitPhase = isExitPhase,
            isGerman = isGerman,
        )
        val currentStep = (stepIndex + 1).coerceIn(1, totalSteps)
        val clampedTotal = totalSteps.coerceAtMost(8)
        val scaledProgress = if (totalSteps > clampedTotal) {
            ((currentStep * clampedTotal) / totalSteps).coerceIn(1, clampedTotal)
        } else {
            currentStep
        }
        val segments = List(clampedTotal) { ProgressSegmentSpec(length = 1) }
        val points = (1 until clampedTotal).map { ProgressPointSpec(position = it) }
        runCatching {
            RichNotificationDispatcher.publish(
                context,
                RichNotificationRequest(
                    channelId = FaserfNotificationChannelRegistry.CH_LIVE_UPDATES,
                    notificationId = notificationIdFor(rule.id),
                    groupKey = "live_updates:routines",
                    title = copy.title,
                    body = copy.body,
                    bigText = copy.bigText,
                    ongoing = true,
                    silent = true,
                    timeoutMs = PROGRESS_TIMEOUT_MS,
                    progress = scaledProgress,
                    progressMax = clampedTotal,
                    promotedShortText = copy.shortText,
                    actionReceiverPackage = context.packageName,
                    progressSegments = segments,
                    progressPoints = points,
                ),
            )
        }
    }

    fun finish(
        context: Context,
        ruleId: String,
        ruleName: String = "",
        completedSteps: Int = 0,
        totalSteps: Int = 0,
        failedReason: String = "",
        isExitPhase: Boolean = false,
        isGerman: Boolean = Locale.getDefault().language.equals("de", ignoreCase = true),
    ) {
        val id = notificationIdFor(ruleId)
        if (failedReason.isBlank()) {
            runCatching { RichNotificationDispatcher.endLiveUpdate(context, id, cancelAfter = true) }
            return
        }
        val phase = if (isExitPhase) {
            if (isGerman) "Wiederherstellung gestoppt" else "Restore stopped"
        } else {
            if (isGerman) "Routine teilweise ausgeführt" else "Routine partially completed"
        }
        val progressTxt = if (totalSteps > 0) "$completedSteps/$totalSteps · " else ""
        runCatching {
            RichNotificationDispatcher.endLiveUpdate(
                context = context,
                notificationId = id,
                cancelAfter = false,
                finalRequest = RichNotificationRequest(
                    channelId = FaserfNotificationChannelRegistry.CH_LIVE_UPDATES,
                    notificationId = id,
                    groupKey = "live_updates:routines",
                    title = ruleName.ifBlank { if (isGerman) "Routine" else "Routine" },
                    body = "$phase ($progressTxt$failedReason)",
                    ongoing = false,
                    silent = true,
                    timeoutMs = FAILURE_SUMMARY_TIMEOUT_MS,
                    actionReceiverPackage = context.packageName,
                ),
            )
        }
    }

    fun buildStepCopy(
        ruleName: String,
        ruleDescription: String,
        action: ActionSpec,
        stepIndex: Int,
        totalSteps: Int,
        isExitPhase: Boolean = false,
        isGerman: Boolean = true,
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
            body = body,
            bigText = bigText,
            shortText = "$currentStep/$safeTotal",
        )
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
        is ActionSpec.HaServiceCall -> if (isGerman) "Home Assistant: ${action.domain}.${action.service}" else "Home Assistant: ${action.domain}.${action.service}"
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
                on -> if (de) "Energiesparmodus an" else "Turn on Battery Saver"
                off -> if (de) "Energiesparmodus aus" else "Turn off Battery Saver"
                else -> if (de) "Energiesparmodus: $value" else "Battery Saver: $value"
            }
            DeviceControlKind.SUPPRESS_AOD -> when {
                on -> if (de) "Always-On-Display aus" else "Disable Always-On Display"
                off -> if (de) "Always-On-Display an" else "Enable Always-On Display"
                else -> if (de) "Always-On-Display: $value" else "Always-On Display: $value"
            }
            DeviceControlKind.REFRESH_RATE -> if (de) "Bildrate auf ${value} Hz" else "Set refresh rate to ${value} Hz"
            DeviceControlKind.BRIGHTNESS -> if (de) "Helligkeit anpassen ($value)" else "Adjust brightness ($value)"
            DeviceControlKind.SCREEN_TIMEOUT -> if (de) "Display-Timeout auf ${value}s" else "Set screen timeout to ${value}s"
            DeviceControlKind.AUTO_SYNC -> when {
                on -> if (de) "Auto-Sync an" else "Enable Auto-Sync"
                off -> if (de) "Auto-Sync aus" else "Disable Auto-Sync"
                else -> if (de) "Auto-Sync: $value" else "Auto-Sync: $value"
            }
            DeviceControlKind.BLUETOOTH_TOGGLE -> when {
                value.equals("off_if_idle", ignoreCase = true) -> if (de) "Bluetooth aus (wenn frei)" else "Bluetooth off if idle"
                on -> if (de) "Bluetooth an" else "Turn Bluetooth on"
                off -> if (de) "Bluetooth aus" else "Turn Bluetooth off"
                else -> if (de) "Bluetooth: $value" else "Bluetooth: $value"
            }
            DeviceControlKind.WIFI_TOGGLE -> if (on) {
                if (de) "WLAN an" else "Turn Wi-Fi on"
            } else if (off) {
                if (de) "WLAN aus" else "Turn Wi-Fi off"
            } else {
                if (de) "WLAN: $value" else "Wi-Fi: $value"
            }
            DeviceControlKind.AIRPLANE_MODE -> if (on) {
                if (de) "Flugmodus an" else "Enable Airplane mode"
            } else if (off) {
                if (de) "Flugmodus aus" else "Disable Airplane mode"
            } else {
                if (de) "Flugmodus: $value" else "Airplane mode: $value"
            }
            DeviceControlKind.AUTO_ROTATE -> if (on) {
                if (de) "Auto-Drehen an" else "Enable Auto-Rotate"
            } else {
                if (de) "Auto-Drehen aus" else "Disable Auto-Rotate"
            }
            DeviceControlKind.LOCK_SCREEN -> if (de) "Bildschirm sperren" else "Lock screen"
            DeviceControlKind.VIBRATE -> if (de) "Vibration auslösen" else "Vibrate"
            DeviceControlKind.RING_MODE -> if (de) "Klingeltonmodus: $value" else "Ring mode: $value"
        }
    }
}
