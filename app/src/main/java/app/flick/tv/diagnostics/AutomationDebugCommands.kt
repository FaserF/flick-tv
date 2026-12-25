// SPDX-License-Identifier: MIT
package app.flick.tv.diagnostics

import android.content.Context
import android.content.Intent
import de.faserf.automation.ActionSpec
import de.faserf.automation.AlarmEventKind
import de.faserf.automation.AudioControlKind
import de.faserf.automation.CompareOperator
import de.faserf.automation.ConditionSpec
import de.faserf.automation.DeviceControlKind
import de.faserf.automation.SimSwitchKind
import de.faserf.automation.SmartAutomationPresets
import de.faserf.automation.SmartAutomationPresetsExtra
import de.faserf.automation.SmartAutomationPresetsPower
import de.faserf.automation.TriggerSpec
import de.faserf.hamqtt.AutomationRuntimeBridge
import de.faserf.hamqtt.DevAccessPresenceCoordinator
import de.faserf.hamqtt.DistinctChimePlayer
import de.faserf.hamqtt.HomePresenceMonitor
import de.faserf.hamqtt.PrivilegeCommandExecutor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * DUMP-gated ADB provisioning & live verification commands for Automations,
 * Home/Away Ringer + HA monitoring, Distinct Doorbell Chime, and Google Clock Morning Wakeup.
 */
internal object AutomationDebugCommands {
    private val ioScope = CoroutineScope(Dispatchers.IO)

    fun handle(cmd: String, context: Context, intent: Intent): JSONObject? = when (cmd) {
        "automation_status" -> {
            val engine = AutomationRuntimeBridge.ensureInitialized(context)
            val rules = engine.rules.value
            val enabledArr = JSONArray()
            rules.filter { it.enabled }.forEach { enabledArr.put(it.id) }
            val runsArr = JSONArray()
            engine.history.value.takeLast(8).forEach { rec ->
                runsArr.put(
                    JSONObject()
                        .put("rule_id", rec.ruleId)
                        .put("phase", rec.phase)
                        .put("ok", rec.allSucceeded)
                        .put("steps", rec.steps.joinToString("; ") { "${it.actionSummary}=${it.succeeded}(${it.detail})" }),
                )
            }
            val cfg = de.faserf.common.EcosystemConfigStore.get(context).current
            val shizukuActive = PrivilegeCommandExecutor.isShizukuAvailable(context)
            JSONObject()
                .put("ok", true)
                .put("home_ssid", HomePresenceMonitor.getHomeSsidPattern(context))
                .put("person_entity", HomePresenceMonitor.getPersonEntityId(context))
                .put("current_ssid", HomePresenceMonitor.currentWifiSsid(context))
                .put("at_home", HomePresenceMonitor.lastAtHome)
                .put("tailnet_active", HomePresenceMonitor.lastTailnetActive)
                .put("dev_access_allowed", DevAccessPresenceCoordinator.isDevAccessAllowed(HomePresenceMonitor.lastAtHome, HomePresenceMonitor.lastTailnetActive))
                .put("local_adb_enabled", cfg.localAdbEnabled)
                .put("shizuku_active", shizukuActive)
                .put("self_adb_protected", DevAccessPresenceCoordinator.isSelfAdbProtected(cfg.localAdbEnabled, shizukuActive))
                .put("rule_count", rules.size)
                .put("enabled_rules", enabledArr)
                .put("last_runs", runsArr)
        }
        "automation_set_home_ssid" -> {
            val ssid = intent.getStringExtra("ssid").orEmpty()
            val person = intent.getStringExtra("person_entity") ?: HomePresenceMonitor.getPersonEntityId(context)
            HomePresenceMonitor.saveConfig(context, ssid, person)
            AutomationRuntimeBridge.ensureInitialized(context)
            HomePresenceMonitor.evaluateCurrentState(context, de.faserf.common.EcosystemConfigStore.get(context).current, ioScope)
            JSONObject()
                .put("ok", true)
                .put("home_ssid", HomePresenceMonitor.getHomeSsidPattern(context))
                .put("person_entity", HomePresenceMonitor.getPersonEntityId(context))
        }
        "automation_configure_preset" -> configurePreset(context, intent)
        "automation_test_event" -> {
            val ev = intent.getStringExtra("event").orEmpty().lowercase()
            var errorMsg: String? = null
            when (ev) {
                "home_enter" -> AutomationRuntimeBridge.dispatchNetworkTransport("wifi", HomePresenceMonitor.getHomeSsidPattern(context), atHome = true)
                "home_exit" -> AutomationRuntimeBridge.dispatchNetworkTransport("cellular", "", atHome = false)
                "dev_access_on" -> AutomationRuntimeBridge.dispatchCustomBroadcast(DevAccessPresenceCoordinator.ACTION_DEV_ACCESS_ON)
                "dev_access_off" -> AutomationRuntimeBridge.dispatchCustomBroadcast(DevAccessPresenceCoordinator.ACTION_DEV_ACCESS_OFF)
                "tailnet_on" -> DevAccessPresenceCoordinator.onPresenceStateChanged(HomePresenceMonitor.lastAtHome, true, ioScope)
                "tailnet_off" -> DevAccessPresenceCoordinator.onPresenceStateChanged(HomePresenceMonitor.lastAtHome, false, ioScope)
                "alarm_ringing" -> AutomationRuntimeBridge.dispatchAlarmClockEvent(AlarmEventKind.RINGING, "com.google.android.deskclock", "Test Alarm")
                "alarm_dismissed" -> AutomationRuntimeBridge.dispatchAlarmClockEvent(AlarmEventKind.DISMISSED, "com.google.android.deskclock", "Test Alarm")
                "doorbell_chime" -> {
                    val preset = intent.getStringExtra("sound_preset").orEmpty().ifBlank { "doorbell_chime" }
                    val vol = intent.getIntExtra("volume", 85)
                    ioScope.launch {
                        DistinctChimePlayer.play(context, ActionSpec.PlayCustomSound(soundPreset = preset, bypassSilent = true, volumePercent = vol, repeatCount = 1))
                    }
                }
                else -> errorMsg = "Unknown event: $ev"
            }
            if (errorMsg != null) JSONObject().put("ok", false).put("error", errorMsg)
            else JSONObject().put("ok", true).put("dispatched", ev)
        }
        else -> null
    }

    private fun configurePreset(context: Context, intent: Intent): JSONObject {
        val engine = AutomationRuntimeBridge.ensureInitialized(context)
        val presetId = intent.getStringExtra("id").orEmpty()
        val enabled = intent.getBooleanExtra("enabled", true)
        val homeSsid = intent.getStringExtra("home_ssid").orEmpty().ifBlank { HomePresenceMonitor.getHomeSsidPattern(context) }
        val existing = engine.rules.value.firstOrNull { it.id == presetId }
            ?: (SmartAutomationPresets.all(homeSsid) + DevAccessPresenceCoordinator.buildDefaultRules()).firstOrNull { it.id == presetId }
            ?: return JSONObject().put("ok", false).put("error", "Unknown preset: $presetId")

        val updated = when (presetId) {
            SmartAutomationPresetsExtra.PRESET_HOME_AWAY_RINGER_HA -> {
                val haEntities = intent.getStringExtra("ha_entities").orEmpty()
                val homeMode = intent.getStringExtra("home_mode").orEmpty().ifBlank { "silent" }
                val awayMode = intent.getStringExtra("away_mode").orEmpty().ifBlank { "vibrate" }
                existing.copy(
                    enabled = enabled,
                    triggers = listOf(TriggerSpec.WifiSsidState(homeSsid.ifBlank { "HOME_WIFI" }, inverted = false)),
                    actions = buildList {
                        add(ActionSpec.DeviceControlAction(DeviceControlKind.RING_MODE, homeMode))
                        if (haEntities.isNotBlank()) add(ActionSpec.HaServiceCall("input_boolean", "turn_on", targetDevice = haEntities))
                        add(ActionSpec.HaEventFire("smarthome_launcher_presence_changed", mapOf("state" to "home")))
                    },
                    exitActions = buildList {
                        add(ActionSpec.DeviceControlAction(DeviceControlKind.RING_MODE, awayMode))
                        if (haEntities.isNotBlank()) add(ActionSpec.HaServiceCall("input_boolean", "turn_off", targetDevice = haEntities))
                        add(ActionSpec.HaEventFire("smarthome_launcher_presence_changed", mapOf("state" to "away")))
                    },
                )
            }
            SmartAutomationPresetsExtra.PRESET_DOORBELL_DISTINCT_CHIME -> {
                val entity = intent.getStringExtra("doorbell_entity").orEmpty()
                val keyword = intent.getStringExtra("keyword").orEmpty().ifBlank { "doorbell" }
                val soundPreset = intent.getStringExtra("sound_preset").orEmpty().ifBlank { "doorbell_chime" }
                val soundUri = intent.getStringExtra("sound_uri").orEmpty()
                val bypass = intent.getBooleanExtra("bypass_silent", true)
                val vol = intent.getIntExtra("volume", 85)
                val reps = intent.getIntExtra("repeat", 2)
                val triggers = if (entity.isNotBlank()) {
                    listOf(TriggerSpec.HaEntityStateTrigger(entity, "on"))
                } else {
                    listOf(TriggerSpec.NotificationMatch(titleOrTextContains = keyword))
                }
                existing.copy(
                    enabled = enabled,
                    triggers = triggers,
                    conditions = listOf(ConditionSpec.AtHomeWifi(expectedAtHome = true)),
                    actions = listOf(
                        ActionSpec.PlayCustomSound(soundPreset, soundUri, bypass, vol, reps),
                        ActionSpec.LocalOrTvNotice("Doorbell ringing", targetTv = true),
                    ),
                )
            }
            SmartAutomationPresetsExtra.PRESET_MORNING_ALARM_WAKEUP -> {
                val eventRaw = intent.getStringExtra("alarm_event").orEmpty().uppercase()
                val alarmEvent = if (eventRaw == "DISMISSED") AlarmEventKind.DISMISSED else AlarmEventKind.RINGING
                val covers = intent.getStringExtra("covers").orEmpty()
                val coverPos = intent.getIntExtra("cover_position", 30).coerceIn(0, 100)
                val lights = intent.getStringExtra("lights").orEmpty()
                val lightPct = intent.getIntExtra("light_brightness", 35).coerceIn(1, 100)
                val scene = intent.getStringExtra("scene").orEmpty()
                val waitSec = intent.getIntExtra("wait_seconds", 20).coerceIn(5, 60)
                val disableAirplane = intent.getBooleanExtra("disable_airplane", true)
                existing.copy(
                    enabled = enabled,
                    triggers = listOf(TriggerSpec.AlarmClockEvent(alarmEvent, "com.google.android.deskclock*")),
                    actions = buildList {
                        if (disableAirplane) add(ActionSpec.DeviceControlAction(DeviceControlKind.AIRPLANE_MODE, "off"))
                        add(ActionSpec.AudioVolumeDnd(AudioControlKind.DISABLE_DND))
                        add(ActionSpec.DeviceControlAction(DeviceControlKind.BATTERY_SAVER, "off"))
                        add(ActionSpec.WaitForNetwork(waitSec, requireWifi = false))
                        if (covers.isNotBlank()) add(ActionSpec.HaServiceCall("cover", "set_cover_position", covers, mapOf("position" to coverPos.toString())))
                        if (lights.isNotBlank()) add(ActionSpec.HaServiceCall("light", "turn_on", lights, mapOf("brightness_pct" to lightPct.toString())))
                        if (scene.isNotBlank()) add(ActionSpec.HaServiceCall(scene.substringBefore("."), "turn_on", scene))
                        add(ActionSpec.HaEventFire("smarthome_launcher_alarm_wakeup", mapOf("source" to "google_clock", "phase" to alarmEvent.name.lowercase())))
                    },
                )
            }
            SmartAutomationPresetsPower.PRESET_HOME_AWAY_NETWORK_DNS -> {
                val dnsHost = intent.getStringExtra("dns_host").orEmpty()
                existing.copy(
                    enabled = enabled,
                    triggers = listOf(TriggerSpec.WifiSsidState(homeSsid.ifBlank { "HOME_WIFI" }, inverted = false)),
                    actions = listOf(
                        ActionSpec.TailscaleToggle(connect = false),
                        ActionSpec.SetPrivateDns("off"),
                    ),
                    exitActions = listOf(
                        ActionSpec.SetPrivateDns(if (dnsHost.isNotBlank()) "hostname" else "opportunistic", dnsHost),
                    ),
                )
            }
            SmartAutomationPresetsPower.PRESET_TAILSCALE_ONDEMAND_PWA -> {
                val domains = intent.getStringExtra("domains").orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }
                existing.copy(
                    enabled = enabled,
                    triggers = listOf(TriggerSpec.UrlDomainMatch(domains, exitCooldownSeconds = 120)),
                    conditions = listOf(ConditionSpec.AtHomeWifi(expectedAtHome = false)),
                )
            }
            SmartAutomationPresetsPower.PRESET_AUTO_ROTATE_ALLOWLIST -> {
                val pkgs = intent.getStringExtra("packages").orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }
                    .ifEmpty { listOf("com.google.android.apps.photos") }
                existing.copy(
                    enabled = enabled,
                    triggers = listOf(TriggerSpec.ForegroundApp(pkgs)),
                )
            }
            SmartAutomationPresetsPower.PRESET_DUAL_SIM_DATA_FAILOVER -> {
                val sensor = intent.getStringExtra("sensor").orEmpty()
                val threshold = intent.getDoubleExtra("threshold", 1.0)
                val targetSub = intent.getIntExtra("target_sub_id", -1)
                val fallbackSub = intent.getIntExtra("fallback_sub_id", -1)
                existing.copy(
                    enabled = enabled,
                    triggers = listOf(TriggerSpec.HaNumericThreshold(sensor, CompareOperator.LESS_THAN, threshold)),
                    actions = listOf(ActionSpec.SimDataSwitch(SimSwitchKind.ENABLE_AND_SET_DATA, targetSub, fallbackSub)),
                    exitActions = listOf(ActionSpec.SimDataSwitch(SimSwitchKind.RESTORE_AND_DISABLE, targetSub, fallbackSub)),
                )
            }
            DevAccessPresenceCoordinator.RULE_ID_DEV_OPTIONS_ON,
            DevAccessPresenceCoordinator.RULE_ID_DEV_OPTIONS_OFF,
            -> {
                val cooldownSec = intent.getIntExtra("cooldown_seconds", -1)
                if (cooldownSec >= 0) {
                    DevAccessPresenceCoordinator.awayCooldownMs = cooldownSec * 1_000L
                }
                existing.copy(enabled = enabled)
            }
            else -> existing.copy(
                enabled = enabled,
                confirmBeforeRun = intent.getBooleanExtra("confirm_before_run", existing.confirmBeforeRun),
            )
        }
        engine.upsertRule(updated)
        AutomationRuntimeBridge.syncMonitors()
        return JSONObject().put("ok", true).put("id", updated.id).put("enabled", updated.enabled)
    }
}
