// SPDX-License-Identifier: MIT
package app.flick.tv.phone.smartspace

import android.content.Context
import android.content.SharedPreferences
import app.flick.tv.phone.SmartSpaceProviderId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

data class SmartSpacePersonalizationState(
    val tapCounts: Map<SmartSpaceProviderId, Int> = emptyMap(),
    val snoozedUntilMs: Map<String, Long> = emptyMap(),
) {
    fun activeSnoozedIds(nowMs: Long = System.currentTimeMillis()): Set<String> =
        snoozedUntilMs.filterValues { it > nowMs }.keys

    fun tapBoosts(): Map<SmartSpaceProviderId, Int> =
        tapCounts.mapValues { (provider, _) ->
            SmartSpacePersonalizationStore.computeTapBoost(tapCounts, provider)
        }.filterValues { it > 0 }
}

/**
 * Local SharedPreferences-backed learning & snooze store for SmartSpace Pro (At a Glance).
 * Records provider tap affinity (capped gentle boost) and temporary per-card snoozes.
 */
class SmartSpacePersonalizationStore private constructor(
    private val prefs: SharedPreferences,
) {
    private val _state = MutableStateFlow(loadState())
    val state: StateFlow<SmartSpacePersonalizationState> = _state.asStateFlow()

    fun recordTap(providerId: SmartSpaceProviderId) {
        val current = _state.value
        val nextCount = ((current.tapCounts[providerId] ?: 0) + 1).coerceAtMost(MAX_RECORDED_TAPS)
        val updated = current.copy(tapCounts = current.tapCounts + (providerId to nextCount))
        _state.value = updated
        persist(updated)
    }

    fun snoozeCard(cardId: String, durationMs: Long = DEFAULT_SNOOZE_MS, nowMs: Long = System.currentTimeMillis()) {
        if (cardId.isBlank() || cardId == "anchor_date") return
        val current = pruneExpired(nowMs, _state.value)
        val updated = current.copy(snoozedUntilMs = current.snoozedUntilMs + (cardId to (nowMs + durationMs)))
        _state.value = updated
        persist(updated)
    }

    fun clearSnooze(cardId: String) {
        val current = _state.value
        if (cardId !in current.snoozedUntilMs) return
        val updated = current.copy(snoozedUntilMs = current.snoozedUntilMs - cardId)
        _state.value = updated
        persist(updated)
    }

    fun isSnoozed(cardId: String, nowMs: Long = System.currentTimeMillis()): Boolean =
        (_state.value.snoozedUntilMs[cardId] ?: 0L) > nowMs

    fun refreshPruned(nowMs: Long = System.currentTimeMillis()) {
        val pruned = pruneExpired(nowMs, _state.value)
        if (pruned != _state.value) {
            _state.value = pruned
            persist(pruned)
        }
    }

    private fun loadState(): SmartSpacePersonalizationState {
        val raw = prefs.getString(KEY_JSON, null) ?: return SmartSpacePersonalizationState()
        return runCatching {
            val obj = JSONObject(raw)
            val taps = mutableMapOf<SmartSpaceProviderId, Int>()
            obj.optJSONObject("taps")?.let { tapsObj ->
                tapsObj.keys().forEach { key ->
                    val id = SmartSpaceProviderId.entries.firstOrNull { it.name == key } ?: return@forEach
                    taps[id] = tapsObj.optInt(key, 0).coerceIn(0, MAX_RECORDED_TAPS)
                }
            }
            val now = System.currentTimeMillis()
            val snoozes = mutableMapOf<String, Long>()
            obj.optJSONObject("snoozes")?.let { snoozeObj ->
                snoozeObj.keys().forEach { cardId ->
                    val until = snoozeObj.optLong(cardId, 0L)
                    if (until > now) snoozes[cardId] = until
                }
            }
            SmartSpacePersonalizationState(tapCounts = taps, snoozedUntilMs = snoozes)
        }.getOrDefault(SmartSpacePersonalizationState())
    }

    private fun persist(state: SmartSpacePersonalizationState) {
        val tapsObj = JSONObject().apply {
            state.tapCounts.forEach { (k, v) -> put(k.name, v) }
        }
        val snoozesObj = JSONObject().apply {
            state.snoozedUntilMs.forEach { (k, v) -> put(k, v) }
        }
        val root = JSONObject()
            .put("taps", tapsObj)
            .put("snoozes", snoozesObj)
        prefs.edit().putString(KEY_JSON, root.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "smartspace_personalization"
        private const val KEY_JSON = "state_json"
        private const val MAX_RECORDED_TAPS = 200
        const val DEFAULT_SNOOZE_MS = 2L * 60L * 60L * 1000L
        const val MAX_TAP_BOOST = 12

        @Volatile
        private var instance: SmartSpacePersonalizationStore? = null

        fun get(context: Context): SmartSpacePersonalizationStore =
            instance ?: synchronized(this) {
                instance ?: SmartSpacePersonalizationStore(
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
                ).also { instance = it }
            }

        /** Pure JVM-testable logarithmic/tiered boost curve (0..12) from recorded taps. */
        fun computeTapBoost(tapCounts: Map<SmartSpaceProviderId, Int>, provider: SmartSpaceProviderId): Int {
            val count = (tapCounts[provider] ?: 0).coerceAtLeast(0)
            return when {
                count <= 0 -> 0
                count <= 2 -> count
                count <= 5 -> 3 + (count - 2)
                count <= 12 -> 6 + ((count - 5) / 2)
                else -> MAX_TAP_BOOST.coerceAtMost(9 + ((count - 12) / 5))
            }
        }

        fun pruneExpired(nowMs: Long, state: SmartSpacePersonalizationState): SmartSpacePersonalizationState =
            state.copy(snoozedUntilMs = state.snoozedUntilMs.filterValues { it > nowMs })
    }
}
