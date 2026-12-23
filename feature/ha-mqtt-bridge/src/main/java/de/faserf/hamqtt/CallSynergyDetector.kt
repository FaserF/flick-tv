// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.app.Notification
import android.os.Build
import android.service.notification.StatusBarNotification
import java.util.concurrent.ConcurrentHashMap

enum class CallSource(
    val key: String,
    val label: String,
    val accentHex: String,
    val rgb: List<Int>,
) {
    NATIVE("phone", "Telefon", "#38BDF8", listOf(56, 189, 248)),
    WHATSAPP("whatsapp", "WhatsApp", "#25D366", listOf(37, 211, 102)),
    TELEGRAM("telegram", "Telegram", "#229ED9", listOf(34, 158, 217)),
    SIGNAL("signal", "Signal", "#3A76F0", listOf(58, 118, 240)),
    VOIP("voip", "VoIP", "#A78BFA", listOf(167, 139, 250)),
    ;

    companion object {
        fun fromPackage(pkg: String): CallSource = when {
            pkg.contains("whatsapp", ignoreCase = true) -> WHATSAPP
            pkg.contains("telegram", ignoreCase = true) || pkg.contains("nekox", ignoreCase = true) || pkg.contains("ayugram", ignoreCase = true) -> TELEGRAM
            pkg.contains("thoughtcrime.securesms", ignoreCase = true) || pkg.contains("signal", ignoreCase = true) -> SIGNAL
            pkg.contains("dialer", ignoreCase = true) || pkg.contains("telecom", ignoreCase = true) || pkg.contains("incallui", ignoreCase = true) || pkg.contains("android.phone", ignoreCase = true) -> NATIVE
            else -> VOIP
        }
    }
}

data class CallSynergyEvent(
    val callId: String,
    val state: String, // "ringing" | "active" | "ended"
    val caller: String,
    val source: CallSource,
    val packageName: String,
    val timestampMs: Long,
)

/**
 * Classifies incoming native & VoIP calls (WhatsApp, Telegram, Signal, Teams/Meet/etc.)
 * from NotificationListenerService & Telephony broadcasts while rejecting regular chats.
 */
object CallSynergyDetector {
    private val activeCalls = ConcurrentHashMap<String, CallSynergyEvent>()
    private val lastEmitSig = ConcurrentHashMap<String, Pair<String, Long>>()

    @Volatile
    var onCallEvent: ((CallSynergyEvent) -> Unit)? = null

    private val KNOWN_VOIP_PACKAGES = setOf(
        "com.whatsapp",
        "com.whatsapp.w4b",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.telegram.plus",
        "org.thoughtcrime.securesms",
        "com.microsoft.teams",
        "com.google.android.apps.tachyon",
        "com.google.android.apps.meetings",
        "com.discord",
        "com.viber.voip",
        "com.skype.raider",
        "us.zoom.videomeetings",
    )

    private val ANSWER_TOKENS = listOf("answer", "accept", "annehmen", "abheben", "video call", "join")
    private val DECLINE_TOKENS = listOf("decline", "reject", "ablehnen", "auflegen", "hang up", "end call", "beenden")
    private val RINGING_TEXT_TOKENS = listOf(
        "incoming call",
        "incoming voice",
        "incoming video",
        "eingehender anruf",
        "eingehender sprach",
        "eingehender video",
        "is calling",
        "ruft an",
        "klingelt",
    )
    private val ACTIVE_TEXT_TOKENS = listOf(
        "ongoing call",
        "active call",
        "voice call",
        "in call",
        "anruf läuft",
        "laufender anruf",
        "sprachansicht",
        "im anruf",
    )
    private val GENERIC_TITLES = setOf(
        "incoming call",
        "incoming voice call",
        "incoming video call",
        "eingehender anruf",
        "ongoing call",
        "whatsapp",
        "telegram",
        "signal",
        "telefon",
        "phone",
        "call",
        "anruf",
    )

    /**
     * Pure JVM-testable notification classifier. Returns `null` for non-call notifications.
     */
    fun classifyNotification(
        packageName: String,
        category: String?,
        hasFullScreenIntent: Boolean,
        isOngoing: Boolean,
        title: String,
        text: String,
        actionLabels: List<String>,
    ): Pair<String, String>? {
        val pkgLower = packageName.lowercase()
        val isKnownVoip = pkgLower in KNOWN_VOIP_PACKAGES ||
            pkgLower.contains("dialer") ||
            pkgLower.contains("incallui") ||
            pkgLower.contains("telecom") ||
            pkgLower.contains("whatsapp") ||
            pkgLower.contains("telegram")
        val actionsLower = actionLabels.map { it.lowercase() }
        val hasAnswerAction = actionsLower.any { lbl -> ANSWER_TOKENS.any { lbl.contains(it) } }
        val hasDeclineAction = actionsLower.any { lbl -> DECLINE_TOKENS.any { lbl.contains(it) } }
        val combined = "${title.lowercase()} ${text.lowercase()}"
        val looksRinging = RINGING_TEXT_TOKENS.any { combined.contains(it) }
        val looksActive = ACTIVE_TEXT_TOKENS.any { combined.contains(it) }

        val isCall = when {
            category == "call" -> true
            category == "msg" && !hasFullScreenIntent && !(hasAnswerAction && hasDeclineAction) -> false
            hasFullScreenIntent && (isKnownVoip || hasAnswerAction || hasDeclineAction || looksRinging) -> true
            hasAnswerAction && hasDeclineAction -> true
            isOngoing && isKnownVoip && (looksRinging || looksActive || hasDeclineAction) -> true
            else -> false
        }
        if (!isCall) return null

        val state = when {
            hasAnswerAction || looksRinging -> "ringing"
            looksActive || (isOngoing && hasDeclineAction && !hasAnswerAction) -> "active"
            else -> "ringing"
        }
        val caller = extractCaller(title, text)
        return state to caller
    }

    fun extractCaller(title: String, text: String): String {
        val t = title.trim()
        val b = text.trim()
        val cleanTitle = t.takeIf { it.isNotBlank() && it.lowercase() !in GENERIC_TITLES }
        val cleanBody = b
            .replace(Regex("(?i)(incoming (voice |video )?call|eingehender (sprach|video)?anruf|ongoing call|laufender anruf|ruft an|is calling).*"), "")
            .trim(' ', '-', '·', '•', ':', '\n', '\t')
            .takeIf { it.isNotBlank() && it.lowercase() !in GENERIC_TITLES }
        return (cleanTitle ?: cleanBody ?: t.ifBlank { "Unbekannt" }).take(60)
    }

    fun onNotificationPosted(sbn: StatusBarNotification, nowMs: Long = System.currentTimeMillis()): CallSynergyEvent? {
        val pkg = sbn.packageName ?: return null
        val n = sbn.notification ?: return null
        val extras = n.extras
        val title = extras?.getCharSequence("android.title")?.toString().orEmpty()
        val text = extras?.getCharSequence("android.text")?.toString().orEmpty()
        val actionLabels = n.actions?.mapNotNull { it.title?.toString() }.orEmpty()
        val isOngoing = (n.flags and Notification.FLAG_ONGOING_EVENT) != 0
        val hasFsi = n.fullScreenIntent != null
        val category = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) n.category else null

        val (state, caller) = classifyNotification(pkg, category, hasFsi, isOngoing, title, text, actionLabels) ?: return null
        val key = sbn.key ?: "$pkg:${sbn.id}"
        val source = CallSource.fromPackage(pkg)
        val ev = CallSynergyEvent(callId = key, state = state, caller = caller, source = source, packageName = pkg, timestampMs = nowMs)
        return recordAndEmit(ev, dedupMs = 15_000L)
    }

    fun onNotificationRemoved(sbn: StatusBarNotification, nowMs: Long = System.currentTimeMillis()): CallSynergyEvent? {
        val key = sbn.key ?: "${sbn.packageName}:${sbn.id}"
        val prev = activeCalls.remove(key) ?: return null
        val ended = prev.copy(state = "ended", timestampMs = nowMs)
        lastEmitSig.remove(key)
        onCallEvent?.invoke(ended)
        return ended
    }

    fun onTelephonyState(stateRaw: String, incomingNumber: String = "", nowMs: Long = System.currentTimeMillis()): CallSynergyEvent? {
        val key = "native:telephony"
        val normalized = stateRaw.uppercase()
        return when (normalized) {
            "RINGING" -> {
                val caller = incomingNumber.trim().ifBlank { "Unbekannt" }
                recordAndEmit(
                    CallSynergyEvent(key, "ringing", caller, CallSource.NATIVE, "android.telecom", nowMs),
                    dedupMs = 10_000L,
                )
            }
            "OFFHOOK" -> {
                val prev = activeCalls[key]
                val caller = prev?.caller ?: incomingNumber.trim().ifBlank { "Unbekannt" }
                recordAndEmit(
                    CallSynergyEvent(key, "active", caller, CallSource.NATIVE, "android.telecom", nowMs),
                    dedupMs = 10_000L,
                )
            }
            "IDLE" -> {
                val prev = activeCalls.remove(key) ?: return null
                lastEmitSig.remove(key)
                val ended = prev.copy(state = "ended", timestampMs = nowMs)
                onCallEvent?.invoke(ended)
                ended
            }
            else -> null
        }
    }

    private fun recordAndEmit(ev: CallSynergyEvent, dedupMs: Long): CallSynergyEvent? {
        val sig = "${ev.state}|${ev.caller}"
        val last = lastEmitSig[ev.callId]
        if (last != null && last.first == sig && (ev.timestampMs - last.second) < dedupMs) {
            return null
        }
        activeCalls[ev.callId] = ev
        lastEmitSig[ev.callId] = sig to ev.timestampMs
        onCallEvent?.invoke(ev)
        return ev
    }

    internal fun resetForTest() {
        activeCalls.clear()
        lastEmitSig.clear()
        onCallEvent = null
    }
}
