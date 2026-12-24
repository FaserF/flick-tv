// SPDX-License-Identifier: MIT
package app.flick.tv.home

import java.util.concurrent.ConcurrentHashMap

/**
 * Session-scoped, thread-safe registry of non-exported `content://` artwork authorities
 * that threw [SecurityException] / `Permission Denial`, preventing repeated AMS warning spam
 * while callers smoothly fall back to [ContinueFallbackStyles] or placeholder icons.
 */
object DeniedArtworkAuthorities {
    private const val CONTENT_SCHEME = "content://"
    private val denied: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun extractContentAuthority(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        if (!trimmed.startsWith(CONTENT_SCHEME, ignoreCase = true)) return null
        val rest = trimmed.substring(CONTENT_SCHEME.length)
        val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val authority = (if (end >= 0) rest.substring(0, end) else rest).trim()
        return authority.ifBlank { null }
    }

    fun isDenied(raw: String?): Boolean {
        val authority = extractContentAuthority(raw) ?: return false
        return authority in denied
    }

    fun isAllowed(raw: String?): Boolean = !isDenied(raw)

    fun filterAllowed(uris: Iterable<String>): List<String> = uris.filter(::isAllowed)

    fun isPermissionDenial(throwable: Throwable?): Boolean {
        var cur: Throwable? = throwable
        var depth = 0
        while (cur != null && depth < 8) {
            if (cur is SecurityException) return true
            if (cur.message?.contains("Permission Denial", ignoreCase = true) == true) return true
            cur = cur.cause
            depth++
        }
        return false
    }

    /**
     * Records the `content://` authority if [throwable] represents a permission denial.
     * Invokes [onFirstDenied] at most once per authority per process session.
     * Returns `true` if this call newly denied the authority.
     */
    fun recordDeniedIfPermissionError(
        raw: String?,
        throwable: Throwable?,
        onFirstDenied: (String) -> Unit = {},
    ): Boolean {
        if (!isPermissionDenial(throwable)) return false
        val authority = extractContentAuthority(raw) ?: return false
        return if (denied.add(authority)) {
            onFirstDenied(authority)
            true
        } else {
            false
        }
    }

    internal fun clearForTesting() {
        denied.clear()
    }
}
