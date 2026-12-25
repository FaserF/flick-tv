// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.service.notification.StatusBarNotification
import de.faserf.automation.AlarmEventKind
import de.faserf.common.FaserfLogger
import java.util.concurrent.ConcurrentHashMap

/**
 * Zero-polling triple-signal detector for native Google Clock (`com.google.android.deskclock`)
 * and AOSP Clock (`com.android.deskclock`):
 * 1. Dynamic BroadcastReceiver for vendor/AOSP alarm alert/dismiss/snooze intents.
 * 2. `NotificationListenerService` hook for ongoing `CATEGORY_ALARM` notifications.
 * 3. `AccessibilityService` hook for foreground `AlarmActivity`.
 * Deduplicates simultaneous signals per [AlarmEventKind] within a 60s window.
 */
object GoogleClockAlarmMonitor {
    private const val TAG = "ClockAlarmMonitor"
    private const val DEDUP_WINDOW_MS = 60_000L

    private val CLOCK_PACKAGES = setOf(
        "com.google.android.deskclock",
        "com.android.deskclock",
        "com.sec.android.app.clockpackage",
        "com.oneplus.deskclock",
    )

    private val ALARM_ACTIONS = mapOf(
        "com.google.android.deskclock.ALARM_ALERT" to AlarmEventKind.RINGING,
        "com.android.deskclock.ALARM_ALERT" to AlarmEventKind.RINGING,
        "com.samsung.sec.android.clockpackage.alarm.ALARM_ALERT" to AlarmEventKind.RINGING,
        "com.google.android.deskclock.ALARM_DISMISS" to AlarmEventKind.DISMISSED,
        "com.android.deskclock.ALARM_DISMISS" to AlarmEventKind.DISMISSED,
        "com.google.android.deskclock.ALARM_DONE" to AlarmEventKind.DISMISSED,
        "com.android.deskclock.ALARM_DONE" to AlarmEventKind.DISMISSED,
        "com.google.android.deskclock.ALARM_SNOOZE" to AlarmEventKind.SNOOZED,
        "com.android.deskclock.ALARM_SNOOZE" to AlarmEventKind.SNOOZED,
    )

    private val RINGING_ACTION_TOKENS = listOf("dismiss", "verwerfen", "stop", "aus", "snooze", "schlummern")

    private val lastEmittedAtMs = ConcurrentHashMap<AlarmEventKind, Long>()
    private val activeAlarmNotifKeys = ConcurrentHashMap<String, Pair<String, String>>()

    @Volatile private var receiver: BroadcastReceiver? = null
    @Volatile var onAlarmEvent: ((AlarmEventKind, String, String) -> Unit)? = null

    fun register(context: Context) {
        if (receiver != null) return
        val filter = IntentFilter().apply {
            ALARM_ACTIONS.keys.forEach(::addAction)
        }
        val rx = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val action = intent.action ?: return
                val kind = classifyBroadcastAction(action) ?: return
                val pkg = if (action.startsWith("com.google.")) "com.google.android.deskclock" else action.substringBeforeLast(".")
                val label = intent.getStringExtra("alarm_label")
                    ?: intent.getStringExtra("label")
                    ?: ""
                emitIfFresh(kind, pkg, label)
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(rx, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(rx, filter)
            }
            receiver = rx
            FaserfLogger.i(TAG, "GoogleClockAlarmMonitor registered (${ALARM_ACTIONS.size} actions)")
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed to register alarm receiver: ${err.message}", err)
        }
    }

    fun unregister(context: Context) {
        val rx = receiver ?: return
        runCatching { context.unregisterReceiver(rx) }
        receiver = null
    }

    fun onNotificationPosted(sbn: StatusBarNotification, nowMs: Long = System.currentTimeMillis()): AlarmEventKind? {
        val pkg = sbn.packageName ?: return null
        val n = sbn.notification ?: return null
        val extras = n.extras
        val title = extras?.getCharSequence("android.title")?.toString().orEmpty()
        val text = extras?.getCharSequence("android.text")?.toString().orEmpty()
        val actions = n.actions?.mapNotNull { it.title?.toString() }.orEmpty()
        val isOngoing = (n.flags and Notification.FLAG_ONGOING_EVENT) != 0
        val kind = classifyNotification(pkg, n.category, isOngoing, title, text, actions) ?: return null
        val label = title.ifBlank { text }
        activeAlarmNotifKeys[sbn.key ?: "$pkg:${sbn.id}"] = pkg to label
        return if (emitIfFresh(kind, pkg, label, nowMs)) kind else null
    }

    fun onNotificationRemoved(sbn: StatusBarNotification, nowMs: Long = System.currentTimeMillis()): AlarmEventKind? {
        val key = sbn.key ?: "${sbn.packageName}:${sbn.id}"
        val tracked = activeAlarmNotifKeys.remove(key) ?: return null
        return if (emitIfFresh(AlarmEventKind.DISMISSED, tracked.first, tracked.second, nowMs)) AlarmEventKind.DISMISSED else null
    }

    fun onForegroundWindow(pkg: String, className: String, nowMs: Long = System.currentTimeMillis()): AlarmEventKind? {
        if (pkg !in CLOCK_PACKAGES) return null
        val cls = className.lowercase()
        if (!cls.contains("alarmactivity") && !cls.contains("firedalarm")) return null
        return if (emitIfFresh(AlarmEventKind.RINGING, pkg, "", nowMs)) AlarmEventKind.RINGING else null
    }

    internal fun classifyBroadcastAction(action: String): AlarmEventKind? = when {
        action.endsWith("ALARM_ALERT") -> AlarmEventKind.RINGING
        action.endsWith("ALARM_DISMISS") || action.endsWith("ALARM_DONE") -> AlarmEventKind.DISMISSED
        action.endsWith("ALARM_SNOOZE") -> AlarmEventKind.SNOOZED
        else -> null
    }

    internal fun classifyNotification(
        packageName: String,
        category: String?,
        isOngoing: Boolean,
        title: String,
        text: String,
        actionLabels: List<String>,
    ): AlarmEventKind? {
        if (packageName !in CLOCK_PACKAGES) return null
        val lowerActions = actionLabels.map { it.lowercase() }
        val hasAlarmActions = lowerActions.any { lbl -> RINGING_ACTION_TOKENS.any { lbl.contains(it) } }
        val combined = "$title $text".lowercase()
        val looksSnoozed = combined.contains("snoozed") || combined.contains("schlummert")
        if (looksSnoozed && isOngoing) return AlarmEventKind.SNOOZED
        val looksRinging = category == Notification.CATEGORY_ALARM && (isOngoing || hasAlarmActions)
        val looksUpcoming = combined.contains("upcoming alarm") || combined.contains("nächster wecker")
        if (looksUpcoming) return null
        return if (looksRinging || (isOngoing && hasAlarmActions)) AlarmEventKind.RINGING else null
    }

    internal fun emitIfFresh(
        kind: AlarmEventKind,
        packageName: String,
        label: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val last = lastEmittedAtMs[kind] ?: 0L
        if (nowMs - last < DEDUP_WINDOW_MS && last > 0L) return false
        lastEmittedAtMs[kind] = nowMs
        FaserfLogger.i(TAG, "Alarm event=$kind pkg=$packageName label=${label.take(32)}")
        val listener = onAlarmEvent
        if (listener != null) {
            listener(kind, packageName, label)
        } else {
            AutomationRuntimeBridge.dispatchAlarmClockEvent(kind, packageName, label)
        }
        return true
    }

    internal fun resetForTest() {
        lastEmittedAtMs.clear()
        activeAlarmNotifKeys.clear()
        onAlarmEvent = null
    }
}
