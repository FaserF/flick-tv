// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import java.net.URI

/**
 * Pure, origin-scoped HTTP authorization header resolver for Media3 audio playback.
 *
 * Prevents leaking `Authorization: Bearer <mediaHubToken>` or `X-Emby-Token` onto
 * external CDNs (Radio Browser, SoundCloud, YouTube, lossless mirrors), which often
 * reject unknown auth headers with HTTP 400/401/403.
 */
object MusicStreamAuthPolicy {
    fun resolveHeadersForRequest(
        requestUrl: String,
        explicitHeaders: Map<String, String> = emptyMap(),
        hasExplicitAuthorization: Boolean = false,
        mediaHubUrl: String,
        mediaHubToken: String,
        jellyfinUrl: String = "",
        jellyfinToken: String = "",
    ): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        explicitHeaders.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) out[k] = v
        }
        val reqOrigin = extractOrigin(requestUrl) ?: return out
        if (hasExplicitAuthorization || out.keys.any { it.equals("Authorization", ignoreCase = true) }) {
            return out
        }

        val hubOrigin = extractOrigin(mediaHubUrl)
        val hubTok = mediaHubToken.trim()
        if (hubOrigin != null && hubTok.isNotBlank() && reqOrigin.equals(hubOrigin, ignoreCase = true)) {
            out["Authorization"] = "Bearer $hubTok"
            return out
        }

        val jfOrigin = extractOrigin(jellyfinUrl)
        val jfTok = jellyfinToken.trim()
        if (jfOrigin != null && jfTok.isNotBlank() && reqOrigin.equals(jfOrigin, ignoreCase = true)) {
            if (out.keys.none { it.equals("X-Emby-Token", ignoreCase = true) }) {
                out["X-Emby-Token"] = jfTok
            }
        }
        return out
    }

    internal fun extractOrigin(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        val port = when {
            uri.port > 0 -> uri.port
            scheme == "https" -> 443
            else -> 80
        }
        return "$scheme://$host:$port"
    }
}
