// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import org.json.JSONObject
import java.util.Locale

data class ResolvedTvInputDisplay(
    val primaryLabel: String,
    val portSubLabel: String?,
)

/**
 * Pure JVM-testable resolver for optional custom HDMI / TV input labels.
 *
 * Keys are normalized (`"HDMI 1"`, `"HDMI1"`, `"hdmi_1"` -> `"hdmi1"`) and exact `inputId`
 * entries always take precedence over port aliases.
 */
object TvInputCustomNameResolver {
    fun normalizeKey(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).replace(Regex("""[\s_-]+"""), "")

    fun parse(json: String?): Map<String, String> {
        val raw = json?.trim().orEmpty()
        if (raw.isEmpty() || raw == "{}") return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k).trim()
                    if (k.isNotBlank() && v.isNotBlank()) {
                        put(k.trim(), v)
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    fun serialize(map: Map<String, String>): String {
        val obj = JSONObject()
        map.entries
            .filter { it.key.isNotBlank() && it.value.isNotBlank() }
            .sortedBy { it.key.lowercase(Locale.ROOT) }
            .forEach { (k, v) -> obj.put(k.trim(), v.trim()) }
        return obj.toString()
    }

    /** Returns updated JSON after setting or clearing [customName] for [key]. */
    fun withRename(json: String?, key: String, customName: String): String {
        val normKey = normalizeKey(key)
        val current = parse(json).toMutableMap()
        current.keys.removeAll { existing -> existing == key.trim() || normalizeKey(existing) == normKey }
        val cleanName = customName.trim()
        if (cleanName.isNotEmpty() && normKey.isNotEmpty()) {
            current[normKey] = cleanName
        }
        return serialize(current)
    }

    fun resolve(
        inputId: String,
        rawLabel: String,
        enabled: Boolean,
        json: String?,
    ): ResolvedTvInputDisplay {
        val fallback = rawLabel.trim().ifBlank { "Input" }
        if (!enabled) return ResolvedTvInputDisplay(primaryLabel = fallback, portSubLabel = null)
        val map = parse(json)
        if (map.isEmpty()) return ResolvedTvInputDisplay(primaryLabel = fallback, portSubLabel = null)

        val normId = normalizeKey(inputId)
        val normLabel = normalizeKey(fallback)
        val custom = map[inputId.trim()]
            ?: map[fallback]
            ?: map.entries.firstOrNull { normalizeKey(it.key) == normId && normId.isNotEmpty() }?.value
            ?: map.entries.firstOrNull { normalizeKey(it.key) == normLabel && normLabel.isNotEmpty() }?.value

        if (custom.isNullOrBlank() || custom.equals(fallback, ignoreCase = true)) {
            return ResolvedTvInputDisplay(primaryLabel = fallback, portSubLabel = null)
        }
        return ResolvedTvInputDisplay(primaryLabel = custom, portSubLabel = fallback)
    }
}
