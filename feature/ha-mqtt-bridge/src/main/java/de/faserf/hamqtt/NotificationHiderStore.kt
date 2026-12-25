// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/** Persistence abstraction so NotificationHiderStore stays unit-testable on the JVM. */
interface NotificationHiderPrefs {
    fun getString(key: String, defaultValue: String): String
    fun putString(key: String, value: String)
}

/** SharedPreferences-backed implementation for Android runtime storage. */
class AndroidNotificationHiderPrefs(context: Context) : NotificationHiderPrefs {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    override fun getString(key: String, defaultValue: String): String =
        prefs.getString(key, defaultValue) ?: defaultValue

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    companion object {
        const val PREFS_NAME = "faserf_notification_hider_prefs"
    }
}

/** In-memory prefs implementation for unit tests and previews. */
class InMemoryNotificationHiderPrefs : NotificationHiderPrefs {
    private val data = LinkedHashMap<String, String>()

    @Synchronized
    override fun getString(key: String, defaultValue: String): String = data[key] ?: defaultValue

    @Synchronized
    override fun putString(key: String, value: String) {
        data[key] = value
    }
}

/**
 * Thread-safe store for permanent notification hide rules and the bounded suppression history.
 */
class NotificationHiderStore(
    private val prefs: NotificationHiderPrefs,
) {
    private val lock = Any()
    private val _rules = MutableStateFlow(readRulesInternal())
    val rules: StateFlow<List<NotificationHideRule>> = _rules.asStateFlow()

    private val _history = MutableStateFlow<List<BlockedNotificationEvent>>(emptyList())
    val history: StateFlow<List<BlockedNotificationEvent>> = _history.asStateFlow()

    fun loadRules(): List<NotificationHideRule> = synchronized(lock) {
        val loaded = readRulesInternal()
        _rules.value = loaded
        loaded
    }

    fun saveRules(list: List<NotificationHideRule>) {
        synchronized(lock) {
            val cleaned = list.distinctBy { it.id }
            prefs.putString(KEY_RULES_JSON, encodeRules(cleaned))
            _rules.value = cleaned
        }
    }

    fun upsertRule(rule: NotificationHideRule) {
        synchronized(lock) {
            val current = _rules.value.toMutableList()
            val idx = current.indexOfFirst { it.id == rule.id }
            if (idx >= 0) {
                current[idx] = rule
            } else {
                current.add(rule)
            }
            prefs.putString(KEY_RULES_JSON, encodeRules(current))
            _rules.value = current.toList()
        }
    }

    fun removeRule(ruleId: String) {
        synchronized(lock) {
            val updated = _rules.value.filterNot { it.id == ruleId }
            prefs.putString(KEY_RULES_JSON, encodeRules(updated))
            _rules.value = updated
        }
    }

    fun setRuleEnabled(ruleId: String, enabled: Boolean) {
        synchronized(lock) {
            val updated = _rules.value.map { rule ->
                if (rule.id == ruleId) rule.copy(enabled = enabled) else rule
            }
            prefs.putString(KEY_RULES_JSON, encodeRules(updated))
            _rules.value = updated
        }
    }

    fun recordBlocked(
        rule: NotificationHideRule,
        snap: NotificationMatchSnapshot,
        action: String,
        timestampMs: Long = System.currentTimeMillis(),
    ) {
        synchronized(lock) {
            val updatedRules = _rules.value.map { current ->
                if (current.id == rule.id) {
                    current.copy(
                        blockedCount = current.blockedCount + 1L,
                        lastBlockedAtMs = timestampMs,
                    )
                } else {
                    current
                }
            }
            prefs.putString(KEY_RULES_JSON, encodeRules(updatedRules))
            _rules.value = updatedRules

            val event = BlockedNotificationEvent(
                timestampMs = timestampMs,
                ruleId = rule.id,
                ruleLabel = rule.label,
                packageName = snap.packageName,
                title = snap.title.take(120),
                text = snap.text.ifBlank { snap.bigText }.take(180),
                action = action,
            )
            val nextHistory = (listOf(event) + _history.value).take(MAX_HISTORY_SIZE)
            _history.value = nextHistory
        }
    }

    fun clearHistory() {
        synchronized(lock) {
            _history.value = emptyList()
        }
    }

    fun rulesJson(): String = synchronized(lock) { encodeRules(_rules.value) }

    private fun readRulesInternal(): List<NotificationHideRule> {
        val raw = prefs.getString(KEY_RULES_JSON, "[]")
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    NotificationHideRule.fromJson(obj)?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeRules(list: List<NotificationHideRule>): String {
        val arr = JSONArray()
        for (rule in list) {
            arr.put(rule.toJson())
        }
        return arr.toString()
    }

    companion object {
        const val KEY_RULES_JSON = "rules_json"
        const val MAX_HISTORY_SIZE = 30

        @Volatile
        private var instance: NotificationHiderStore? = null

        fun get(context: Context): NotificationHiderStore =
            instance ?: synchronized(this) {
                instance ?: NotificationHiderStore(AndroidNotificationHiderPrefs(context)).also {
                    instance = it
                }
            }
    }
}
