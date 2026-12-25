// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.engine.mpv

import java.util.Locale

/**
 * Redacts sensitive tokens, API keys, passwords, Bearer/Basic credentials, query parameters,
 * and private/RFC1918/CGNAT IP addresses from mpv log lines and diagnostics exports.
 */
object MpvRedactor {
    private const val REDACTED = "<redacted>"
    private const val PRIVATE_IP = "<private-ip>"

    private val URL_SECRET_PARAM = Regex(
        pattern = """(?i)([?&](?:api_key|apikey|x-emby-token|x-mediabrowser-token|x-plex-token|token|access_token|refresh_token|sig|signature|key|auth|authorization|password|passwd|pass|pwd|secret|session|jwt|credential)=)([^&\s"'<>]+)""",
    )
    private val AUTH_HEADER = Regex(
        pattern = """(?i)(\b(?:authorization|proxy-authorization)\s*:\s*(?:(?:Bearer|Basic|Token)\s+)?)([^\s,;"']+)""",
    )
    private val TOKEN_HEADER = Regex(
        pattern = """(?i)(\b(?:x-emby-token|x-mediabrowser-token|x-api-key|api-key)\s*:\s*)([^\s,;"'&]+)""",
    )
    private val COOKIE_HEADER = Regex(
        pattern = """(?i)(\b(?:cookie|set-cookie)\s*:\s*)([^\r\n]+)""",
    )
    private val BEARER_OR_BASIC_TOKEN = Regex(
        pattern = """(?i)\b(Bearer|Basic)\s+([A-Za-z0-9._~+/=-]{4,})""",
    )
    private val INLINE_KV_SECRET = Regex(
        pattern = """(?i)(\b(?:api_key|apikey|x-emby-token|x-mediabrowser-token|access_token|refresh_token|password|passwd|secret|client_secret)\s*[:=]\s*)([^\s,;&"'<>]+)""",
    )
    private val BASIC_AUTH_URL = Regex(
        pattern = """([a-zA-Z][a-zA-Z0-9+.-]*://)([^:@/\s]+):([^@/\s]+)@""",
    )
    private val PRIVATE_IPV4 = Regex(
        pattern = """\b(?:10\.\d{1,3}|192\.168|172\.(?:1[6-9]|2\d|3[01])|100\.(?:6[4-9]|[7-9]\d|1[01]\d|12[0-7])|169\.254)\.\d{1,3}\.\d{1,3}\b""",
    )
    private val PRIVATE_IPV6 = Regex(
        pattern = """(?i)\b(?:f[cd][0-9a-f]{2}|fe[89ab][0-9a-f]):[0-9a-f:]+\b""",
    )

    private val SENSITIVE_HEADER_KEYS = setOf(
        "authorization",
        "proxy-authorization",
        "x-emby-token",
        "x-mediabrowser-token",
        "x-api-key",
        "api-key",
        "cookie",
        "set-cookie",
    )

    /** Redacts secrets, credentials, and private IPs from an arbitrary log or URI string. */
    fun redact(text: String): String {
        if (text.isBlank()) return text
        return text
            .let { URL_SECRET_PARAM.replace(it) { m -> "${m.groupValues[1]}$REDACTED" } }
            .let { AUTH_HEADER.replace(it) { m -> "${m.groupValues[1]}$REDACTED" } }
            .let { TOKEN_HEADER.replace(it) { m -> "${m.groupValues[1]}$REDACTED" } }
            .let { COOKIE_HEADER.replace(it) { m -> "${m.groupValues[1]}$REDACTED" } }
            .let { BEARER_OR_BASIC_TOKEN.replace(it) { m -> "${m.groupValues[1]} $REDACTED" } }
            .let { INLINE_KV_SECRET.replace(it) { m -> "${m.groupValues[1]}$REDACTED" } }
            .let { BASIC_AUTH_URL.replace(it) { m -> "${m.groupValues[1]}$REDACTED:$REDACTED@" } }
            .let { PRIVATE_IPV4.replace(it, PRIVATE_IP) }
            .let { PRIVATE_IPV6.replace(it, PRIVATE_IP) }
    }

    /** Redacts each line in an mpv log or diagnostic buffer. */
    fun redactLines(lines: Iterable<String>): List<String> = lines.map(::redact)

    /** Redacts sensitive HTTP header maps prior to logging or bug-report export. */
    fun redactHeaders(headers: Map<String, String>): Map<String, String> =
        headers.mapValues { (key, value) ->
            if (key.trim().lowercase(Locale.ROOT) in SENSITIVE_HEADER_KEYS) REDACTED else redact(value)
        }

    /** Redacts a diagnostics key-value map for safe UI display or export. */
    fun redactDiagnostics(entries: Map<String, Any?>): Map<String, String> =
        entries.entries.associate { (key, value) ->
            val lower = key.trim().lowercase(Locale.ROOT)
            val isSensitiveKey = lower in SENSITIVE_HEADER_KEYS ||
                lower.contains("token") ||
                lower.contains("secret") ||
                lower.contains("password") ||
                lower.contains("api_key") ||
                lower.contains("apikey")
            key to if (isSensitiveKey) REDACTED else redact(value?.toString().orEmpty())
        }
}
