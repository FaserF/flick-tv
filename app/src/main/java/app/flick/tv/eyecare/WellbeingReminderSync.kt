// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.eyecare

import de.faserf.notify.NotificationEnvelope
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
 * 20-20-20 Eye Care, and Hydration/Stretch with `/api/v1/wellbeing/*` hub sync helpers.
 */
class WellbeingReminderSync(
    private val baseUrlProvider: () -> String,
    private val authTokenProvider: () -> String,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build(),
) {
    private val states = linkedMapOf(
        WellbeingKind.STAND_UP to WellbeingReminderState(WellbeingKind.STAND_UP),
        WellbeingKind.EYE_CARE_20_20_20 to WellbeingReminderState(WellbeingKind.EYE_CARE_20_20_20),
        WellbeingKind.HYDRATION_STRETCH to WellbeingReminderState(WellbeingKind.HYDRATION_STRETCH),
    )

    fun evaluateTick(
        deltaMinutes: Int,
        nowMs: Long,
        suppression: PresenceSuppression,
        isGerman: Boolean,
    ): List<NotificationEnvelope> {
        val triggered = mutableListOf<NotificationEnvelope>()
        synchronized(states) {
            for ((kind, current) in states.toMap()) {
                val res = WellbeingReminderEngine.evaluateTick(current, deltaMinutes, nowMs, suppression, isGerman)
                states[kind] = res.state
                res.triggeredEnvelope?.let(triggered::add)
            }
        }
        return triggered
    }

    fun acknowledge(kind: WellbeingKind, nowMs: Long = System.currentTimeMillis()): WellbeingReminderState? =
        synchronized(states) {
            val cur = states[kind] ?: return null
            val next = WellbeingReminderEngine.acknowledgeBreak(cur, nowMs)
            states[kind] = next
            next
        }

    fun snooze(kind: WellbeingKind, snoozeMinutes: Int = 5, nowMs: Long = System.currentTimeMillis()): WellbeingReminderState? =
        synchronized(states) {
            val cur = states[kind] ?: return null
            val next = WellbeingReminderEngine.snoozeReminder(cur, nowMs, snoozeMinutes)
            states[kind] = next
            next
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
                    .put("escalation", st.escalation.toJson()),
            )
        }
        JSONObject().put("reminders", arr)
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
    }
}
