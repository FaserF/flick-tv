// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import android.content.Context
import android.content.Intent
import android.net.Uri
import de.faserf.automation.ActionSpec
import de.faserf.automation.ActionStepResult
import de.faserf.automation.AutomationEvent
import de.faserf.automation.AutomationVariableStore
import de.faserf.automation.MediaLifecycleKind
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.HaMqttDiscovery
import de.faserf.common.MqttClientManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONObject
import java.util.Locale

/** Concrete in-process command dispatched by [AutomationMediaExecutor] for Media, EQ, Ambilight & Cast. */
sealed interface MediaAutomationCommand {
    data class PlayMedia(val targetUri: String, val mode: String, val deviceTarget: String) : MediaAutomationCommand
    data class SwitchAvMode(val targetMode: String) : MediaAutomationCommand
    data class SetEqProfile(val profileName: String) : MediaAutomationCommand
    data class SwitchAmbilight(val preset: String) : MediaAutomationCommand
    data class TransferCast(val targetDevice: String) : MediaAutomationCommand
}

/**
 * Concrete Android runtime dispatcher for the 5 Wave 1D media automation actions
 * (`PlayMediaTarget`, `SwitchAudioVideoMode`, `SetAudioEqProfile`, `SwitchAmbilightPreset`,
 * `TransferCastPlayback`) and pure event builders for the 4 new media triggers.
 */
object AutomationMediaExecutor {
    private const val TAG = "AutoMediaExec"

    const val ACTION_PLAY_MEDIA_TARGET = "de.faserf.smarthomelauncher.automation.PLAY_MEDIA_TARGET"
    const val ACTION_SWITCH_AV_MODE = "de.faserf.smarthomelauncher.automation.SWITCH_AV_MODE"
    const val ACTION_SET_EQ_PROFILE = "de.faserf.smarthomelauncher.automation.SET_EQ_PROFILE"
    const val ACTION_SWITCH_AMBILIGHT = "de.faserf.smarthomelauncher.automation.SWITCH_AMBILIGHT_PRESET"
    const val ACTION_TRANSFER_CAST = "de.faserf.smarthomelauncher.automation.TRANSFER_CAST"

    private val _commands = MutableSharedFlow<MediaAutomationCommand>(extraBufferCapacity = 32)
    val commands: SharedFlow<MediaAutomationCommand> = _commands.asSharedFlow()

    /** Optional direct listener hook for player/cast/ambilight hosts and unit tests. */
    @Volatile
    var commandListener: ((MediaAutomationCommand) -> Unit)? = null

    fun execute(
        ctx: Context?,
        action: ActionSpec,
        vars: AutomationVariableStore,
        configStore: EcosystemConfigStore? = null,
        mqttClient: MqttClientManager? = null,
    ): ActionStepResult = when (action) {
        is ActionSpec.PlayMediaTarget -> executePlayMedia(ctx, action, vars, configStore, mqttClient)
        is ActionSpec.SwitchAudioVideoMode -> executeSwitchAvMode(ctx, action, vars, configStore, mqttClient)
        is ActionSpec.SetAudioEqProfile -> executeSetEqProfile(ctx, action, vars, configStore, mqttClient)
        is ActionSpec.SwitchAmbilightPreset -> executeSwitchAmbilight(ctx, action, vars, configStore, mqttClient)
        is ActionSpec.TransferCastPlayback -> executeTransferCast(ctx, action, vars, configStore, mqttClient)
        else -> ActionStepResult(action::class.java.simpleName, false, "Not a media action")
    }

    private fun executePlayMedia(
        ctx: Context?,
        spec: ActionSpec.PlayMediaTarget,
        vars: AutomationVariableStore,
        configStore: EcosystemConfigStore?,
        mqttClient: MqttClientManager?,
    ): ActionStepResult {
        val uri = vars.interpolate(spec.targetUri).trim()
        if (uri.isEmpty()) return ActionStepResult("media:play", false, "Missing targetUri")
        val mode = vars.interpolate(spec.mode).trim().lowercase(Locale.ROOT).ifBlank { "video" }
        val device = vars.interpolate(spec.deviceTarget).trim()

        vars.set("MEDIA_LAST_URI", uri)
        vars.set("MEDIA_AV_MODE", mode)
        emitCommand(MediaAutomationCommand.PlayMedia(uri, mode, device))
        sendLocalBroadcast(
            ctx,
            ACTION_PLAY_MEDIA_TARGET,
            mapOf("target_uri" to uri, "mode" to mode, "device_target" to device),
        )
        if (ctx != null && uri.startsWith("faserf-app://", ignoreCase = true)) {
            runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
                    .setPackage(ctx.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(intent)
            }.onFailure { err -> FaserfLogger.w(TAG, "Deep-link launch failed for $uri: ${err.message}", err) }
        }
        publishMqttIfConnected(
            configStore,
            mqttClient,
            "media",
            "play_target",
            mapOf("target_uri" to uri, "mode" to mode, "device_target" to device),
        )
        val suffix = if (device.isNotBlank()) " -> $device" else ""
        return ActionStepResult("media:play:$mode", true, "$uri$suffix")
    }

    private fun executeSwitchAvMode(
        ctx: Context?,
        spec: ActionSpec.SwitchAudioVideoMode,
        vars: AutomationVariableStore,
        configStore: EcosystemConfigStore?,
        mqttClient: MqttClientManager?,
    ): ActionStepResult {
        val mode = vars.interpolate(spec.targetMode).trim().lowercase(Locale.ROOT)
        if (mode !in setOf("audio", "video", "pip")) {
            return ActionStepResult("media:av_mode", false, "Unsupported A/V mode: $mode")
        }
        vars.set("MEDIA_AV_MODE", mode)
        emitCommand(MediaAutomationCommand.SwitchAvMode(mode))
        sendLocalBroadcast(ctx, ACTION_SWITCH_AV_MODE, mapOf("target_mode" to mode))
        publishMqttIfConnected(configStore, mqttClient, "media", "switch_av_mode", mapOf("target_mode" to mode))
        return ActionStepResult("media:av_mode", true, mode)
    }

    private fun executeSetEqProfile(
        ctx: Context?,
        spec: ActionSpec.SetAudioEqProfile,
        vars: AutomationVariableStore,
        configStore: EcosystemConfigStore?,
        mqttClient: MqttClientManager?,
    ): ActionStepResult {
        val profile = vars.interpolate(spec.profileName).trim()
        if (profile.isEmpty()) return ActionStepResult("audio:eq", false, "Missing EQ profile name")
        vars.set("AUDIO_EQ_PROFILE", profile)
        runCatching { configStore?.update { it.copy(eqPresetName = profile) } }
        emitCommand(MediaAutomationCommand.SetEqProfile(profile))
        sendLocalBroadcast(ctx, ACTION_SET_EQ_PROFILE, mapOf("profile_name" to profile))
        publishMqttIfConnected(configStore, mqttClient, "audio", "set_eq_profile", mapOf("profile_name" to profile))
        return ActionStepResult("audio:eq", true, profile)
    }

    private fun executeSwitchAmbilight(
        ctx: Context?,
        spec: ActionSpec.SwitchAmbilightPreset,
        vars: AutomationVariableStore,
        configStore: EcosystemConfigStore?,
        mqttClient: MqttClientManager?,
    ): ActionStepResult {
        val preset = vars.interpolate(spec.preset).trim().lowercase(Locale.ROOT)
        if (preset.isEmpty()) return ActionStepResult("ambilight:preset", false, "Missing Ambilight preset")
        vars.set("AMBILIGHT_PRESET", preset)
        emitCommand(MediaAutomationCommand.SwitchAmbilight(preset))
        sendLocalBroadcast(ctx, ACTION_SWITCH_AMBILIGHT, mapOf("preset" to preset))
        publishMqttIfConnected(configStore, mqttClient, "ambilight", "switch_preset", mapOf("preset" to preset))
        return ActionStepResult("ambilight:preset", true, preset)
    }

    private fun executeTransferCast(
        ctx: Context?,
        spec: ActionSpec.TransferCastPlayback,
        vars: AutomationVariableStore,
        configStore: EcosystemConfigStore?,
        mqttClient: MqttClientManager?,
    ): ActionStepResult {
        val target = vars.interpolate(spec.targetDevice).trim()
        if (target.isEmpty()) return ActionStepResult("cast:transfer", false, "Missing targetDevice")
        vars.set("CAST_TARGET", target)
        emitCommand(MediaAutomationCommand.TransferCast(target))
        sendLocalBroadcast(ctx, ACTION_TRANSFER_CAST, mapOf("target_device" to target))
        publishMqttIfConnected(configStore, mqttClient, "cast", "transfer_playback", mapOf("target_device" to target))
        return ActionStepResult("cast:transfer", true, target)
    }

    fun buildMediaLifecycleEvent(
        kind: MediaLifecycleKind,
        source: String,
        atHome: Boolean,
        ssid: String,
        dayOfWeek: String,
        hourOfDay: Int,
    ): AutomationEvent = AutomationEvent(
        mediaLifecycle = kind,
        mediaSource = source.trim(),
        isAtHomeWifi = atHome,
        wifiSsid = ssid,
        dayOfWeek = dayOfWeek,
        hourOfDay = hourOfDay,
    )

    fun buildSponsorBlockEvent(
        category: String,
        atHome: Boolean,
        ssid: String,
        dayOfWeek: String,
        hourOfDay: Int,
    ): AutomationEvent = AutomationEvent(
        sponsorBlockCategory = category.trim(),
        isAtHomeWifi = atHome,
        wifiSsid = ssid,
        dayOfWeek = dayOfWeek,
        hourOfDay = hourOfDay,
    )

    fun buildSleepTimerFinishedEvent(
        atHome: Boolean,
        ssid: String,
        dayOfWeek: String,
        hourOfDay: Int,
    ): AutomationEvent = AutomationEvent(
        sleepTimerFinished = true,
        isAtHomeWifi = atHome,
        wifiSsid = ssid,
        dayOfWeek = dayOfWeek,
        hourOfDay = hourOfDay,
    )

    fun buildCastSessionChangedEvent(
        connected: Boolean,
        targetName: String,
        atHome: Boolean,
        ssid: String,
        dayOfWeek: String,
        hourOfDay: Int,
    ): AutomationEvent = AutomationEvent(
        castConnected = connected,
        castTargetName = targetName.trim(),
        isAtHomeWifi = atHome,
        wifiSsid = ssid,
        dayOfWeek = dayOfWeek,
        hourOfDay = hourOfDay,
    )

    private fun emitCommand(cmd: MediaAutomationCommand) {
        _commands.tryEmit(cmd)
        runCatching { commandListener?.invoke(cmd) }
            .onFailure { err -> FaserfLogger.w(TAG, "Media command listener failed: ${err.message}", err) }
    }

    private fun sendLocalBroadcast(ctx: Context?, action: String, extras: Map<String, String>) {
        if (ctx == null) return
        runCatching {
            val intent = Intent(action).setPackage(ctx.packageName)
            extras.forEach { (k, v) -> intent.putExtra(k, v) }
            ctx.sendBroadcast(intent)
        }.onFailure { err -> FaserfLogger.w(TAG, "Broadcast $action failed: ${err.message}", err) }
    }

    private fun publishMqttIfConnected(
        configStore: EcosystemConfigStore?,
        mqttClient: MqttClientManager?,
        domain: String,
        action: String,
        extras: Map<String, String>,
    ) {
        val cfg = configStore?.current ?: return
        val mqtt = mqttClient ?: return
        val base = HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)
        val payload = JSONObject().put("domain", domain).put("action", action).apply {
            extras.forEach { (k, v) -> put(k, v) }
        }.toString()
        runCatching { mqtt.publish("$base/automation/media", payload, qos = 1, retained = false) }
    }
}
