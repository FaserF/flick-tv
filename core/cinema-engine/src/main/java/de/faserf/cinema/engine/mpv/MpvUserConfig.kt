package de.faserf.cinema.engine.mpv

/**
 * Parsed user `mpv.conf` entries applied after engine defaults.
 * Preserves last-write-wins precedence and skips app-owned settings with warnings.
 */
class MpvUserConfig private constructor(
    val entries: Map<String, String>,
    val skipped: List<SkippedEntry>,
    val warnings: List<String>,
) {
    data class SkippedEntry(val lineNumber: Int, val key: String, val reason: String)

    operator fun get(key: String): String? = entries[key]
    operator fun contains(key: String): Boolean = key in entries
    val isEmpty: Boolean get() = entries.isEmpty()

    /** Merges engine decoder options (`vd-lavc-o`) with any user-supplied entries; user wins. */
    fun decoderOptions(engineOptions: Map<String, String>): String {
        val merged = linkedMapOf<String, String>()
        merged.putAll(engineOptions)
        val userRaw = entries[DECODER_OPTIONS].orEmpty()
        if (userRaw.isNotBlank()) {
            for (pair in userRaw.split(',')) {
                val trimmed = pair.trim()
                if (trimmed.isEmpty()) continue
                val key = trimmed.substringBefore('=').trim()
                val value = trimmed.substringAfter('=', "yes").trim()
                if (key.isNotEmpty()) merged[key] = value
            }
        }
        return merged.entries.joinToString(",") { "${it.key}=${it.value}" }
    }

    /** Returns `true` when the user config explicitly owns [propertyName]. */
    fun overrides(propertyName: String): Boolean = propertyName in entries

    /** Returns shader paths configured via `glsl-shaders` or `glsl-shader` lines. */
    fun shaderPaths(): List<String> {
        val raw = entries["glsl-shaders"] ?: entries["glsl-shader"] ?: return emptyList()
        return raw.split(':', ';').map(String::trim).filter(String::isNotEmpty)
    }

    companion object {
        const val DECODER_OPTIONS: String = "vd-lavc-o"
        private const val TAG = "MpvUserConfig"
        private val KEY_PATTERN = Regex("""^[A-Za-z0-9][A-Za-z0-9_-]*$""")

        val EMPTY: MpvUserConfig = MpvUserConfig(emptyMap(), emptyList(), emptyList())

        fun of(
            text: String?,
            appOwnedReasons: Map<String, String> = emptyMap(),
            log: EngineLog = EngineLog(),
        ): MpvUserConfig {
            if (text.isNullOrBlank()) return EMPTY
            val parsed = linkedMapOf<String, String>()
            val skipped = mutableListOf<SkippedEntry>()
            val warnings = mutableListOf<String>()

            text.lineSequence().forEachIndexed { index, rawLine ->
                val lineNumber = index + 1
                val stripped = stripComment(rawLine).trim()
                if (stripped.isEmpty() || stripped.startsWith("[")) return@forEachIndexed

                val eq = stripped.indexOf('=')
                val rawKey = if (eq >= 0) stripped.substring(0, eq).trim() else stripped
                val key = rawKey.removePrefix("--").lowercase()
                val value = if (eq >= 0) unquote(stripped.substring(eq + 1).trim()) else "yes"

                if (!KEY_PATTERN.matches(key)) {
                    val reason = "invalid option name '$rawKey'"
                    skipped += SkippedEntry(lineNumber, rawKey, reason)
                    warnings += "mpv.conf:$lineNumber skipped: $reason"
                    log.w(TAG, "Skipping mpv.conf line $lineNumber: $reason")
                    return@forEachIndexed
                }

                val appReason = appOwnedReasons[key]
                if (appReason != null) {
                    skipped += SkippedEntry(lineNumber, key, appReason)
                    warnings += "mpv.conf:$lineNumber skipped '$key': $appReason"
                    log.w(TAG, "Skipping mpv.conf line $lineNumber ('$key'): $appReason")
                    return@forEachIndexed
                }

                if (key == "glsl-shaders-append") {
                    val existing = parsed["glsl-shaders"].orEmpty()
                    parsed["glsl-shaders"] = listOf(existing, value)
                        .filter(String::isNotBlank)
                        .joinToString(":")
                } else {
                    parsed[key] = value
                }
            }
            return MpvUserConfig(parsed, skipped, warnings)
        }

        private fun stripComment(line: String): String {
            var inSingle = false
            var inDouble = false
            for (i in line.indices) {
                val c = line[i]
                if (c == '\'' && !inDouble) inSingle = !inSingle
                else if (c == '"' && !inSingle) inDouble = !inDouble
                else if (c == '#' && !inSingle && !inDouble) return line.substring(0, i)
            }
            return line
        }

        private fun unquote(value: String): String {
            if (value.length >= 2) {
                val first = value.first()
                val last = value.last()
                if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                    return value.substring(1, value.length - 1)
                }
            }
            return value
        }
    }
}
