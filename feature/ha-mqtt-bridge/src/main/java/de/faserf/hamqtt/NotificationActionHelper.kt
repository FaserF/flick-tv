// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import de.faserf.common.FaserfLogger
import org.json.JSONArray
import org.json.JSONObject

/**
 * Helper for Phone Link live notification inspection, dismiss, action buttons, and RemoteInput inline replies.
 */
object NotificationActionHelper {
    private const val TAG = "NotificationActionHelper"

    fun sbnToJson(service: NotificationListenerService, sbn: StatusBarNotification): JSONObject {
        val notif = sbn.notification
        val extras = notif?.extras
        val pkg = sbn.packageName.orEmpty()
        val appLabel = runCatching {
            val ai = service.packageManager.getApplicationInfo(pkg, 0)
            service.packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault(pkg.substringAfterLast('.'))
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val text = (
            extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras?.getCharSequence(Notification.EXTRA_TEXT)
            )?.toString().orEmpty().trim()
        val actionsJson = JSONArray()
        var hasInlineReply = false
        notif?.actions?.forEachIndexed { idx, action ->
            val canReply = !action.remoteInputs.isNullOrEmpty()
            if (canReply) hasInlineReply = true
            actionsJson.put(
                JSONObject()
                    .put("index", idx)
                    .put("title", action.title?.toString().orEmpty())
                    .put("has_reply", canReply),
            )
        }
        return JSONObject()
            .put("key", sbn.key)
            .put("id", sbn.key)
            .put("pkg", pkg)
            .put("package", pkg)
            .put("app", appLabel)
            .put("title", title)
            .put("text", text)
            .put("timestamp", sbn.postTime)
            .put("post_time", sbn.postTime)
            .put("has_inline_reply", hasInlineReply)
            .put("actions", actionsJson)
    }

    fun listActiveNotifications(
        service: NotificationListenerService?,
        maxItems: Int = 40,
        mutedPackages: Set<String> = emptySet(),
    ): JSONArray {
        val out = JSONArray()
        val svc = service ?: return out
        val active = runCatching { svc.activeNotifications }.getOrNull() ?: return out
        val ownPkg = svc.packageName
        active
            .filter { sbn ->
                val pkg = sbn.packageName.orEmpty()
                val n = sbn.notification ?: return@filter false
                pkg.isNotBlank() &&
                    pkg != ownPkg &&
                    pkg != "android" &&
                    pkg != "com.android.systemui" &&
                    pkg !in mutedPackages &&
                    (n.flags and Notification.FLAG_GROUP_SUMMARY) == 0 &&
                    (n.flags and Notification.FLAG_ONGOING_EVENT) == 0
            }
            .sortedByDescending { it.postTime }
            .take(maxItems.coerceIn(1, 100))
            .forEach { sbn ->
                val obj = sbnToJson(svc, sbn)
                if (obj.optString("title").isNotBlank() || obj.optString("text").isNotBlank()) {
                    out.put(obj)
                }
            }
        return out
    }

    fun replyToNotification(service: NotificationListenerService?, key: String, replyText: String): Boolean {
        val svc = service ?: return false
        val cleanText = replyText.trim()
        if (key.isBlank() || cleanText.isEmpty()) return false
        val sbn = runCatching { svc.activeNotifications }.getOrNull()?.firstOrNull { it.key == key } ?: return false
        val replyAction = sbn.notification?.actions?.firstOrNull { !it.remoteInputs.isNullOrEmpty() } ?: return false
        val remoteInputs = replyAction.remoteInputs ?: return false
        val intent = Intent()
        val bundle = Bundle()
        for (ri in remoteInputs) {
            bundle.putCharSequence(ri.resultKey, cleanText)
        }
        RemoteInput.addResultsToIntent(remoteInputs, intent, bundle)
        return runCatching {
            replyAction.actionIntent.send(svc, 0, intent)
            true
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Inline reply failed for key=$key", err)
        }.getOrDefault(false)
    }

    fun invokeAction(service: NotificationListenerService?, key: String, actionIndex: Int): Boolean {
        val svc = service ?: return false
        val sbn = runCatching { svc.activeNotifications }.getOrNull()?.firstOrNull { it.key == key } ?: return false
        val actions = sbn.notification?.actions ?: return false
        if (actionIndex !in actions.indices) return false
        return runCatching {
            actions[actionIndex].actionIntent.send()
            true
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Notification action $actionIndex failed for $key", err)
        }.getOrDefault(false)
    }

    fun dismiss(service: NotificationListenerService?, key: String): Boolean {
        val svc = service ?: return false
        if (key.isBlank()) return false
        return runCatching {
            svc.cancelNotification(key)
            true
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Dismiss notification failed for $key", err)
        }.getOrDefault(false)
    }
}
