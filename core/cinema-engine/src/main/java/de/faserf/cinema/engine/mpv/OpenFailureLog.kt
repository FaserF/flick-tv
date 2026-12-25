// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.engine.mpv

/**
 * Structured record of a single playback open or native engine initialization failure.
 * URIs and error messages are always scrubbed through [MpvRedactor].
 */
data class OpenFailureEntry(
    val timestampMs: Long,
    val urlRedacted: String,
    val reason: String,
    val errorCode: Int? = null,
    val vo: String = "",
    val hwdec: String = "",
    val codec: String = "",
) {
    fun formatLine(): String {
        val parts = buildList {
            add("ts=$timestampMs")
            errorCode?.let { add("code=$it") }
            if (vo.isNotBlank()) add("vo=$vo")
            if (hwdec.isNotBlank()) add("hwdec=$hwdec")
            if (codec.isNotBlank()) add("codec=$codec")
            if (urlRedacted.isNotBlank()) add("uri=$urlRedacted")
            add("reason=$reason")
        }
        return parts.joinToString(" | ")
    }
}

/**
 * Thread-safe bounded ring-buffer capturing recent playback open and init failures
 * for Diagnostics UI display and Bug Report export.
 */
class OpenFailureLog(private val maxEntries: Int = DEFAULT_MAX_ENTRIES) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive, was $maxEntries" }
    }

    private val entries = ArrayDeque<OpenFailureEntry>(maxEntries)

    @Synchronized
    fun record(
        url: String,
        reason: String,
        vo: String = "",
        hwdec: String = "",
        nowMs: Long = System.currentTimeMillis(),
        errorCode: Int? = null,
        codec: String = "",
    ) {
        if (entries.size >= maxEntries) {
            entries.removeFirst()
        }
        entries.addLast(
            OpenFailureEntry(
                timestampMs = nowMs,
                urlRedacted = MpvRedactor.redact(url),
                reason = MpvRedactor.redact(reason),
                errorCode = errorCode,
                vo = vo.trim(),
                hwdec = hwdec.trim(),
                codec = codec.trim(),
            ),
        )
    }

    /** Returns recorded failures ordered newest-first. */
    @Synchronized
    fun snapshot(): List<OpenFailureEntry> = entries.toList().asReversed()

    @Synchronized
    fun size(): Int = entries.size

    /** Exports redacted single-line diagnostic entries (newest-first). */
    @Synchronized
    fun exportLines(): List<String> = snapshot().map(OpenFailureEntry::formatLine)

    /** Formats a human-readable diagnostics / bug-report summary block. */
    @Synchronized
    fun formatReport(): String {
        val lines = exportLines()
        if (lines.isEmpty()) return "OpenFailureLog: (none)"
        return buildString {
            append("OpenFailureLog (").append(lines.size).append(" recent):")
            for (line in lines) {
                append('\n').append(" - ").append(line)
            }
        }
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = 25
    }
}
