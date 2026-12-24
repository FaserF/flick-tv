// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.control

import org.json.JSONArray
import org.json.JSONObject
import java.util.ArrayDeque

/** Thread-safe in-memory ring buffer capturing recent desktop log lines for `control.logs`. */
object DesktopLogBuffer {
    private const val MAX_ENTRIES = 500

    data class Entry(
        val timestampMs: Long,
        val level: String,
        val tag: String,
        val message: String,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("timestampMs", timestampMs)
            .put("level", level)
            .put("tag", tag)
            .put("message", message)
    }

    private val entries = ArrayDeque<Entry>(MAX_ENTRIES)

    @Synchronized
    fun record(level: String, tag: String, message: String) {
        if (entries.size >= MAX_ENTRIES) {
            entries.removeFirst()
        }
        entries.addLast(Entry(System.currentTimeMillis(), level, tag, message))
    }

    @Synchronized
    fun tail(limit: Int = 100, levelFilter: String? = null): JSONArray {
        val wanted = levelFilter?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        val filtered = entries.filter { entry ->
            if (wanted == null) true else entry.level.equals(wanted, ignoreCase = true)
        }
        val slice = if (filtered.size > limit) filtered.subList(filtered.size - limit, filtered.size) else filtered
        return JSONArray().apply {
            for (e in slice) put(e.toJson())
        }
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }
}
