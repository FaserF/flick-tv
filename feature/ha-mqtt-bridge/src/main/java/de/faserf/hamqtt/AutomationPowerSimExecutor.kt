// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import de.faserf.automation.ActionSpec
import de.faserf.automation.ActionStepResult
import de.faserf.automation.DeviceControlKind
import de.faserf.automation.ShellPrivilegeLevel
import de.faserf.automation.SimSwitchKind
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Privileged Android power, refresh-rate, Airplane-keep-WiFi, Auto-Sync, and Dual-SIM failover
 * executor backed by Shizuku -> Loopback ADB -> Root with safe OS-Settings fallbacks.
 */
internal object AutomationPowerSimExecutor {
    private const val TAG = "AutoPowerSim"
    private const val CH_SIM = "automation_sim_failover"
    private const val NOTIF_SIM_ID = 4910

    suspend fun executePowerControl(
        ctx: Context,
        kind: DeviceControlKind,
        value: String,
        cfg: EcosystemConfigStore?,
        adb: LoopbackAdbClient?,
    ): ActionStepResult {
        val v = value.trim().lowercase()
        val isOn = v == "on" || v == "1" || v == "true"
        return when (kind) {
            DeviceControlKind.AIRPLANE_MODE -> {
                if (v == "on_keep_wifi") {
                    val cmd = "cmd connectivity airplane-mode enable && svc wifi enable"
                    val r = runPriv(ctx, cmd, cfg, adb)
                    if (r.succeeded) return ActionStepResult("airplane:keep_wifi", true, "enabled_wifi_on")
                    val fb = runCatching {
                        Settings.Global.putInt(ctx.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 1)
                    }.getOrDefault(false)
                    return ActionStepResult("airplane:keep_wifi", fb, if (fb) "settings_global" else r.output)
                }
                val cmd = "cmd connectivity airplane-mode ${if (isOn) "enable" else "disable"}"
                val r = runPriv(ctx, cmd, cfg, adb)
                if (r.succeeded) {
                    ActionStepResult("airplane_mode", true, if (isOn) "on" else "off")
                } else {
                    val fb = runCatching {
                        Settings.Global.putInt(ctx.contentResolver, Settings.Global.AIRPLANE_MODE_ON, if (isOn) 1 else 0)
                    }.getOrDefault(false)
                    ActionStepResult("airplane_mode", fb, if (fb) "settings_global" else r.output)
                }
            }
            DeviceControlKind.BATTERY_SAVER -> {
                val r = runPriv(ctx, "cmd power set-mode ${if (isOn) 1 else 0}", cfg, adb)
                ActionStepResult(
                    "battery_saver",
                    r.succeeded,
                    if (r.succeeded) { if (isOn) "on" else "off" } else r.output.ifBlank { "Requires Shizuku or ADB permission" },
                )
            }
            DeviceControlKind.SUPPRESS_AOD -> {
                val mode = if (isOn) "all" else "none"
                val r = runPriv(ctx, "cmd power suppress-ambient-display faserf_deep_saver $mode", cfg, adb)
                ActionStepResult(
                    "suppress_aod",
                    r.succeeded,
                    if (r.succeeded) mode else r.output.ifBlank { "Requires Shizuku or ADB permission" },
                )
            }
            DeviceControlKind.REFRESH_RATE -> {
                val hz = v.toIntOrNull()?.coerceIn(30, 144) ?: 60
                val cmd = "settings put system peak_refresh_rate $hz && settings put system min_refresh_rate ${minOf(hz, 60)}"
                val r = runPriv(ctx, cmd, cfg, adb)
                ActionStepResult(
                    "refresh_rate",
                    r.succeeded,
                    if (r.succeeded) "${hz}Hz" else r.output.ifBlank { "Requires Shizuku or ADB permission" },
                )
            }
            DeviceControlKind.AUTO_SYNC -> {
                val ok = runCatching {
                    ContentResolver.setMasterSyncAutomatically(isOn)
                    true
                }.getOrDefault(false)
                ActionStepResult(
                    "auto_sync",
                    ok,
                    if (ok) { if (isOn) "on" else "off" } else "System sync permission unavailable",
                )
            }
            DeviceControlKind.BLUETOOTH_TOGGLE -> {
                if (v == "off_if_idle") {
                    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    if (am?.isMusicActive == true || am?.isBluetoothScoOn == true) {
                        return ActionStepResult("bluetooth", true, "skipped_audio_active")
                    }
                }
                val cmd = if (v == "off" || v == "0" || v == "off_if_idle") "svc bluetooth disable" else "svc bluetooth enable"
                val r = runPriv(ctx, cmd, cfg, adb)
                ActionStepResult("bluetooth", r.succeeded, r.output)
            }
            else -> ActionStepResult(kind.name, false, "Not a power control")
        }
    }

    suspend fun executeSimDataSwitch(
        ctx: Context,
        spec: ActionSpec.SimDataSwitch,
        cfg: EcosystemConfigStore?,
        adb: LoopbackAdbClient?,
    ): ActionStepResult = withContext(Dispatchers.IO) {
        val targetSub = when (spec.action) {
            SimSwitchKind.ENABLE_AND_SET_DATA -> spec.targetSubId
            SimSwitchKind.RESTORE_AND_DISABLE -> spec.fallbackSubId
        }
        if (targetSub <= 0) {
            postSimSettingsNotification(
                ctx,
                title = if (spec.action == SimSwitchKind.ENABLE_AND_SET_DATA) "Switch mobile data SIM" else "Restore primary data SIM",
                body = "Configure target SIM subscription IDs in Automations → Dual-SIM Failover.",
            )
            return@withContext ActionStepResult("sim_switch", false, "SIM subId not configured")
        }
        val cmd = buildString {
            append("settings put global multi_sim_data_call $targetSub")
            append(" && settings put global mobile_data 1")
            append(" && cmd phone data enable")
        }
        val res = runPriv(ctx, cmd, cfg, adb)
        if (!res.succeeded) {
            FaserfLogger.w(TAG, "Privileged SIM switch fell back to notification: ${res.output}")
            postSimSettingsNotification(
                ctx,
                title = if (spec.action == SimSwitchKind.ENABLE_AND_SET_DATA) "Data cap reached — switch to SIM 2" else "Data restored — switch back to SIM 1",
                body = "Tap to open Android SIM Settings and complete the switch.",
            )
            return@withContext ActionStepResult("sim_switch:${spec.action.name}", false, "fallback_notified")
        }
        postSimSettingsNotification(
            ctx,
            title = if (spec.action == SimSwitchKind.ENABLE_AND_SET_DATA) "Switched data to backup SIM (#$targetSub)" else "Restored primary data SIM (#$targetSub)",
            body = "If eSIM slot activation is needed, tap to open SIM Manager.",
        )
        ActionStepResult("sim_switch:${spec.action.name}", true, "subId=$targetSub")
    }

    private fun postSimSettingsNotification(ctx: Context, title: String, body: String) {
        runCatching {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(NotificationChannel(CH_SIM, "SIM Failover", NotificationManager.IMPORTANCE_HIGH))
            }
            val settingsIntent = Intent(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) "android.settings.MANAGE_ALL_SIM_PROFILES_SETTINGS"
                else Settings.ACTION_DATA_ROAMING_SETTINGS,
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pi = PendingIntent.getActivity(ctx, NOTIF_SIM_ID, settingsIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(ctx, CH_SIM)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle(title)
                .setContentText(body)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            nm.notify(NOTIF_SIM_ID, n)
        }
    }

    private suspend fun runPriv(
        ctx: Context,
        command: String,
        cfg: EcosystemConfigStore?,
        adb: LoopbackAdbClient?,
    ): PrivilegeResult {
        val current = cfg?.current
        return PrivilegeCommandExecutor.execute(
            context = ctx,
            command = command,
            preferredMode = PrivilegeMode.AUTO,
            adbClient = adb,
            adbHost = current?.localAdbHost?.ifBlank { "127.0.0.1" } ?: "127.0.0.1",
            adbPort = current?.localAdbPort?.takeIf { it > 0 } ?: 5555,
        )
    }
}
