// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.engine.mpv

import java.io.File
import java.util.Locale

/**
 * Parsed user `mpv.conf` entries applied after engine defaults.
 * Preserves last-write-wins precedence for safe audio/video/subtitle options while rejecting
 * shell/script-execution directives, arbitrary file writes/includes, and app-owned settings.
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

    /** Serializes validated entries back to canonical UTF-8 `mpv.conf` lines. */
    fun toConfigText(): String =
        entries.entries.joinToString(separator = "\n") { (key, value) -> "$key=$value" }

    companion object {
        const val DECODER_OPTIONS: String = "vd-lavc-o"
        private const val TAG = "MpvUserConfig"
        private val KEY_PATTERN = Regex("""^[A-Za-z0-9][A-Za-z0-9_-]*$""")
        private val SHELL_SUBSTITUTION_PATTERN = Regex("""\$\([^)]*\)|`[^`]*`|\u0000""")
        private val DANGEROUS_SCHEME_PATTERN = Regex("""(?i)(?:^|[\s=])(?:pipe|fd|edl|memory)://""")

        /** Directives blocked unconditionally to prevent arbitrary script/shell execution or file writes. */
        val FORBIDDEN_DIRECTIVES: Set<String> = setOf(
            "run",
            "subprocess",
            "include",
            "config-dir",
            "input-conf",
            "input-commands",
            "ytdl-path",
            "ytdl-raw-options",
            "log-file",
            "dump-stats",
            "stream-record",
            "stream-dump",
            "record-file",
            "ao-pcm-file",
            "o",
            "of",
            "oac",
            "ovc",
            "load-scripts",
            "load-console",
            "load-auto-profiles",
            "load-stats-overlay",
        )

        private val FORBIDDEN_PREFIXES: List<String> = listOf(
            "script",
            "cplugin",
            "input-ipc-",
        )

        val EMPTY: MpvUserConfig = MpvUserConfig(emptyMap(), emptyList(), emptyList())

        fun forbiddenReason(key: String, value: String): String? {
            if (key in FORBIDDEN_DIRECTIVES || FORBIDDEN_PREFIXES.any { key.startsWith(it) }) {
                return "blocked security directive '$key' (shell/script execution or file I/O disallowed)"
            }
            if (SHELL_SUBSTITUTION_PATTERN.containsMatchIn(value)) {
                return "blocked shell substitution or control character in value for '$key'"
            }
            if (DANGEROUS_SCHEME_PATTERN.containsMatchIn(value)) {
                return "blocked disallowed stream/exec scheme in value for '$key'"
            }
            return null
        }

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
                val key = rawKey.removePrefix("--").lowercase(Locale.ROOT)
                val value = if (eq >= 0) unquote(stripped.substring(eq + 1).trim()) else "yes"

                if (!KEY_PATTERN.matches(key)) {
                    val reason = "invalid option name '$rawKey'"
                    skipped += SkippedEntry(lineNumber, rawKey, reason)
                    warnings += "mpv.conf:$lineNumber skipped: $reason"
                    log.w(TAG, "Skipping mpv.conf line $lineNumber: $reason")
                    return@forEachIndexed
                }

                val forbidden = forbiddenReason(key, value)
                if (forbidden != null) {
                    skipped += SkippedEntry(lineNumber, key, forbidden)
                    warnings += "mpv.conf:$lineNumber rejected '$key': $forbidden"
                    log.w(TAG, "Rejecting mpv.conf line $lineNumber ('$key'): $forbidden")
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

/** Validation result for live user-editable `mpv.conf` blocks. */
data class MpvConfigValidationResult(
    val config: MpvUserConfig,
    val isValid: Boolean,
    val warnings: List<String>,
    val skippedCount: Int,
)

/**
 * Validates, persists, and reloads live custom `mpv.conf` blocks using explicit UTF-8 encoding.
 * Preserves safe audio/video/subtitle lines while rejecting shell/script-exec & app-owned keys.
 */
object MpvConfigValidator {
    val APP_OWNED_KEYS: Map<String, String> = mapOf(
        "input-ipc-server" to "managed internally by engine",
        "wid" to "managed internally by video surface",
        "vo" to "managed by HDR/DV output policy (override in Video Settings)",
        "tls-ca-file" to "managed by trusted root store",
    )

    fun validate(
        text: String?,
        log: EngineLog = EngineLog(),
        extraAppOwned: Map<String, String> = emptyMap(),
    ): MpvConfigValidationResult {
        val mergedOwned = if (extraAppOwned.isEmpty()) APP_OWNED_KEYS else APP_OWNED_KEYS + extraAppOwned
        val parsed = MpvUserConfig.of(text, appOwnedReasons = mergedOwned, log = log)
        return MpvConfigValidationResult(
            config = parsed,
            isValid = parsed.skipped.isEmpty(),
            warnings = parsed.warnings,
            skippedCount = parsed.skipped.size,
        )
    }

    /** Validates [rawText] and writes only sanitized safe lines to [file] as UTF-8. */
    fun saveConfig(
        file: File,
        rawText: String?,
        log: EngineLog = EngineLog(),
        extraAppOwned: Map<String, String> = emptyMap(),
    ): MpvConfigValidationResult {
        val result = validate(rawText, log = log, extraAppOwned = extraAppOwned)
        file.parentFile?.mkdirs()
        val serialized = result.config.toConfigText()
        file.writeText(if (serialized.isEmpty()) "" else "$serialized\n", Charsets.UTF_8)
        return result
    }

    /** Loads and validates a saved UTF-8 `mpv.conf` file if it exists. */
    fun loadConfig(
        file: File,
        log: EngineLog = EngineLog(),
        extraAppOwned: Map<String, String> = emptyMap(),
    ): MpvConfigValidationResult {
        val raw = if (file.isFile) file.readText(Charsets.UTF_8) else ""
        return validate(raw, log = log, extraAppOwned = extraAppOwned)
    }

    /** Delegates to [MpvTrackAndAudioOps.buildAudioFilterGraph] for caller compatibility. */
    fun buildAudioFilterGraph(normalization: Boolean, centerChannelBoostDb: Double): String =
        MpvTrackAndAudioOps.buildAudioFilterGraph(normalization, centerChannelBoostDb)

    /** Delegates to [MpvTrackAndAudioOps.subtitleStyleProperties] for caller compatibility. */
    fun subtitleStyleProperties(style: SubtitleStyle): Map<String, String> =
        MpvTrackAndAudioOps.subtitleStyleProperties(style)
}
