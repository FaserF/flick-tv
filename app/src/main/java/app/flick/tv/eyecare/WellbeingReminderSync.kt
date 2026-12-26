// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.eyecare

import de.faserf.notify.EscalationSpec
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.escalation.EscalationEngine
import de.faserf.notify.wellbeing.PresenceSuppression
import de.faserf.notify.wellbeing.WellbeingKind
import de.faserf.notify.wellbeing.WellbeingReminderEngine
import de.faserf.notify.wellbeing.WellbeingReminderState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Integrates `de.faserf.notify.wellbeing.WellbeingReminderEngine` for Stand-Up/Posture,
 * 20-20-20 Eye Care, and Hydration/Stretch with optional persistence and `/api/v1/wellbeing/` sync.
 */
class WellbeingReminderSync(
    private val baseUrlProvider: () -> String,
    private val authTokenProvider: () -> String,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build(),
    private val persistJson: ((String) -> Unit)? = null,
    private val loadJson: (() -> String?)? = null,
    private val isTv: Boolean = false,
) {
    private var lastInteractiveMs: Long = 0L

    private val states = if (isTv) {
        linkedMapOf(
            // TV sits across the room: disable 20-20-20 micro-nag and use 2h movie-friendly breaks.
            WellbeingKind.STAND_UP to WellbeingReminderState(WellbeingKind.STAND_UP, enabled = true, intervalMinutes = 120),
            WellbeingKind.EYE_CARE_20_20_20 to WellbeingReminderState(WellbeingKind.EYE_CARE_20_20_20, enabled = false, intervalMinutes = 90),
            WellbeingKind.HYDRATION_STRETCH to WellbeingReminderState(WellbeingKind.HYDRATION_STRETCH, enabled = true, intervalMinutes = 120),
        )
    } else {
        linkedMapOf(
            // Phone is close-up: gentle 60m stand-up, 45m eye-care, 90m hydration (never nagging at 20m).
            WellbeingKind.STAND_UP to WellbeingReminderState(WellbeingKind.STAND_UP, enabled = true, intervalMinutes = 60),
            WellbeingKind.EYE_CARE_20_20_20 to WellbeingReminderState(WellbeingKind.EYE_CARE_20_20_20, enabled = true, intervalMinutes = 45),
            WellbeingKind.HYDRATION_STRETCH to WellbeingReminderState(WellbeingKind.HYDRATION_STRETCH, enabled = true, intervalMinutes = 90),
        )
    }

    init {
        loadPersistedState()
    }

    fun resetActiveSession(nowMs: Long = System.currentTimeMillis()) {
        synchronized(states) {
            for ((kind, current) in states.toMap()) {
                states[kind] = current.copy(elapsedMinutes = 0, lastPromptMs = 0L)
            }
            lastInteractiveMs = nowMs
        }
        persistState()
    }

    fun markInteractive(nowMs: Long) {
        synchronized(states) {
            lastInteractiveMs = nowMs
        }
    }

    fun evaluateTick(
        deltaMinutes: Int,
        nowMs: Long,
        suppression: PresenceSuppression,
        isGerman: Boolean,
        canTrigger: () -> Boolean = { true },
    ): List<NotificationEnvelope> {
        val triggered = mutableListOf<NotificationEnvelope>()
        var changed = false
        var slotUsed = false
        synchronized(states) {
            lastInteractiveMs = nowMs
            for ((kind, current) in states.toMap()) {
                val res = WellbeingReminderEngine.evaluateTick(current, deltaMinutes, nowMs, suppression, isGerman)
                val env = res.triggeredEnvelope
                if (env != null && (slotUsed || !canTrigger())) {
                    // Preserve elapsed progression without advancing lastPromptMs or escalating an unshown reminder.
                    val deferred = current.copy(elapsedMinutes = res.state.elapsedMinutes)
                    if (deferred != current) {
                        states[kind] = deferred
                        changed = true
                    }
                } else {
                    if (res.state != current) {
                        states[kind] = res.state
                        changed = true
                    }
                    if (env != null) {
                        slotUsed = true
                        triggered.add(env)
                    }
                }
            }
        }
        if (changed) persistState()
        return triggered
    }

    fun acknowledge(
        kind: WellbeingKind,
        minCooldownMinutes: Int = 0,
        nowMs: Long = System.currentTimeMillis(),
    ): WellbeingReminderState? {
        val next = synchronized(states) {
            val cur = states[kind] ?: return null
            val updated = WellbeingReminderEngine.acknowledgeBreak(cur, nowMs, minCooldownMinutes = minCooldownMinutes)
            states[kind] = updated
            updated
        }
        persistState()
        return next
    }

    fun snooze(
        kind: WellbeingKind,
        snoozeMinutes: Int = 5,
        nowMs: Long = System.currentTimeMillis(),
    ): WellbeingReminderState? {
        val next = synchronized(states) {
            val cur = states[kind] ?: return null
            val updated = WellbeingReminderEngine.snoozeReminder(cur, nowMs, snoozeMinutes)
            states[kind] = updated
            updated
        }
        persistState()
        return next
    }

    fun snapshotJson(): JSONObject = synchronized(states) {
        val arr = JSONArray()
        for (st in states.values) {
            arr.put(
                JSONObject()
                    .put("kind", st.kind.wireName)
                    .put("enabled", st.enabled)
                    .put("interval_min", st.intervalMinutes)
                    .put("elapsed_min", st.elapsedMinutes)
                    .put("last_break_ms", st.lastBreakMs)
                    .put("snooze_until_ms", st.snoozeUntilMs)
                    .put("last_prompt_ms", st.lastPromptMs)
                    .put("consecutive_done_count", st.consecutiveDoneCount)
                    .put("cooldown_until_ms", st.cooldownUntilMs)
                    .put("escalation", st.escalation.toJson()),
            )
        }
        JSONObject()
            .put("last_interactive_ms", lastInteractiveMs)
            .put("reminders", arr)
    }

    private fun persistState() {
        val writer = persistJson ?: return
        runCatching { writer(snapshotJson().toString()) }
    }

    private fun loadPersistedState() {
        val raw = loadJson?.invoke()?.takeIf(String::isNotBlank) ?: return
        runCatching {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("reminders") ?: return
            val persistedLastMs = root.optLong("last_interactive_ms", 0L).coerceAtLeast(0L)
            val nowMs = System.currentTimeMillis()
            val standbyElapsed = persistedLastMs > 0L && (nowMs - persistedLastMs) >= IDLE_RESET_MS
            synchronized(states) {
                lastInteractiveMs = if (standbyElapsed) 0L else persistedLastMs
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val kind = WellbeingKind.fromWire(obj.optString("kind")) ?: continue
                    val base = states[kind] ?: continue
                    val escObj = obj.optJSONObject("escalation")
                    val esc = if (escObj != null) EscalationSpec.fromJson(escObj) else EscalationEngine.initial(kind.defaultPreset)
                    val savedInterval = obj.optInt("interval_min", base.intervalMinutes).coerceAtLeast(1)
                    val migratedInterval = if (isTv) {
                        when (kind) {
                            WellbeingKind.EYE_CARE_20_20_20 -> if (savedInterval <= 30) 90 else savedInterval
                            WellbeingKind.STAND_UP, WellbeingKind.HYDRATION_STRETCH -> maxOf(120, savedInterval)
                            else -> savedInterval
                        }
                    } else {
                        when (kind) {
                            WellbeingKind.EYE_CARE_20_20_20 -> maxOf(45, savedInterval)
                            WellbeingKind.STAND_UP -> maxOf(60, savedInterval)
                            else -> savedInterval
                        }
                    }
                    val migratedEnabled = if (isTv && kind == WellbeingKind.EYE_CARE_20_20_20 && savedInterval <= 30) {
                        false
                    } else {
                        obj.optBoolean("enabled", base.enabled)
                    }
                    states[kind] = base.copy(
                        enabled = migratedEnabled,
                        intervalMinutes = migratedInterval,
                        elapsedMinutes = if (standbyElapsed) 0 else obj.optInt("elapsed_min", 0).coerceAtLeast(0),
                        lastBreakMs = obj.optLong("last_break_ms", 0L).coerceAtLeast(0L),
                        snoozeUntilMs = obj.optLong("snooze_until_ms", 0L).coerceAtLeast(0L),
                        lastPromptMs = if (standbyElapsed) 0L else obj.optLong("last_prompt_ms", 0L).coerceAtLeast(0L),
                        consecutiveDoneCount = obj.optInt("consecutive_done_count", 0).coerceAtLeast(0),
                        cooldownUntilMs = obj.optLong("cooldown_until_ms", 0L).coerceAtLeast(0L),
                        escalation = esc,
                    )
                }
            }
        }
    }

    suspend fun fetchRemoteState(): JSONObject? = requestJson("GET", "/api/v1/wellbeing/state")

    suspend fun pushAcknowledge(kind: WellbeingKind, deviceId: String): JSONObject? =
        requestJson(
            "POST",
            "/api/v1/wellbeing/ack",
            JSONObject().put("kind", kind.wireName).put("device_id", deviceId),
        )

    suspend fun pushSnooze(kind: WellbeingKind, deviceId: String, minutes: Int = 5): JSONObject? =
        requestJson(
            "POST",
            "/api/v1/wellbeing/snooze",
            JSONObject().put("kind", kind.wireName).put("device_id", deviceId).put("minutes", minutes),
        )

    private suspend fun requestJson(method: String, path: String, body: JSONObject? = null): JSONObject? =
        withContext(Dispatchers.IO) {
            val base = baseUrlProvider().trim().trimEnd('/')
            if (base.isEmpty()) return@withContext null
            val reqBuilder = Request.Builder().url("$base$path")
            val token = authTokenProvider().trim()
            if (token.isNotEmpty()) reqBuilder.header("Authorization", "Bearer $token")
            if (method == "POST") {
                reqBuilder.post((body ?: JSONObject()).toString().toRequestBody(JSON_MEDIA_TYPE))
            } else {
                reqBuilder.get()
            }
            runCatching {
                http.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) null
                    else resp.body?.string()?.takeIf(String::isNotBlank)?.let(::JSONObject)
                }
            }.getOrNull()
        }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        const val IDLE_RESET_MS = 8L * 60_000L
    }
}
