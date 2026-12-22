package de.faserf.common

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.ArrayDeque

/**
 * Unified redacted logger implementing `repo-template` v8 `shared/logging/log-spec.json`.
 * Maintains a 250-entry ring buffer and redacts tokens, passwords, and API keys automatically.
 */
object FaserfLogger {
    enum class Level(val rank: Int, val label: String) {
        DEBUG(10, "debug"),
        INFO(20, "info"),
        WARNING(30, "warning"),
        ERROR(40, "error"),
        CRITICAL(50, "critical"),
        SILENT(100, "silent"),
    }

    private const val MAX_RING_ENTRIES = 250
    private const val MAX_MESSAGE_CHARS = 4000
    private val ring = ArrayDeque<JSONObject>(MAX_RING_ENTRIES)
    @Volatile
    var minLevel: Level = Level.INFO

    private val secretPatterns = listOf(
        Regex("""(?i)(password|passwd|token|api[_-]?key|secret|authorization)\s*[:=]\s*["']?([^\s"',}]+)["']?"""),
        Regex("""Bearer\s+[A-Za-z0-9\-._~+/]+=*"""),
    )

    fun redact(raw: String): String {
        var clean = raw.take(MAX_MESSAGE_CHARS)
        secretPatterns.forEach { regex ->
            clean = regex.replace(clean) { mr ->
                if (mr.groupValues.size >= 3) "${mr.groupValues[1]}=[REDACTED]" else "[REDACTED]"
            }
        }
        return clean
    }

    fun log(level: Level, source: String, message: String, error: Throwable? = null, component: String = "launcher") {
        if (level.rank < minLevel.rank || minLevel == Level.SILENT) return
        val safeMsg = redact(message)
        val record = JSONObject().apply {
            put("ts", Instant.now().toString())
            put("level", level.label)
            put("origin", "backend")
            put("source", source)
            put("component", component)
            put("message", safeMsg)
            if (error != null) {
                put("error_type", error::class.java.simpleName)
            }
        }
        synchronized(ring) {
            if (ring.size >= MAX_RING_ENTRIES) ring.removeFirst()
            ring.addLast(record)
        }
        val tag = "Faserf[$source]"
        runCatching {
            when (level) {
                Level.DEBUG -> Log.d(tag, safeMsg)
                Level.INFO -> Log.i(tag, safeMsg)
                Level.WARNING -> Log.w(tag, safeMsg)
                Level.ERROR, Level.CRITICAL -> Log.e(tag, safeMsg, error)
                Level.SILENT -> Unit
            }
        }
    }

    fun d(source: String, message: String) = log(Level.DEBUG, source, message)
    fun i(source: String, message: String) = log(Level.INFO, source, message)
    fun w(source: String, message: String, error: Throwable? = null) = log(Level.WARNING, source, message, error)
    fun e(source: String, message: String, error: Throwable? = null) = log(Level.ERROR, source, message, error)

    fun snapshotJson(limit: Int = 50, minLevelFilter: Level? = null): String {
        val arr = JSONArray()
        synchronized(ring) {
            ring.toList()
                .filter { minLevelFilter == null || levelRank(it.optString("level")) >= minLevelFilter.rank }
                .takeLast(limit.coerceIn(1, MAX_RING_ENTRIES))
                .forEach { arr.put(it) }
        }
        return arr.toString()
    }

    fun countsJson(): JSONObject {
        val counts = linkedMapOf("debug" to 0, "info" to 0, "warning" to 0, "error" to 0, "critical" to 0)
        synchronized(ring) {
            ring.forEach { rec ->
                val lvl = rec.optString("level", "info")
                counts[lvl] = (counts[lvl] ?: 0) + 1
            }
        }
        return JSONObject().apply {
            counts.forEach { (k, v) -> put(k, v) }
            put("total", counts.values.sum())
        }
    }

    fun clear() {
        synchronized(ring) { ring.clear() }
    }

    private fun levelRank(label: String): Int =
        Level.entries.firstOrNull { it.label.equals(label, ignoreCase = true) }?.rank ?: Level.INFO.rank
}
