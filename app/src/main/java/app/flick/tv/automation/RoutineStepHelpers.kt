// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.automation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Backspace
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.Http
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Launch
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Nfc
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SimCard
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.TimerOff
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Train
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.WbIridescent
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.ui.graphics.vector.ImageVector
import de.faserf.automation.ActionSpec
import de.faserf.automation.AlarmEventKind
import de.faserf.automation.AudioControlKind
import de.faserf.automation.AutoInputKind
import de.faserf.automation.CallControlKind
import de.faserf.automation.CompareOperator
import de.faserf.automation.ConditionSpec
import de.faserf.automation.DeviceControlKind
import de.faserf.automation.HardwareStateKind
import de.faserf.automation.MediaActionKind
import de.faserf.automation.MediaLifecycleKind
import de.faserf.automation.SensorGestureKind
import de.faserf.automation.ShellPrivilegeLevel
import de.faserf.automation.SimSwitchKind
import de.faserf.automation.TriggerSpec

/** Maps [de.faserf.automation.AutomationStepDescriptor.iconKey] to Material Rounded icons. */
fun stepIconFor(iconKey: String): ImageVector = when (iconKey) {
    "wifi", "wifi_find" -> Icons.Rounded.Wifi
    "network" -> Icons.Rounded.Language
    "apps" -> Icons.Rounded.Apps
    "volume_off" -> Icons.Rounded.VolumeOff
    "volume_up" -> Icons.Rounded.VolumeUp
    "notifications" -> Icons.Rounded.Notifications
    "battery" -> Icons.Rounded.BatteryStd
    "bluetooth" -> Icons.Rounded.Bluetooth
    "screen" -> Icons.Rounded.Smartphone
    "power_settings" -> Icons.Rounded.PowerSettingsNew
    "schedule" -> Icons.Rounded.Schedule
    "nfc" -> Icons.Rounded.Nfc
    "home" -> Icons.Rounded.Home
    "call" -> Icons.Rounded.Call
    "vpn" -> Icons.Rounded.VpnKey
    "train" -> Icons.Rounded.Train
    "location" -> Icons.Rounded.LocationOn
    "sensors" -> Icons.Rounded.Sensors
    "directions_walk" -> Icons.Rounded.DirectionsWalk
    "calendar" -> Icons.Rounded.Event
    "usb" -> Icons.Rounded.Usb
    "content_paste" -> Icons.Rounded.ContentPaste
    "content_copy" -> Icons.Rounded.ContentCopy
    "broadcast", "send" -> Icons.Rounded.Send
    "grid_view" -> Icons.Rounded.GridView
    "mic" -> Icons.Rounded.Mic
    "alarm" -> Icons.Rounded.Alarm
    "language" -> Icons.Rounded.Language
    "bedtime" -> Icons.Rounded.Bedtime
    "tune" -> Icons.Rounded.Tune
    "touch_app" -> Icons.Rounded.TouchApp
    "play_circle" -> Icons.Rounded.PlayCircle
    "play_arrow" -> Icons.Rounded.PlayArrow
    "fast_forward" -> Icons.Rounded.FastForward
    "timer_off" -> Icons.Rounded.TimerOff
    "cast" -> Icons.Rounded.Cast
    "cast_connected" -> Icons.Rounded.CastConnected
    "block" -> Icons.Rounded.Block
    "pan_tool" -> Icons.Rounded.PanTool
    "date_range" -> Icons.Rounded.DateRange
    "flashlight" -> Icons.Rounded.FlashlightOn
    "campaign" -> Icons.Rounded.Campaign
    "terminal" -> Icons.Rounded.Terminal
    "lightbulb" -> Icons.Rounded.Lightbulb
    "webhook" -> Icons.Rounded.Http
    "smart_toy" -> Icons.Rounded.SmartToy
    "sync" -> Icons.Rounded.Sync
    "dns" -> Icons.Rounded.Dns
    "shield" -> Icons.Rounded.Shield
    "router" -> Icons.Rounded.Router
    "upload_file" -> Icons.Rounded.UploadFile
    "data_object" -> Icons.Rounded.DataObject
    "backspace" -> Icons.Rounded.Backspace
    "call_split" -> Icons.Rounded.AccountTree
    "hourglass" -> Icons.Rounded.HourglassEmpty
    "repeat" -> Icons.Rounded.Repeat
    "stop_circle" -> Icons.Rounded.StopCircle
    "account_tree" -> Icons.Rounded.AccountTree
    "settings" -> Icons.Rounded.Settings
    "record_voice_over" -> Icons.Rounded.RecordVoiceOver
    "folder" -> Icons.Rounded.Folder
    "launch" -> Icons.Rounded.Launch
    "sms" -> Icons.Rounded.Sms
    "layers" -> Icons.Rounded.Layers
    "bolt" -> Icons.Rounded.Bolt
    "music_note" -> Icons.Rounded.MusicNote
    "sim_card" -> Icons.Rounded.SimCard
    "swap_horiz" -> Icons.Rounded.SwapHoriz
    "equalizer" -> Icons.Rounded.Equalizer
    "wb_iridescent" -> Icons.Rounded.WbIridescent
    else -> Icons.Rounded.AutoAwesome
}

/** Categorized starter triggers including Media, Music, SponsorBlock, Sleep Timer & Cast. */
fun triggerCatalog(homeSsid: String): List<TriggerSpec> = listOf(
    TriggerSpec.MediaPlaybackLifecycle(MediaLifecycleKind.STARTED, sourceFilter = "video"),
    TriggerSpec.SponsorBlockTriggered(category = "sponsor"),
    TriggerSpec.SleepTimerFinished,
    TriggerSpec.CastSessionChanged(connected = true, targetName = ""),
    TriggerSpec.TimeScheduleCron("07:30"),
    TriggerSpec.AlarmClockEvent(AlarmEventKind.RINGING),
    TriggerSpec.WifiSsidState(homeSsid.ifBlank { "HOME_WIFI" }),
    TriggerSpec.HaEntityStateTrigger("light.living_room", "on"),
    TriggerSpec.HaNumericThreshold("sensor.temperature", CompareOperator.LESS_THAN, 20.0),
    TriggerSpec.BedtimeModeState(active = true),
    TriggerSpec.BatteryChargingState(charging = false, belowPercent = 20),
    TriggerSpec.SensorGesture(SensorGestureKind.SHAKE, 12f),
    TriggerSpec.ForegroundApp(listOf("com.netflix.mediaclient")),
    TriggerSpec.QuickTileTapped(1),
    TriggerSpec.VoiceCommandTrigger("movie night"),
)

fun conditionCatalog(): List<ConditionSpec> = listOf(
    ConditionSpec.TimeWindow(startHour = 19, endHour = 2),
    ConditionSpec.AtHomeWifi(expectedAtHome = true),
    ConditionSpec.BatteryThreshold(minPercent = 20, maxPercent = 100),
    ConditionSpec.DaysOfWeek(setOf("MON", "TUE", "WED", "THU", "FRI")),
    ConditionSpec.ManualOverrideRespect(respectUserToggle = true),
)

/** Categorized starter actions including PlayMedia, A/V Mode, Audio EQ, Ambilight & Cast Transfer. */
fun actionCatalog(proMode: Boolean): List<ActionSpec> = buildList {
    add(ActionSpec.PlayMediaTarget("radio://morning", mode = "audio", deviceTarget = "local"))
    add(ActionSpec.SwitchAudioVideoMode("audio"))
    add(ActionSpec.SetAudioEqProfile("cinema"))
    add(ActionSpec.SwitchAmbilightPreset("cinema"))
    add(ActionSpec.TransferCastPlayback("Living Room TV"))
    add(ActionSpec.MediaTransportAction(MediaActionKind.PAUSE))
    add(ActionSpec.HaServiceCall("light", "turn_on", targetDevice = "light.living_room", data = mapOf("brightness_pct" to "20")))
    add(ActionSpec.AudioVolumeDnd(AudioControlKind.ENABLE_DND))
    add(ActionSpec.LocalOrTvNotice("Routine active", targetTv = true))
    add(ActionSpec.PlayCustomSound("doorbell_chime", bypassSilent = true))
    add(ActionSpec.DeviceControlAction(DeviceControlKind.RING_MODE, "silent"))
    add(ActionSpec.DeviceControlAction(DeviceControlKind.AIRPLANE_MODE, "off"))
    add(ActionSpec.WaitForNetwork(20))
    add(ActionSpec.TorchToggle(true))
    add(ActionSpec.TextToSpeechSpeak("Ready", "en-US"))
    if (proMode) {
        add(ActionSpec.WaitDelay(2_000L))
        add(ActionSpec.IfBranch("%BATT", CompareOperator.LESS_THAN, "25", listOf(ActionSpec.LocalOrTvNotice("Low battery"))))
        add(ActionSpec.UiAutoInput(AutoInputKind.CLICK_TEXT, "OK"))
        add(ActionSpec.DeviceControlAction(DeviceControlKind.BRIGHTNESS, "120"))
        add(ActionSpec.ShellOrShizukuCommand("echo ok", ShellPrivilegeLevel.AUTO, "OUT"))
        add(ActionSpec.SetPrivateDns("opportunistic"))
    }
}

fun applyTriggerEdits(trigger: TriggerSpec, v: Map<String, String>): TriggerSpec = when (trigger) {
    is TriggerSpec.WifiSsidState -> trigger.copy(ssidPattern = v["ssidPattern"] ?: trigger.ssidPattern, inverted = v["inverted"]?.toBooleanStrictOrNull() ?: trigger.inverted)
    is TriggerSpec.NetworkTransport -> trigger.copy(transport = v["transport"] ?: trigger.transport, connected = v["connected"]?.toBooleanStrictOrNull() ?: trigger.connected)
    is TriggerSpec.ForegroundApp -> trigger.copy(packages = splitList(v["packages"]) ?: trigger.packages, exitCooldownSeconds = v["exitCooldownSeconds"]?.toIntOrNull() ?: trigger.exitCooldownSeconds)
    is TriggerSpec.MediaAdKeyword -> trigger.copy(keywords = splitList(v["keywords"]) ?: trigger.keywords)
    is TriggerSpec.NotificationMatch -> trigger.copy(packageName = v["packageName"] ?: trigger.packageName, titleOrTextContains = v["titleOrTextContains"] ?: trigger.titleOrTextContains)
    is TriggerSpec.BatteryChargingState -> trigger.copy(charging = v["charging"]?.takeIf { it.isNotBlank() }?.toBooleanStrictOrNull(), belowPercent = v["belowPercent"]?.toIntOrNull(), abovePercent = v["abovePercent"]?.toIntOrNull())
    is TriggerSpec.BluetoothDeviceConnected -> trigger.copy(deviceNameOrAddress = v["deviceNameOrAddress"] ?: trigger.deviceNameOrAddress)
    is TriggerSpec.ScreenLifecycle -> trigger.copy(screenOn = v["screenOn"]?.toBooleanStrictOrNull() ?: trigger.screenOn)
    is TriggerSpec.TimeScheduleCron -> trigger.copy(expression = v["expression"] ?: trigger.expression)
    is TriggerSpec.ShortcutOrNfcTrigger -> trigger.copy(triggerId = v["triggerId"] ?: trigger.triggerId)
    is TriggerSpec.HaEntityStateTrigger -> trigger.copy(entityId = v["entityId"] ?: trigger.entityId, equalsState = v["equalsState"] ?: trigger.equalsState)
    is TriggerSpec.AlarmClockEvent -> trigger.copy(event = enumOr(v["event"], trigger.event), labelContains = v["labelContains"] ?: trigger.labelContains)
    is TriggerSpec.QuickTileTapped -> trigger.copy(tileSlot = v["tileSlot"]?.toIntOrNull() ?: trigger.tileSlot)
    is TriggerSpec.VoiceCommandTrigger -> trigger.copy(phrase = v["phrase"] ?: trigger.phrase)
    is TriggerSpec.SensorGesture -> trigger.copy(kind = enumOr(v["kind"], trigger.kind), threshold = v["threshold"]?.toFloatOrNull() ?: trigger.threshold)
    is TriggerSpec.HardwareState -> trigger.copy(kind = enumOr(v["kind"], trigger.kind), active = v["active"]?.toBooleanStrictOrNull() ?: trigger.active)
    is TriggerSpec.BedtimeModeState -> trigger.copy(active = v["active"]?.toBooleanStrictOrNull() ?: trigger.active)
    is TriggerSpec.HaNumericThreshold -> trigger.copy(entityId = v["entityId"] ?: trigger.entityId, operator = enumOr(v["operator"], trigger.operator), threshold = v["threshold"]?.toDoubleOrNull() ?: trigger.threshold)
    is TriggerSpec.MediaPlaybackLifecycle -> trigger.copy(kind = enumOr(v["kind"], trigger.kind), sourceFilter = v["sourceFilter"] ?: trigger.sourceFilter)
    is TriggerSpec.SponsorBlockTriggered -> trigger.copy(category = v["category"] ?: trigger.category)
    is TriggerSpec.CastSessionChanged -> trigger.copy(connected = v["connected"]?.toBooleanStrictOrNull() ?: trigger.connected, targetName = v["targetName"] ?: trigger.targetName)
    else -> trigger
}

fun applyConditionEdits(condition: ConditionSpec, v: Map<String, String>): ConditionSpec = when (condition) {
    is ConditionSpec.TimeWindow -> condition.copy(startHour = v["startHour"]?.toIntOrNull()?.coerceIn(0, 23) ?: condition.startHour, endHour = v["endHour"]?.toIntOrNull()?.coerceIn(0, 23) ?: condition.endHour)
    is ConditionSpec.AtHomeWifi -> condition.copy(expectedAtHome = v["expectedAtHome"]?.toBooleanStrictOrNull() ?: condition.expectedAtHome)
    is ConditionSpec.BatteryThreshold -> condition.copy(minPercent = v["minPercent"]?.toIntOrNull()?.coerceIn(0, 100) ?: condition.minPercent, maxPercent = v["maxPercent"]?.toIntOrNull()?.coerceIn(0, 100) ?: condition.maxPercent)
    is ConditionSpec.ExcludeSensitiveForeground -> condition.copy(blockedPackages = splitList(v["blockedPackages"]) ?: condition.blockedPackages)
    is ConditionSpec.ManualOverrideRespect -> condition.copy(respectUserToggle = v["respectUserToggle"]?.toBooleanStrictOrNull() ?: condition.respectUserToggle)
    is ConditionSpec.DaysOfWeek -> condition.copy(days = splitList(v["days"])?.map { it.uppercase() }?.toSet() ?: condition.days)
}

fun applyActionEdits(action: ActionSpec, v: Map<String, String>): ActionSpec = when (action) {
    is ActionSpec.AudioVolumeDnd -> action.copy(control = enumOr(v["control"], action.control), volumePercent = v["volumePercent"]?.toIntOrNull())
    is ActionSpec.MediaTransportAction -> action.copy(action = enumOr(v["action"], action.action))
    is ActionSpec.TorchToggle -> action.copy(enabled = v["enabled"]?.toBooleanStrictOrNull() ?: action.enabled)
    is ActionSpec.LocalOrTvNotice -> action.copy(message = v["message"] ?: action.message, targetTv = v["targetTv"]?.toBooleanStrictOrNull() ?: action.targetTv)
    is ActionSpec.HaServiceCall -> action.copy(domain = v["domain"] ?: action.domain, service = v["service"] ?: action.service, targetDevice = v["targetDevice"] ?: action.targetDevice)
    is ActionSpec.HttpWebhookAction -> action.copy(method = v["method"] ?: action.method, url = v["url"] ?: action.url)
    is ActionSpec.HermesAgentPrompt -> action.copy(prompt = v["prompt"] ?: action.prompt)
    is ActionSpec.SetPrivateDns -> action.copy(mode = v["mode"] ?: action.mode, hostname = v["hostname"] ?: action.hostname)
    is ActionSpec.WaitDelay -> action.copy(millis = v["millis"]?.toLongOrNull() ?: action.millis)
    is ActionSpec.DeviceControlAction -> action.copy(kind = enumOr(v["kind"], action.kind), value = v["value"] ?: action.value)
    is ActionSpec.TextToSpeechSpeak -> action.copy(textExpr = v["textExpr"] ?: action.textExpr, languageTag = v["languageTag"] ?: action.languageTag)
    is ActionSpec.ShellOrShizukuCommand -> action.copy(command = v["command"] ?: action.command, privilege = enumOr(v["privilege"], action.privilege))
    is ActionSpec.WaitForNetwork -> action.copy(timeoutSeconds = v["timeoutSeconds"]?.toIntOrNull() ?: action.timeoutSeconds)
    is ActionSpec.PlayCustomSound -> action.copy(soundPreset = v["soundPreset"] ?: action.soundPreset, volumePercent = v["volumePercent"]?.toIntOrNull() ?: action.volumePercent)
    is ActionSpec.CallControlAction -> action.copy(kind = enumOr(v["kind"], action.kind))
    is ActionSpec.SimDataSwitch -> action.copy(action = enumOr(v["action"], action.action))
    is ActionSpec.PlayMediaTarget -> action.copy(targetUri = v["targetUri"] ?: action.targetUri, mode = v["mode"] ?: action.mode, deviceTarget = v["deviceTarget"] ?: action.deviceTarget)
    is ActionSpec.SwitchAudioVideoMode -> action.copy(targetMode = v["targetMode"] ?: action.targetMode)
    is ActionSpec.SetAudioEqProfile -> action.copy(profileName = v["profileName"] ?: action.profileName)
    is ActionSpec.SwitchAmbilightPreset -> action.copy(preset = v["preset"] ?: action.preset)
    is ActionSpec.TransferCastPlayback -> action.copy(targetDevice = v["targetDevice"] ?: action.targetDevice)
    else -> action
}

private fun splitList(raw: String?): List<String>? =
    raw?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }

private inline fun <reified E : Enum<E>> enumOr(raw: String?, fallback: E): E =
    raw?.let { name -> runCatching { enumValueOf<E>(name.trim().uppercase()) }.getOrNull() } ?: fallback
