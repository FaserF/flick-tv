// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.telephony.SmsManager
import android.telecom.TelecomManager
import androidx.core.app.NotificationCompat
import de.faserf.automation.ActionSpec
import de.faserf.automation.ActionStepResult
import de.faserf.automation.AutoInputKind
import de.faserf.automation.AutomationVariableStore
import de.faserf.automation.CallControlKind
import de.faserf.automation.DeviceControlKind
import de.faserf.automation.DeviceSettingNamespace
import de.faserf.automation.FileOperationKind
import de.faserf.automation.NotificationOpKind
import de.faserf.automation.ShellPrivilegeLevel
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.HaMqttDiscovery
import de.faserf.common.MqttClientManager
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Real Android executors for all former `AutomationRuntimeBridge` stubs and all 1:1 Automation
 * actions (Torch, HTTP Webhook w/ response vars, AutoInput, System Settings, Device Control,
 * TTS, Clipboard, File Ops, Notifications, App Launch/Freeform, SMS/Call, Shizuku/ADB/Root).
 */
internal object AutomationActionExecutors {
    private const val TAG = "AutoExecutors"
    private val httpClient = FaserfHttpPool.client(connectTimeoutMs = 5_000, readTimeoutMs = 15_000)

    @Volatile private var ttsInstance: TextToSpeech? = null

    suspend fun executeExtended(
        ctx: Context,
        action: ActionSpec,
        vars: AutomationVariableStore,
        configStore: EcosystemConfigStore?,
        adbClient: LoopbackAdbClient?,
        mqttClient: MqttClientManager?,
    ): ActionStepResult = when (action) {
        is ActionSpec.TorchToggle -> toggleTorch(ctx, action.enabled)
        is ActionSpec.HttpWebhookAction -> runHttp(action, vars)
        is ActionSpec.SetPrivateDns -> setPrivateDns(ctx, action, configStore, adbClient)
        is ActionSpec.TailscaleToggle -> toggleTailscale(ctx, action.connect)
        is ActionSpec.ShieldDnsPause -> publishHaIntegration(configStore, mqttClient, "shield_dns", "pause", mapOf("minutes" to action.durationMinutes.toString()))
        is ActionSpec.OpenWrtAction -> publishHaIntegration(configStore, mqttClient, "openwrt", action.action, mapOf("target" to action.target))
        is ActionSpec.PaperlessUpload -> publishHaIntegration(configStore, mqttClient, "paperless", "upload", mapOf("tag" to action.tag))
        is ActionSpec.HermesAgentPrompt -> publishHaIntegration(configStore, mqttClient, "hermes", "prompt", mapOf("prompt" to vars.interpolate(action.prompt)))
        is ActionSpec.LauncherSurfaceOrAmbilight -> launchSurface(ctx, action.target, action.value)
        ActionSpec.FlushOfflineOutbox -> publishHaIntegration(configStore, mqttClient, "outbox", "flush", emptyMap())
        is ActionSpec.UiAutoInput -> runAutoInput(action, vars)
        is ActionSpec.SystemSettingWrite -> writeSystemSetting(ctx, action, vars, configStore, adbClient)
        is ActionSpec.DeviceControlAction -> runDeviceControl(ctx, action, vars, configStore, adbClient)
        is ActionSpec.TextToSpeechSpeak -> speakTts(ctx, vars.interpolate(action.textExpr), action.languageTag)
        is ActionSpec.ClipboardWrite -> writeClipboard(ctx, vars.interpolate(action.textExpr))
        is ActionSpec.FileOperation -> runFileOp(action, vars)
        is ActionSpec.NotificationAction -> runNotificationOp(ctx, action, vars)
        is ActionSpec.AppLaunchOrStop -> runAppLaunchOrStop(ctx, action, configStore, adbClient)
        is ActionSpec.SendSmsAction -> sendSms(ctx, action.phoneNumber, vars.interpolate(action.messageExpr))
        is ActionSpec.CallControlAction -> runCallControl(ctx, action.kind)
        is ActionSpec.ShellOrShizukuCommand -> runShell(ctx, action, vars, configStore, adbClient)
        is ActionSpec.FloatingOverlayScene -> runNotificationOp(
            ctx,
            ActionSpec.NotificationAction(NotificationOpKind.CREATE, "scenes", action.title, action.body, ongoing = false),
            vars,
        )
        is ActionSpec.WaitForNetwork -> AutomationHaExecutor.executeWaitForNetwork(ctx, action)
        is ActionSpec.HaEventFire -> AutomationHaExecutor.executeHaEventFire(action, configStore)
        is ActionSpec.PlayCustomSound -> {
            val res = DistinctChimePlayer.play(ctx, action)
            ActionStepResult("sound:${action.soundPreset}", res.isSuccess, res.getOrDefault(res.exceptionOrNull()?.message.orEmpty()))
        }
        is ActionSpec.SimDataSwitch -> AutomationPowerSimExecutor.executeSimDataSwitch(ctx, action, configStore, adbClient)
        is ActionSpec.PlayMediaTarget,
        is ActionSpec.SwitchAudioVideoMode,
        is ActionSpec.SetAudioEqProfile,
        is ActionSpec.SwitchAmbilightPreset,
        is ActionSpec.TransferCastPlayback,
        -> AutomationMediaExecutor.execute(ctx, action, vars, configStore, mqttClient)
        else -> ActionStepResult(action::class.java.simpleName, false, "Unhandled action type")
    }

    private fun toggleTorch(ctx: Context, enabled: Boolean): ActionStepResult = runCatching {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val camId = cm.cameraIdList.firstOrNull() ?: error("No camera found")
        cm.setTorchMode(camId, enabled)
        ActionStepResult("torch", true, if (enabled) "on" else "off")
    }.getOrElse { ActionStepResult("torch", false, it.message.orEmpty()) }

    private suspend fun runHttp(spec: ActionSpec.HttpWebhookAction, vars: AutomationVariableStore): ActionStepResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = vars.interpolate(spec.url)
                val bodyText = vars.interpolate(spec.bodyJson)
                val method = spec.method.uppercase(Locale.ROOT)
                val reqBody = if (method in setOf("GET", "HEAD", "DELETE")) null
                else bodyText.toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url(url).method(method, reqBody).build()
                httpClient.newCall(req).execute().use { resp ->
                    val payload = resp.body?.string().orEmpty().take(16_384)
                    vars.set("LAST_HTTP_CODE", resp.code.toString())
                    vars.set("LAST_HTTP_BODY", payload)
                    ActionStepResult("http:$method", resp.isSuccessful, "HTTP ${resp.code}")
                }
            }.getOrElse { ActionStepResult("http", false, it.message.orEmpty()) }
        }

    private suspend fun setPrivateDns(
        ctx: Context,
        spec: ActionSpec.SetPrivateDns,
        cfg: EcosystemConfigStore?,
        adb: LoopbackAdbClient?,
    ): ActionStepResult {
        val mode = spec.mode.lowercase(Locale.ROOT)
        val cmd = if (mode == "hostname" && spec.hostname.isNotBlank()) {
            "settings put global private_dns_mode hostname && settings put global private_dns_specifier ${spec.hostname}"
        } else {
            "settings put global private_dns_mode $mode"
        }
        val res = runPriv(ctx, cmd, ShellPrivilegeLevel.AUTO, cfg, adb)
        return ActionStepResult("private_dns:$mode", res.succeeded, res.output)
    }

    private fun toggleTailscale(ctx: Context, connect: Boolean): ActionStepResult = runCatching {
        val action = if (connect) "com.tailscale.ipn.CONNECT_VPN" else "com.tailscale.ipn.DISCONNECT_VPN"
        ctx.sendBroadcast(Intent(action).setClassName("com.tailscale.ipn", "com.tailscale.ipn.IPNReceiver"))
        ActionStepResult("tailscale", true, if (connect) "connect" else "disconnect")
    }.getOrElse { ActionStepResult("tailscale", false, it.message.orEmpty()) }

    private fun publishHaIntegration(
        configStore: EcosystemConfigStore?,
        mqttClient: MqttClientManager?,
        domain: String,
        action: String,
        extras: Map<String, String>,
    ): ActionStepResult {
        val cfg = configStore?.current ?: return ActionStepResult(domain, false, "Config missing")
        val mqtt = mqttClient ?: return ActionStepResult(domain, false, "MQTT missing")
        val base = HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)
        val payload = JSONObject().put("domain", domain).put("action", action).apply {
            extras.forEach { (k, v) -> put(k, v) }
        }.toString()
        val ok = mqtt.publish("$base/automation/integration", payload, qos = 1, retained = false)
        return ActionStepResult("$domain:$action", ok, if (ok) "published" else "mqtt_offline")
    }

    private fun launchSurface(ctx: Context, target: String, value: String): ActionStepResult = runCatching {
        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("faserf-app://$target?value=${android.net.Uri.encode(value)}"))
            .setPackage(ctx.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        ActionStepResult("surface:$target", true, value)
    }.getOrElse { ActionStepResult("surface:$target", false, it.message.orEmpty()) }

    private fun runAutoInput(spec: ActionSpec.UiAutoInput, vars: AutomationVariableStore): ActionStepResult {
        val svc = LauncherAccessibilityService.instance
            ?: return ActionStepResult("autoinput", false, "AccessibilityService not active")
        if (svc.isProtectedForeground()) {
            return ActionStepResult("autoinput", false, "Blocked in protected app")
        }
        val target = vars.interpolate(spec.target)
        val text = vars.interpolate(spec.text)
        val ok = when (spec.kind) {
            AutoInputKind.CLICK_TEXT -> svc.clickByText(target)
            AutoInputKind.CLICK_ID -> svc.clickByViewId(target)
            AutoInputKind.SWIPE -> svc.performSwipeString(target)
            AutoInputKind.TYPE_TEXT -> svc.typeTextIntoFocused(text)
            AutoInputKind.GLOBAL_ACTION -> svc.performGlobalKey(target)
        }
        return ActionStepResult("autoinput:${spec.kind.name}", ok, target)
    }

    private suspend fun writeSystemSetting(
        ctx: Context,
        spec: ActionSpec.SystemSettingWrite,
        vars: AutomationVariableStore,
        cfg: EcosystemConfigStore?,
        adb: LoopbackAdbClient?,
    ): ActionStepResult {
        val value = vars.interpolate(spec.valueExpr)
        if (spec.namespace == DeviceSettingNamespace.SYSTEM && Settings.System.canWrite(ctx)) {
            val ok = runCatching { Settings.System.putString(ctx.contentResolver, spec.key, value) }.getOrDefault(false)
            if (ok) return ActionStepResult("setting:${spec.key}", true, value)
        }
        if (hasWriteSecureSettings(ctx)) {
            val directOk = when (spec.namespace) {
                DeviceSettingNamespace.GLOBAL -> runCatching {
                    Settings.Global.putString(ctx.contentResolver, spec.key, value)
                }.getOrDefault(false)
                DeviceSettingNamespace.SECURE -> runCatching {
                    Settings.Secure.putString(ctx.contentResolver, spec.key, value)
                }.getOrDefault(false)
                DeviceSettingNamespace.SYSTEM -> false
            }
            if (directOk) {
                val ns = spec.namespace.name.lowercase(Locale.ROOT)
                return ActionStepResult("setting:$ns.${spec.key}", true, value)
            }
        }
        val ns = spec.namespace.name.lowercase(Locale.ROOT)
        val res = runPriv(ctx, "settings put $ns ${spec.key} \"$value\"", ShellPrivilegeLevel.AUTO, cfg, adb)
        return ActionStepResult("setting:$ns.${spec.key}", res.succeeded, res.output)
    }

    private fun hasWriteSecureSettings(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    private suspend fun runDeviceControl(
        ctx: Context,
        spec: ActionSpec.DeviceControlAction,
        vars: AutomationVariableStore,
        cfg: EcosystemConfigStore?,
        adb: LoopbackAdbClient?,
    ): ActionStepResult {
        val v = vars.interpolate(spec.value)
        val boundary = AutomationPowerSimExecutor.chargingBoundaryKey(ctx)
        val nowMs = System.currentTimeMillis()
        val guard = AutomationPowerSimExecutor.overrideGuard
        return when (spec.kind) {
            DeviceControlKind.BRIGHTNESS -> {
                val level = v.toIntOrNull()?.coerceIn(0, 255) ?: 128
                val curInt = runCatching { Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS) }.getOrNull()
                if (guard.shouldYieldToManual("brightness", curInt?.toString(), boundary, nowMs)) {
                    return ActionStepResult("brightness", true, "yielded_manual_override")
                }
                if (AutomationPowerSimExecutor.isBatterySaverOn(ctx) && curInt != null && level < curInt) {
                    return ActionStepResult("brightness", true, "yielded_battery_saver")
                }
                if (Settings.System.canWrite(ctx)) {
                    Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, level)
                    guard.recordAutomationWrite("brightness", level.toString(), boundary)
                    ActionStepResult("brightness", true, "$level")
                } else {
                    val r = runPriv(ctx, "settings put system screen_brightness $level", ShellPrivilegeLevel.AUTO, cfg, adb)
                    if (r.succeeded) guard.recordAutomationWrite("brightness", level.toString(), boundary)
                    ActionStepResult("brightness", r.succeeded, r.output)
                }
            }
            DeviceControlKind.SCREEN_TIMEOUT -> {
                val ms = (v.toIntOrNull() ?: 60) * 1000
                val cur = runCatching { Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT).toString() }.getOrNull()
                if (guard.shouldYieldToManual("screen_timeout", cur, boundary, nowMs)) {
                    return ActionStepResult("screen_timeout", true, "yielded_manual_override")
                }
                val r = runPriv(ctx, "settings put system screen_off_timeout $ms", ShellPrivilegeLevel.AUTO, cfg, adb)
                if (r.succeeded) guard.recordAutomationWrite("screen_timeout", ms.toString(), boundary)
                ActionStepResult("screen_timeout", r.succeeded, r.output)
            }
            DeviceControlKind.AUTO_ROTATE -> {
                val on = if (v.equals("on", true) || v == "1" || v.equals("true", true)) 1 else 0
                val cur = runCatching { Settings.System.getInt(ctx.contentResolver, Settings.System.ACCELEROMETER_ROTATION).toString() }.getOrNull()
                if (guard.shouldYieldToManual("auto_rotate", cur, boundary, nowMs)) {
                    return ActionStepResult("auto_rotate", true, "yielded_manual_override")
                }
                val r = runPriv(ctx, "settings put system accelerometer_rotation $on", ShellPrivilegeLevel.AUTO, cfg, adb)
                if (r.succeeded) guard.recordAutomationWrite("auto_rotate", on.toString(), boundary)
                ActionStepResult("auto_rotate", r.succeeded, "$on")
            }
            DeviceControlKind.LOCK_SCREEN -> {
                val dpm = ctx.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                val cn = ComponentName(ctx, AutomationDeviceAdminReceiver::class.java)
                if (dpm.isAdminActive(cn)) {
                    dpm.lockNow()
                    ActionStepResult("lock_screen", true)
                } else {
                    val ok = LauncherAccessibilityService.instance?.performGlobalKey("lock_screen") == true
                    ActionStepResult("lock_screen", ok)
                }
            }
            DeviceControlKind.VIBRATE -> {
                val ms = v.toLongOrNull()?.coerceIn(30L, 3000L) ?: 150L
                val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                }
                vib.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
                ActionStepResult("vibrate", true, "${ms}ms")
            }
            DeviceControlKind.RING_MODE -> runCatching {
                val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val target = when (v.lowercase(Locale.ROOT)) {
                    "silent" -> AudioManager.RINGER_MODE_SILENT
                    "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
                    else -> AudioManager.RINGER_MODE_NORMAL
                }
                if (target == AudioManager.RINGER_MODE_SILENT && !nm.isNotificationPolicyAccessGranted) {
                    return ActionStepResult("ring_mode", false, "DND policy access required")
                }
                am.ringerMode = target
                ActionStepResult("ring_mode", true, v)
            }.getOrElse { ActionStepResult("ring_mode", false, it.message.orEmpty()) }
            DeviceControlKind.WIFI_TOGGLE -> {
                val cmd = if (v.equals("off", true) || v == "0") "svc wifi disable" else "svc wifi enable"
                val r = runPriv(ctx, cmd, ShellPrivilegeLevel.AUTO, cfg, adb)
                ActionStepResult("wifi", r.succeeded, r.output)
            }
            DeviceControlKind.BLUETOOTH_TOGGLE,
            DeviceControlKind.AIRPLANE_MODE,
            DeviceControlKind.BATTERY_SAVER,
            DeviceControlKind.SUPPRESS_AOD,
            DeviceControlKind.REFRESH_RATE,
            DeviceControlKind.AUTO_SYNC,
            -> AutomationPowerSimExecutor.executePowerControl(ctx, spec.kind, v, cfg, adb)
        }
    }

    private fun speakTts(ctx: Context, text: String, languageTag: String): ActionStepResult = runCatching {
        val locale = Locale.forLanguageTag(languageTag.ifBlank { "de-DE" })
        val engine = ttsInstance ?: TextToSpeech(ctx) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ttsInstance?.language = locale
                ttsInstance?.speak(text, TextToSpeech.QUEUE_ADD, null, "auto_${System.currentTimeMillis()}")
            }
        }.also { ttsInstance = it }
        engine.language = locale
        engine.speak(text, TextToSpeech.QUEUE_ADD, null, "auto_${System.currentTimeMillis()}")
        ActionStepResult("tts", true, text.take(48))
    }.getOrElse { ActionStepResult("tts", false, it.message.orEmpty()) }

    private fun writeClipboard(ctx: Context, text: String): ActionStepResult = runCatching {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("SmartHome Automation", text))
        ActionStepResult("clipboard", true, "${text.length} chars")
    }.getOrElse { ActionStepResult("clipboard", false, it.message.orEmpty()) }

    private fun runFileOp(spec: ActionSpec.FileOperation, vars: AutomationVariableStore): ActionStepResult = runCatching {
        val file = File(vars.interpolate(spec.pathOrUri))
        when (spec.kind) {
            FileOperationKind.READ -> {
                val text = file.readText(Charsets.UTF_8)
                if (spec.contentOrTargetVar.isNotBlank()) vars.set(spec.contentOrTargetVar, text)
                ActionStepResult("file:read", true, "${text.length} chars")
            }
            FileOperationKind.WRITE -> {
                file.parentFile?.mkdirs()
                file.writeText(vars.interpolate(spec.contentOrTargetVar), Charsets.UTF_8)
                ActionStepResult("file:write", true, file.name)
            }
            FileOperationKind.APPEND -> {
                file.parentFile?.mkdirs()
                file.appendText(vars.interpolate(spec.contentOrTargetVar), Charsets.UTF_8)
                ActionStepResult("file:append", true, file.name)
            }
            FileOperationKind.DELETE -> ActionStepResult("file:delete", file.delete(), file.name)
            FileOperationKind.LIST -> {
                val names = file.list()?.joinToString(",").orEmpty()
                if (spec.contentOrTargetVar.isNotBlank()) vars.set(spec.contentOrTargetVar, names)
                ActionStepResult("file:list", true, names.take(64))
            }
        }
    }.getOrElse { ActionStepResult("file:${spec.kind.name}", false, it.message.orEmpty()) }

    private fun runNotificationOp(ctx: Context, spec: ActionSpec.NotificationAction, vars: AutomationVariableStore): ActionStepResult =
        runCatching {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (spec.kind == NotificationOpKind.CANCEL) {
                nm.cancel(spec.notificationId)
                return ActionStepResult("notif:cancel", true, "${spec.notificationId}")
            }
            val ch = de.faserf.notify.android.FaserfNotificationChannelRegistry.ensureCustomChannel(
                ctx,
                spec.channel.ifBlank { de.faserf.notify.android.FaserfNotificationChannelRegistry.CH_AUTO_ALERTS },
                if (NotificationUxHelpers.isGermanLocale()) "Automationen" else "Automations",
            )
            val title = vars.interpolate(spec.title).ifBlank { if (NotificationUxHelpers.isGermanLocale()) "Automation" else "Automation" }
            val text = vars.interpolate(spec.text)
            val openPi = NotificationUxHelpers.deepLinkIntent(ctx, "faserf-app://routines", spec.notificationId)
            val n = NotificationCompat.Builder(ctx, ch)
                .setSmallIcon(NotificationUxHelpers.resolveSmallIcon(ctx))
                .setContentTitle(title)
                .setSubText(if (NotificationUxHelpers.isGermanLocale()) "Automation" else "Automation")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(openPi)
                .setOngoing(spec.ongoing)
                .setAutoCancel(!spec.ongoing)
                .build()
            nm.notify(spec.notificationId, n)
            ActionStepResult("notif:${spec.kind.name}", true, title)
        }.getOrElse { ActionStepResult("notif", false, it.message.orEmpty()) }

    private suspend fun runAppLaunchOrStop(
        ctx: Context,
        spec: ActionSpec.AppLaunchOrStop,
        cfg: EcosystemConfigStore?,
        adb: LoopbackAdbClient?,
    ): ActionStepResult {
        if (spec.stop) {
            val r = runPriv(ctx, "am force-stop ${spec.packageName}", ShellPrivilegeLevel.AUTO, cfg, adb)
            return ActionStepResult("app:stop", r.succeeded, spec.packageName)
        }
        return runCatching {
            val intent = ctx.packageManager.getLaunchIntentForPackage(spec.packageName)
                ?: error("Launch intent not found for ${spec.packageName}")
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
            ActionStepResult("app:launch", true, spec.packageName)
        }.getOrElse { ActionStepResult("app:launch", false, it.message.orEmpty()) }
    }

    @Suppress("DEPRECATION")
    private fun sendSms(ctx: Context, phone: String, message: String): ActionStepResult = runCatching {
        val mgr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ctx.getSystemService(SmsManager::class.java)
        } else {
            SmsManager.getDefault()
        }
        mgr.sendTextMessage(phone, null, message, null, null)
        ActionStepResult("sms:send", true, phone)
    }.getOrElse { ActionStepResult("sms:send", false, it.message.orEmpty()) }

    @Suppress("MissingPermission", "DEPRECATION")
    private fun runCallControl(ctx: Context, kind: CallControlKind): ActionStepResult = runCatching {
        val tm = ctx.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        when (kind) {
            CallControlKind.ANSWER -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) tm.acceptRingingCall()
            CallControlKind.END -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) tm.endCall()
            CallControlKind.SILENCE -> tm.silenceRinger()
        }
        ActionStepResult("call:${kind.name}", true)
    }.getOrElse { ActionStepResult("call:${kind.name}", false, it.message.orEmpty()) }

    private suspend fun runShell(
        ctx: Context,
        spec: ActionSpec.ShellOrShizukuCommand,
        vars: AutomationVariableStore,
        cfg: EcosystemConfigStore?,
        adb: LoopbackAdbClient?,
    ): ActionStepResult {
        val res = runPriv(ctx, vars.interpolate(spec.command), spec.privilege, cfg, adb)
        if (spec.outputVar.isNotBlank()) vars.set(spec.outputVar, res.output)
        return ActionStepResult("shell:${res.usedMode.name}", res.succeeded, res.output.take(120))
    }

    private suspend fun runPriv(
        ctx: Context,
        command: String,
        level: ShellPrivilegeLevel,
        cfg: EcosystemConfigStore?,
        adb: LoopbackAdbClient?,
    ): PrivilegeResult {
        val mode = when (level) {
            ShellPrivilegeLevel.AUTO -> PrivilegeMode.AUTO
            ShellPrivilegeLevel.SHIZUKU -> PrivilegeMode.SHIZUKU
            ShellPrivilegeLevel.ADB -> PrivilegeMode.ADB
            ShellPrivilegeLevel.ROOT -> PrivilegeMode.ROOT
        }
        val current = cfg?.current
        return PrivilegeCommandExecutor.execute(
            context = ctx,
            command = command,
            preferredMode = mode,
            adbClient = adb,
            adbHost = current?.localAdbHost?.ifBlank { "127.0.0.1" } ?: "127.0.0.1",
            adbPort = current?.localAdbPort?.takeIf { it > 0 } ?: 5555,
        )
    }
}
