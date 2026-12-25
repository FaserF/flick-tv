// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

/**
 * Pure JVM-testable mapper resolving Jellyfin/Emby library names into user-configured badge labels.
 *
 * Default rules map `Serien` and `Filme` to `Jellyfin`. Any library name without an explicit
 * matching rule displays its exact library name verbatim.
 */
object JellyfinLibraryBadgeMapper {
    const val DEFAULT_MAPPING_SPEC: String = "Serien=Jellyfin\nFilme=Jellyfin"

    data class LibraryBadgeRule(
        val libraryName: String,
        val badgeLabel: String,
    )

    fun resetToDefaults(): String = DEFAULT_MAPPING_SPEC

    /**
     * Parses user-defined `Library=Badge` or `Library -> Badge` rules separated by newlines,
     * semicolons, or commas. An explicit empty string yields an empty rule list (every library
     * displays its real library name).
     */
    fun parseRules(raw: String?): List<LibraryBadgeRule> {
        val text = raw ?: return parseRules(DEFAULT_MAPPING_SPEC)
        if (text.isBlank()) return emptyList()
        val out = mutableListOf<LibraryBadgeRule>()
        val seenKeys = mutableSetOf<String>()
        text.split('\n', '\r', ';', ',').forEach { segment ->
            val trimmed = segment.trim()
            if (trimmed.isEmpty()) return@forEach
            val sepIdx = trimmed.indexOf("->").takeIf { it >= 0 } ?: trimmed.indexOf('=')
            val sepLen = if (sepIdx >= 0 && trimmed.startsWith("->", sepIdx)) 2 else 1
            if (sepIdx <= 0) return@forEach
            val lib = trimmed.substring(0, sepIdx).trim()
            val badge = trimmed.substring(sepIdx + sepLen).trim()
            if (lib.isEmpty() || badge.isEmpty()) return@forEach
            val key = lib.lowercase()
            if (seenKeys.add(key)) {
                out.add(LibraryBadgeRule(libraryName = lib, badgeLabel = badge))
            }
        }
        return out
    }

    fun serializeRules(rules: List<LibraryBadgeRule>): String =
        rules
            .filter { it.libraryName.isNotBlank() && it.badgeLabel.isNotBlank() }
            .distinctBy { it.libraryName.trim().lowercase() }
            .joinToString("\n") { "${it.libraryName.trim()}=${it.badgeLabel.trim()}" }

    /**
     * Resolves the display badge for a Jellyfin/Emby item.
     * - Matching rule (case-insensitive trimmed library name) -> configured badge label
     * - Unmatched non-blank library name -> exact library name verbatim
     * - Blank/unknown library name -> [fallbackWhenUnknown] (defaults to `"Jellyfin"`, never `"Launcher"`)
     */
    fun resolveJellyfinBadge(
        libraryName: String?,
        rawSpec: String = DEFAULT_MAPPING_SPEC,
        fallbackWhenUnknown: String = "Jellyfin",
    ): String {
        val lib = libraryName?.trim().orEmpty()
        if (lib.isEmpty()) return fallbackWhenUnknown
        val match = parseRules(rawSpec).firstOrNull { it.libraryName.equals(lib, ignoreCase = true) }
        return match?.badgeLabel ?: lib
    }

    fun formatSummary(rawSpec: String): String {
        val rules = parseRules(rawSpec)
        if (rules.isEmpty()) return "All libraries show exact library name"
        val preview = rules.take(3).joinToString(" · ") { "${it.libraryName} → ${it.badgeLabel}" }
        return if (rules.size > 3) "$preview (+${rules.size - 3} more)" else "$preview · others exact name"
    }
}
