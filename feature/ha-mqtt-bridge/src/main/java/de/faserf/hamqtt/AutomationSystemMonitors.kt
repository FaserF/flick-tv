// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import de.faserf.automation.TriggerSpec
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.Request
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/**
 * Lightweight event-driven helpers for day-of-week matching, Android Bedtime/Sleep mode detection,
 * and on-demand Home Assistant numeric threshold polling (e.g. data-volume remaining sensor).
 */
object AutomationSystemMonitors {
    private val httpClient = FaserfHttpPool.client(connectTimeoutMs = 4_000, readTimeoutMs = 8_000)

    @Volatile private var lastBedtimeState: Boolean? = null
    @Volatile private var lastHaPollMs: Long = 0L
    private const val MIN_HA_CHECK_INTERVAL_MS = 3 * 60_000L

    fun currentDayOfWeekToken(calendarDay: Int = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)): String = when (calendarDay) {
        Calendar.SUNDAY -> "SUN"
        Calendar.MONDAY -> "MON"
        Calendar.TUESDAY -> "TUE"
        Calendar.WEDNESDAY -> "WED"
        Calendar.THURSDAY -> "THU"
        Calendar.FRIDAY -> "FRI"
        Calendar.SATURDAY -> "SAT"
        else -> "MON"
    }

    fun cronExpressionMatchesDay(expr: String, dayToken: String): Boolean {
        val daysPart = expr.substringAfter("|", "").trim()
        if (daysPart.isEmpty()) return true
        return daysPart.split(",").any { it.trim().equals(dayToken, ignoreCase = true) }
    }

    fun onNotificationEvent(pkg: String, title: String, posted: Boolean) {
        val p = pkg.lowercase(Locale.ROOT)
        if (!p.contains("wellbeing") && !p.contains("digitalwellbeing") && !p.contains("modes")) return
        val t = title.lowercase(Locale.ROOT)
        if (!t.contains("bedtime") && !t.contains("schlafenszeit") && !t.contains("sleep")) return
        if (lastBedtimeState == posted) return
        lastBedtimeState = posted
        AutomationRuntimeBridge.dispatchBedtimeMode(posted)
    }

    fun extractNumericState(rawState: String): Double? {
        val cleaned = rawState.trim().replace(",", ".")
        return Regex("-?\\d+(?:\\.\\d+)?").find(cleaned)?.value?.toDoubleOrNull()
    }

    fun checkWatchedHaNumericRules(
        context: Context,
        cfg: FaserfRuntimeConfig?,
        scope: CoroutineScope,
        force: Boolean = false,
    ) {
        if (cfg == null || cfg.haUrl.isBlank() || cfg.haToken.isBlank()) return
        val now = System.currentTimeMillis()
        if (!force && now - lastHaPollMs < MIN_HA_CHECK_INTERVAL_MS) return
        val rules = AutomationRuntimeBridge.engine?.rules?.value.orEmpty()
        val entities = rules
            .filter { it.enabled }
            .flatMap { it.triggers }
            .filterIsInstance<TriggerSpec.HaNumericThreshold>()
            .map { it.entityId.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (entities.isEmpty()) return
        lastHaPollMs = now
        val base = cfg.haUrl.trimEnd('/')
        scope.launch(Dispatchers.IO) {
            entities.forEach { entityId ->
                runCatching {
                    val req = Request.Builder()
                        .url("$base/api/states/$entityId")
                        .addHeader("Authorization", "Bearer ${cfg.haToken}")
                        .get()
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use
                        val stateStr = JSONObject(resp.body?.string().orEmpty()).optString("state")
                        val num = extractNumericState(stateStr) ?: return@use
                        AutomationRuntimeBridge.dispatchHaNumericState(entityId, num)
                    }
                }
            }
        }
    }
}
