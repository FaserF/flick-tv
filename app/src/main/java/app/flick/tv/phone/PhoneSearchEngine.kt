// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.pm.ApplicationInfo
import app.flick.tv.apps.AppEntry
import app.flick.tv.homeassistant.HaControl
import kotlin.math.pow

enum class PhoneAppCategory(val label: String) {
    ALL("All"),
    SMART_HOME("Smart Home"),
    MEDIA("Media"),
    SOCIAL("Social"),
    TOOLS("Tools"),
    GAMES("Games"),
}

data class PhoneSearchResults(
    val apps: List<AppEntry> = emptyList(),
    val mathExpression: String? = null,
    val mathResult: String? = null,
    val haControls: List<HaControl> = emptyList(),
)

/**
 * Pure JVM Universal Search engine:
 * - Prefix / acronym / substring fuzzy app ranking
 * - Safe recursive-descent inline calculator (+, -, *, /, %, ^, parentheses)
 * - Home Assistant quick-control matcher
 * - App category classifier for Drawer chips
 */
data class PrecomputedSearchApp(
    val entry: AppEntry,
    val nameLower: String,
    val pkgLower: String,
    val words: List<String>,
    val acronym: String,
)

class PhoneSearchIndex(apps: List<AppEntry>) {
    val entries: List<PrecomputedSearchApp> = apps.map { app ->
        val nameLower = app.name.lowercase()
        val words = PhoneSearchEngine.WORD_SPLIT_REGEX.split(app.name)
            .filter { it.isNotEmpty() }
            .map { it.lowercase() }
        PrecomputedSearchApp(
            entry = app,
            nameLower = nameLower,
            pkgLower = app.packageName.lowercase(),
            words = words,
            acronym = words.mapNotNull { it.firstOrNull() }.joinToString(""),
        )
    }
}

object PhoneSearchEngine {
    internal val WORD_SPLIT_REGEX = Regex("(?<=[a-z])(?=[A-Z])|[\\s\\-_.]")

    fun search(
        query: String,
        apps: List<AppEntry>,
        hiddenPackages: Set<String>,
        homeControls: List<HaControl>,
        precomputed: PhoneSearchIndex? = null,
    ): PhoneSearchResults {
        val q = query.trim()
        if (q.isEmpty()) return PhoneSearchResults()
        val ql = q.lowercase()
        val rankedApps = if (precomputed != null) {
            precomputed.entries
                .asSequence()
                .filter { it.entry.packageName !in hiddenPackages }
                .mapNotNull { item -> scorePrecomputed(item, ql)?.let { item to it } }
                .sortedWith(compareByDescending<Pair<PrecomputedSearchApp, Int>> { it.second }.thenBy { it.first.nameLower })
                .map { it.first.entry }
                .toList()
        } else {
            apps
                .asSequence()
                .filter { it.packageName !in hiddenPackages }
                .mapNotNull { app -> scoreApp(app, ql)?.let { app to it } }
                .sortedWith(compareByDescending<Pair<AppEntry, Int>> { it.second }.thenBy { it.first.name.lowercase() })
                .map { it.first }
                .toList()
        }
        val math = evaluateMath(q)
        val matchedHa = homeControls.filter {
            it.name.contains(ql, ignoreCase = true) || it.id.contains(ql, ignoreCase = true)
        }.take(4)
        return PhoneSearchResults(
            apps = rankedApps,
            mathExpression = if (math != null) q else null,
            mathResult = math,
            haControls = matchedHa,
        )
    }

    fun filterByCategory(
        apps: List<AppEntry>,
        category: PhoneAppCategory,
        hiddenPackages: Set<String>,
    ): List<AppEntry> {
        val visible = apps.filter { it.packageName !in hiddenPackages }
        if (category == PhoneAppCategory.ALL) return visible
        return visible.filter { classify(it) == category }
    }

    fun classify(app: AppEntry): PhoneAppCategory {
        val pkg = app.packageName.lowercase()
        val name = app.name.lowercase()
        if (pkg.startsWith("virtual.faserf.") || pkg.contains("homeassistant") || name.contains("remote") || name.contains("hermes") || name.contains("smart home")) {
            return PhoneAppCategory.SMART_HOME
        }
        return when (app.category) {
            ApplicationInfo.CATEGORY_GAME -> PhoneAppCategory.GAMES
            ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_IMAGE -> PhoneAppCategory.MEDIA
            ApplicationInfo.CATEGORY_SOCIAL -> PhoneAppCategory.SOCIAL
            ApplicationInfo.CATEGORY_PRODUCTIVITY, ApplicationInfo.CATEGORY_MAPS, ApplicationInfo.CATEGORY_NEWS -> PhoneAppCategory.TOOLS
            else -> when {
                listOf("spotify", "youtube", "netflix", "jellyfin", "plex", "twitch", "cinema", "music", "video", "camera", "photos", "smarttube").any { pkg.contains(it) || name.contains(it) } -> PhoneAppCategory.MEDIA
                listOf("whatsapp", "telegram", "signal", "discord", "instagram", "messag", "mail", "dialer", "phone", "reddit").any { pkg.contains(it) || name.contains(it) } -> PhoneAppCategory.SOCIAL
                listOf("game", "craft", "roblox", "steam").any { pkg.contains(it) || name.contains(it) } -> PhoneAppCategory.GAMES
                else -> PhoneAppCategory.TOOLS
            }
        }
    }

    private fun scorePrecomputed(item: PrecomputedSearchApp, ql: String): Int? {
        if (item.nameLower == ql) return 100
        if (item.nameLower.startsWith(ql)) return 90 - (item.nameLower.length - ql.length).coerceAtMost(20)
        if (item.words.any { it.startsWith(ql) }) return 75
        if (item.acronym.startsWith(ql) && ql.length >= 2) return 70
        if (item.nameLower.contains(ql)) return 55
        if (item.pkgLower.contains(ql)) return 35
        return null
    }

    private fun scoreApp(app: AppEntry, ql: String): Int? {
        val nl = app.name.lowercase()
        val pl = app.packageName.lowercase()
        if (nl == ql) return 100
        if (nl.startsWith(ql)) return 90 - (nl.length - ql.length).coerceAtMost(20)
        val words = WORD_SPLIT_REGEX.split(app.name).filter { it.isNotEmpty() }.map { it.lowercase() }
        if (words.any { it.startsWith(ql) }) return 75
        val acronym = words.mapNotNull { it.firstOrNull() }.joinToString("")
        if (acronym.startsWith(ql) && ql.length >= 2) return 70
        if (nl.contains(ql)) return 55
        if (pl.contains(ql)) return 35
        return null
    }

    /** Evaluates arithmetic expressions safely without any dynamic code execution. */
    fun evaluateMath(raw: String): String? {
        val cleaned = raw.trim().replace(',', '.').replace('×', '*').replace('÷', '/')
        if (cleaned.length < 3 || !cleaned.any { it in "+-*/^%" }) return null
        if (!cleaned.all { it.isDigit() || it in "+-*/^%.() " }) return null
        val value = runCatching { MathParser(cleaned).parse() }.getOrNull() ?: return null
        if (!value.isFinite()) return null
        return if (value % 1.0 == 0.0 && kotlin.math.abs(value) < 1e14) {
            value.toLong().toString()
        } else {
            String.format(java.util.Locale.US, "%.4f", value).trimEnd('0').trimEnd('.')
        }
    }

    private class MathParser(private val src: String) {
        private var pos = 0

        fun parse(): Double {
            val res = parseExpr()
            skipWs()
            if (pos != src.length) error("trailing")
            return res
        }

        private fun parseExpr(): Double {
            var x = parseTerm()
            while (true) {
                skipWs()
                x = when (peek()) {
                    '+' -> { pos++; x + parseTerm() }
                    '-' -> { pos++; x - parseTerm() }
                    else -> return x
                }
            }
        }

        private fun parseTerm(): Double {
            var x = parseFactor()
            while (true) {
                skipWs()
                x = when (peek()) {
                    '*' -> { pos++; x * parseFactor() }
                    '/' -> { pos++; x / parseFactor() }
                    '%' -> { pos++; x % parseFactor() }
                    else -> return x
                }
            }
        }

        private fun parseFactor(): Double {
            skipWs()
            if (peek() == '+') { pos++; return parseFactor() }
            if (peek() == '-') { pos++; return -parseFactor() }
            var x: Double
            if (peek() == '(') {
                pos++
                x = parseExpr()
                skipWs()
                if (peek() != ')') error("paren")
                pos++
            } else {
                val start = pos
                while (pos < src.length && (src[pos].isDigit() || src[pos] == '.')) pos++
                if (start == pos) error("num")
                x = src.substring(start, pos).toDouble()
            }
            skipWs()
            if (peek() == '^') {
                pos++
                x = x.pow(parseFactor())
            }
            return x
        }

        private fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun peek(): Char = if (pos < src.length) src[pos] else '\u0000'
    }
}
