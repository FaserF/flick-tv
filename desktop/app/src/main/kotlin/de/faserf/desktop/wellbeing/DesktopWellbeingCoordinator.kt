// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.wellbeing

import de.faserf.desktop.windows.LauncherWindowsSupport
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.wellbeing.PresenceSuppression
import de.faserf.notify.wellbeing.WellbeingKind
import de.faserf.notify.wellbeing.WellbeingReminderEngine
import de.faserf.notify.wellbeing.WellbeingReminderState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Idle-aware Desktop Wellbeing Coordinator managing Stand-Up/Posture & 20-20-20 Eye Care
 * via `de.faserf.notify.wellbeing.WellbeingReminderEngine`, synced with `/api/v1/wellbeing/...`.
 */
class DesktopWellbeingCoordinator(
    private val hubUrlProvider: () -> String = { "" },
    private val hubTokenProvider: () -> String = { "" },
    private val isUserIdleProvider: () -> Boolean = { false },
    private val deviceId: String = "windows-desktop",
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build(),
    private val onEscalationOverlay: (NotificationEnvelope) -> Unit = {},
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tickJob: Job? = null

    private val states = linkedMapOf(
        WellbeingKind.STAND_UP to WellbeingReminderState(WellbeingKind.STAND_UP),
        WellbeingKind.EYE_CARE_20_20_20 to WellbeingReminderState(WellbeingKind.EYE_CARE_20_20_20),
    )

    private val _activePrompt = MutableStateFlow<NotificationEnvelope?>(null)
    val activePrompt: StateFlow<NotificationEnvelope?> = _activePrompt.asStateFlow()

    fun start(tickMinutes: Int = 1) {
        if (tickJob?.isActive == true) return
        tickJob = scope.launch {
            while (isActive) {
                delay(tickMinutes.coerceAtLeast(1) * 60_000L)
                evaluateTick(deltaMinutes = tickMinutes)
            }
        }
    }

    fun stop() {
        tickJob?.cancel()
        tickJob = null
    }

    fun evaluateTick(
        deltaMinutes: Int = 1,
        nowMs: Long = System.currentTimeMillis(),
        cinemaPlaying: Boolean = false,
        inCall: Boolean = false,
    ): List<NotificationEnvelope> {
        val idle = isUserIdleProvider()
        val suppression = PresenceSuppression(cinema = cinemaPlaying, inCall = inCall, away = idle)
        val isGerman = Locale.getDefault().language.equals("de", ignoreCase = true)
        val fired = mutableListOf<NotificationEnvelope>()
        synchronized(states) {
            for ((kind, current) in states.toMap()) {
                val res = WellbeingReminderEngine.evaluateTick(current, deltaMinutes, nowMs, suppression, isGerman)
                states[kind] = res.state
                res.triggeredEnvelope?.let { env ->
                    fired.add(env)
                    dispatchReminder(env)
                }
            }
        }
        return fired
    }

    fun acknowledge(kind: WellbeingKind, nowMs: Long = System.currentTimeMillis()) {
        synchronized(states) {
            states[kind]?.let { states[kind] = WellbeingReminderEngine.acknowledgeBreak(it, nowMs) }
        }
        if (_activePrompt.value?.id == "wellbeing_${kind.wireName}") _activePrompt.value = null
        scope.launch {
            postJson("/api/v1/wellbeing/ack", JSONObject().put("kind", kind.wireName).put("device_id", deviceId))
        }
    }

    fun snooze(kind: WellbeingKind, minutes: Int = 5, nowMs: Long = System.currentTimeMillis()) {
        synchronized(states) {
            states[kind]?.let { states[kind] = WellbeingReminderEngine.snoozeReminder(it, nowMs, minutes) }
        }
        if (_activePrompt.value?.id == "wellbeing_${kind.wireName}") _activePrompt.value = null
        scope.launch {
            postJson(
                "/api/v1/wellbeing/snooze",
                JSONObject().put("kind", kind.wireName).put("device_id", deviceId).put("minutes", minutes),
            )
        }
    }

    private fun dispatchReminder(env: NotificationEnvelope) {
        if (env.escalation?.requireAck == true || (env.escalation?.holdToDismissMs ?: 0L) > 0L) {
            _activePrompt.value = env
            onEscalationOverlay(env)
        }
        LauncherWindowsSupport.showNotificationEnvelope(env)
    }

    private fun postJson(path: String, body: JSONObject): JSONObject? {
        val base = hubUrlProvider().trim().trimEnd('/')
        if (base.isEmpty()) return null
        val builder = Request.Builder()
            .url("$base$path")
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
        val token = hubTokenProvider().trim()
        if (token.isNotEmpty()) builder.header("Authorization", "Bearer $token")
        return runCatching {
            http.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) null
                else resp.body?.string()?.takeIf(String::isNotBlank)?.let(::JSONObject)
            }
        }.getOrNull()
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
