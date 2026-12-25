// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.phonelink

import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.telecom.TelecomManager
import android.telephony.SmsManager
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.AccessibilityRpcHelper
import de.faserf.hamqtt.LauncherAccessibilityService
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.MessagingNotificationBridge
import de.faserf.hamqtt.NotificationActionHelper
import org.json.JSONArray
import org.json.JSONObject

/**
 * Unified JSON-RPC dispatcher powering both direct LAN P2P Phone Link and Hub WebSocket transport.
 */
object PhoneLinkRpcDispatcher {
    private const val TAG = "PhoneLinkRpc"

    fun collectTelemetry(context: Context): JSONObject {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else (bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1)
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val netType = when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true -> "vpn"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "ethernet"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "wifi"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "cellular"
            else -> "offline"
        }
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val ringer = when (am?.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "silent"
            AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
            else -> "normal"
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val dnd = nm?.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        return JSONObject()
            .put("ok", true)
            .put("battery_pct", batteryPct)
            .put("charging", charging)
            .put("network_type", netType)
            .put("at_home", netType == "wifi" || netType == "ethernet")
            .put("ringer_mode", ringer)
            .put("dnd_mode", if (dnd) "on" else "off")
            .put("model", Build.MODEL.orEmpty())
            .put("android_version", Build.VERSION.RELEASE.orEmpty())
            .put("app", "de.fabiseitz.launcher")
            .put("notifications_granted", LauncherNotificationListenerService.instance != null)
            .put("accessibility_granted", LauncherAccessibilityService.instance != null)
            .put("protected_app_active", LauncherAccessibilityService.instance?.isProtectedForeground() == true)
    }

    fun dispatch(context: Context, method: String, params: JSONObject, config: PhoneLinkConfigStore): JSONObject {
        val m = method.trim()
        PhoneLinkEventBus.log("rpc:$m", params.toString().take(120))
        return when (m) {
            "ping" -> JSONObject().put("ok", true).put("ts", System.currentTimeMillis() / 1000)
            "telemetry", "get_telemetry", "get_status", "status", "wake_sync" -> collectTelemetry(context)
            "ring_device", "find_phone" -> ringDevice(context)
            "end_call" -> endCall(context)
            "answer_call" -> answerCall(context)
            "get_logs" -> JSONObject().put("ok", true).put("logs", PhoneLinkEventBus.getLogs(params.optInt("limit", 50)))
            "notification_list" -> {
                val list = NotificationActionHelper.listActiveNotifications(
                    LauncherNotificationListenerService.instance,
                    maxItems = params.optInt("limit", 40),
                    mutedPackages = config.mutedPackages,
                )
                JSONObject().put("ok", true).put("notifications", list)
            }
            "notification_reply" -> {
                val ok = NotificationActionHelper.replyToNotification(
                    LauncherNotificationListenerService.instance,
                    params.optString("key"),
                    params.optString("text", params.optString("reply")),
                )
                JSONObject().put("ok", ok)
            }
            "notification_action" -> {
                val ok = NotificationActionHelper.invokeAction(
                    LauncherNotificationListenerService.instance,
                    params.optString("key"),
                    params.optInt("action_index", 0),
                )
                JSONObject().put("ok", ok)
            }
            "notification_dismiss" -> {
                val ok = NotificationActionHelper.dismiss(
                    LauncherNotificationListenerService.instance,
                    params.optString("key"),
                )
                JSONObject().put("ok", ok)
            }
            "sms_list", "get_messages" -> readSmsList(context, params.optInt("limit", 40))
            "sms_send", "send_sms" -> sendSms(context, params.optString("to"), params.optString("body", params.optString("message")))
            "comms_threads" -> buildUnifiedCommsThreads(context)
            "call_log_list", "get_calls" -> readCallLogs(context, params.optInt("limit", 30))
            "place_call" -> placeCall(context, params.optString("number", params.optString("to")))
            "list_photos" -> PhoneLinkMediaAndFiles.listPhotos(context, params.optInt("limit", 30), params.optInt("offset", 0))
            "photo_get" -> PhoneLinkMediaAndFiles.getPhoto(context, params.optString("photo_id"), params.optBoolean("full", false))
            "file_list", "tv_list_files" -> PhoneLinkMediaAndFiles.listFiles(context, params.optString("folder", "download"))
            "file_read_b64", "file_download" -> PhoneLinkMediaAndFiles.readFileB64(context, params.optString("folder", "download"), params.optString("filename"))
            "file_write_b64", "tv_push_file" -> PhoneLinkMediaAndFiles.writeFileB64(context, params.optString("folder", "download"), params.optString("filename"), params.optString("content_b64"))
            "file_delete", "tv_delete_file" -> PhoneLinkMediaAndFiles.deleteFile(context, params.optString("folder", "download"), params.optString("filename"))
            "cleanup_analyze" -> PhoneLinkMediaAndFiles.analyzeCache(context)
            "cleanup_execute" -> PhoneLinkMediaAndFiles.executeCacheCleanup(context)
            "get_clipboard" -> readClipboard(context)
            "set_clipboard" -> writeClipboard(context, params.optString("text"))
            "set_volume" -> setVolume(context, params.optInt("level", 50))
            "set_ringer" -> setRinger(context, params.optString("mode", "normal"))
            "set_dnd" -> setDnd(context, params.optBoolean("enabled", false))
            "set_torch" -> setTorch(context, params.optBoolean("enabled", false))
            "screen_stream_start" -> {
                PhoneLinkScreenStreamer.start(context, params.optString("session_id", "lan"), params.optInt("fps", 12))
                JSONObject().put("ok", true).put("mode", PhoneLinkEventBus.status.value.streamMode)
            }
            "screen_stream_stop" -> {
                PhoneLinkScreenStreamer.stop()
                JSONObject().put("ok", true)
            }
            "request_media_projection" -> {
                MediaProjectionConsentActivity.launch(context)
                JSONObject().put("ok", true).put("prompted", true)
            }
            "ui_tap_pct" -> JSONObject().put("ok", LauncherAccessibilityService.instance?.performTap(params.optDouble("x_pct", 0.5).toFloat(), params.optDouble("y_pct", 0.5).toFloat()) == true)
            "ui_swipe" -> {
                val svc = LauncherAccessibilityService.instance
                val ok = svc != null && AccessibilityRpcHelper.performSwipePct(
                    svc,
                    params.optDouble("x1_pct", params.optDouble("x1", 0.5)),
                    params.optDouble("y1_pct", params.optDouble("y1", 0.75)),
                    params.optDouble("x2_pct", params.optDouble("x2", 0.5)),
                    params.optDouble("y2_pct", params.optDouble("y2", 0.25)),
                    params.optLong("duration_ms", 260L),
                )
                JSONObject().put("ok", ok)
            }
            "ui_scroll" -> {
                val svc = LauncherAccessibilityService.instance
                JSONObject().put("ok", svc != null && AccessibilityRpcHelper.performScroll(svc, params.optString("direction", "down")))
            }
            "ui_press_back", "ui_press_home", "ui_press_recents", "ui_open_notifications", "ui_open_quick_settings" -> {
                val mapped = m.removePrefix("ui_press_").removePrefix("ui_open_")
                JSONObject().put("ok", LauncherAccessibilityService.instance?.performGlobalKey(mapped) == true)
            }
            "ui_text", "tv_type_text" -> JSONObject().put("ok", LauncherAccessibilityService.instance?.injectText(params.optString("text")) == true)
            "ui_get_screen_state", "android_get_screen_state" ->
                LauncherAccessibilityService.instance?.let { AccessibilityRpcHelper.dumpCompactUiTree(it).put("ok", true) }
                    ?: JSONObject().put("ok", false).put("error", "accessibility not active")
            "android_node_action" -> {
                val svc = LauncherAccessibilityService.instance
                val ok = svc != null && AccessibilityRpcHelper.actOnNode(
                    svc,
                    params.optString("selector_key", "text"),
                    params.optString("selector_value"),
                    params.optString("action", "click"),
                    params.optString("text"),
                )
                JSONObject().put("ok", ok)
            }
            "list_apps", "tv_list_apps" -> listApps(context)
            "launch_app", "open_app" -> launchApp(context, params.optString("package", params.optString("app_id")))
            else -> JSONObject().put("ok", false).put("error", "Unsupported RPC method: $m")
        }
    }

    private fun readSmsList(context: Context, limit: Int): JSONObject {
        val list = JSONArray()
        runCatching {
            context.contentResolver.query(
                Uri.parse("content://sms"),
                arrayOf("address", "body", "date", "type"),
                null,
                null,
                "date DESC",
            )?.use { cur ->
                var c = 0
                while (cur.moveToNext() && c < limit.coerceIn(1, 100)) {
                    list.put(
                        JSONObject()
                            .put("address", cur.getString(0).orEmpty())
                            .put("sender", cur.getString(0).orEmpty())
                            .put("body", cur.getString(1).orEmpty())
                            .put("date", cur.getLong(2))
                            .put("type", if (cur.getInt(3) == 2) "sent" else "inbox"),
                    )
                    c++
                }
            }
        }.onFailure { err -> FaserfLogger.w(TAG, "SMS read failed", err) }
        return JSONObject().put("ok", true).put("sms", list)
    }

    private fun sendSms(context: Context, to: String, body: String): JSONObject {
        if (to.isBlank() || body.isBlank()) return JSONObject().put("ok", false).put("error", "to and body required")
        return runCatching {
            val mgr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            val parts = mgr.divideMessage(body)
            if (parts.size > 1) mgr.sendMultipartTextMessage(to, null, parts, null, null)
            else mgr.sendTextMessage(to, null, body, null, null)
            JSONObject().put("ok", true).put("to", to)
        }.getOrElse { err -> JSONObject().put("ok", false).put("error", err.message ?: "sms failed") }
    }

    private fun buildUnifiedCommsThreads(context: Context): JSONObject {
        val threads = JSONArray()
        MessagingNotificationBridge.threads.value.forEach { t ->
            val channelName = when {
                t.packageName.contains("whatsapp", ignoreCase = true) -> "whatsapp"
                t.packageName.contains("telegram", ignoreCase = true) -> "telegram"
                t.packageName.contains("signal", ignoreCase = true) -> "signal"
                else -> "messenger"
            }
            val latestPreview = t.messages.lastOrNull()?.text.orEmpty()
            threads.put(
                JSONObject()
                    .put("thread_id", t.key)
                    .put("channel", channelName)
                    .put("title", t.conversationTitle.ifBlank { t.sender })
                    .put("sender", t.sender)
                    .put("preview", latestPreview)
                    .put("timestamp", t.postTimeMs)
                    .put("has_inline_reply", t.hasInlineReply),
            )
        }
        val smsArr = readSmsList(context, 40).optJSONArray("sms") ?: JSONArray()
        val seenSms = HashSet<String>()
        for (i in 0 until smsArr.length()) {
            val msg = smsArr.getJSONObject(i)
            val addr = msg.optString("address")
            if (addr.isBlank() || !seenSms.add(addr)) continue
            threads.put(
                JSONObject()
                    .put("thread_id", "sms:$addr")
                    .put("channel", "sms")
                    .put("title", addr)
                    .put("sender", addr)
                    .put("preview", msg.optString("body"))
                    .put("timestamp", msg.optLong("date"))
                    .put("has_inline_reply", true),
            )
        }
        return JSONObject().put("ok", true).put("threads", threads)
    }

    private fun readCallLogs(context: Context, limit: Int): JSONObject {
        val list = JSONArray()
        runCatching {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION),
                null,
                null,
                "${CallLog.Calls.DATE} DESC",
            )?.use { cur ->
                var c = 0
                while (cur.moveToNext() && c < limit.coerceIn(1, 80)) {
                    val t = when (cur.getInt(2)) {
                        CallLog.Calls.INCOMING_TYPE -> "incoming"
                        CallLog.Calls.OUTGOING_TYPE -> "outgoing"
                        CallLog.Calls.MISSED_TYPE -> "missed"
                        else -> "other"
                    }
                    list.put(
                        JSONObject()
                            .put("number", cur.getString(0).orEmpty())
                            .put("name", cur.getString(1).orEmpty())
                            .put("type", t)
                            .put("date", cur.getLong(3))
                            .put("duration", cur.getLong(4)),
                    )
                    c++
                }
            }
        }.onFailure { err -> FaserfLogger.w(TAG, "Call log read failed", err) }
        return JSONObject().put("ok", true).put("calls", list)
    }

    private fun placeCall(context: Context, number: String): JSONObject {
        val clean = number.trim()
        if (clean.isEmpty()) return JSONObject().put("ok", false).put("error", "number required")
        val ok = runCatching {
            val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$clean")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
        return JSONObject().put("ok", ok)
    }

    private fun readClipboard(context: Context): JSONObject {
        val cm = context.getSystemService(ClipboardManager::class.java)
        val txt = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        return JSONObject().put("ok", true).put("text", txt)
    }

    private fun writeClipboard(context: Context, text: String): JSONObject {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText("phone-link", text))
        return JSONObject().put("ok", cm != null)
    }

    private fun setVolume(context: Context, pct: Int): JSONObject {
        val am = context.getSystemService(AudioManager::class.java) ?: return JSONObject().put("ok", false)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, (max * pct.coerceIn(0, 100)) / 100, 0)
        return JSONObject().put("ok", true)
    }

    private fun setRinger(context: Context, mode: String): JSONObject {
        val am = context.getSystemService(AudioManager::class.java) ?: return JSONObject().put("ok", false)
        val target = when (mode.lowercase()) {
            "silent" -> AudioManager.RINGER_MODE_SILENT
            "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        val ok = runCatching { am.ringerMode = target; true }.getOrDefault(false)
        return JSONObject().put("ok", ok)
    }

    private fun setDnd(context: Context, enabled: Boolean): JSONObject {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return JSONObject().put("ok", false)
        if (!nm.isNotificationPolicyAccessGranted) return JSONObject().put("ok", false).put("error", "dnd permission missing")
        nm.setInterruptionFilter(if (enabled) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
        return JSONObject().put("ok", true)
    }

    private fun setTorch(context: Context, enabled: Boolean): JSONObject {
        return runCatching {
            val cm = context.getSystemService(CameraManager::class.java) ?: return JSONObject().put("ok", false)
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return JSONObject().put("ok", false).put("error", "no torch")
            cm.setTorchMode(id, enabled)
            JSONObject().put("ok", true)
        }.getOrElse { err -> JSONObject().put("ok", false).put("error", err.message ?: "torch failed") }
    }

    private fun listApps(context: Context): JSONObject {
        val pm = context.packageManager
        val out = JSONArray()
        pm.getInstalledApplications(0)
            .filter { pm.getLaunchIntentForPackage(it.packageName) != null }
            .take(120)
            .forEach { ai ->
                out.put(JSONObject().put("package", ai.packageName).put("label", pm.getApplicationLabel(ai).toString()))
            }
        return JSONObject().put("ok", true).put("apps", out)
    }

    private fun launchApp(context: Context, pkg: String): JSONObject {
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?: return JSONObject().put("ok", false).put("error", "app not found")
        context.startActivity(intent)
        return JSONObject().put("ok", true)
    }

    private fun ringDevice(context: Context): JSONObject {
        return runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val rt = RingtoneManager.getRingtone(context, uri)
                ?: return JSONObject().put("ok", false).put("error", "no ringtone")
            rt.play()
            Handler(Looper.getMainLooper()).postDelayed({ runCatching { rt.stop() } }, 4_000L)
            JSONObject().put("ok", true).put("ringing", true)
        }.getOrElse { err -> JSONObject().put("ok", false).put("error", err.message ?: "ring failed") }
    }

    @Suppress("DEPRECATION", "MissingPermission")
    private fun endCall(context: Context): JSONObject {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return JSONObject().put("ok", false).put("error", "requires API 28+")
        }
        val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            ?: return JSONObject().put("ok", false).put("error", "no telecom service")
        return runCatching {
            val ok = tm.endCall()
            JSONObject().put("ok", ok)
        }.getOrElse { err ->
            JSONObject().put("ok", false).put("error", err.message ?: "ANSWER_PHONE_CALLS permission required")
        }
    }

    @Suppress("DEPRECATION", "MissingPermission")
    private fun answerCall(context: Context): JSONObject {
        val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            ?: return JSONObject().put("ok", false).put("error", "no telecom service")
        return runCatching {
            tm.acceptRingingCall()
            JSONObject().put("ok", true)
        }.getOrElse { err ->
            JSONObject().put("ok", false).put("error", err.message ?: "ANSWER_PHONE_CALLS permission required")
        }
    }
}
