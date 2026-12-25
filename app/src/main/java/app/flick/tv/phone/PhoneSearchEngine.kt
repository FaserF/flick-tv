// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.VirtualAppCatalogueBuilder
import app.flick.tv.homeassistant.HaControl
import kotlin.math.pow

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
        launchCounts: Map<String, Int> = emptyMap(),
        recentPackages: List<String> = emptyList(),
    ): PhoneSearchResults {
        val q = query.trim()
        if (q.isEmpty()) return PhoneSearchResults()
        val ql = q.lowercase()
        val recentRanks = recentPackages.withIndex().associate { (idx, pkg) -> pkg to idx }
        val rankedApps = if (precomputed != null) {
            precomputed.entries
                .asSequence()
                .filter { it.entry.packageName !in hiddenPackages }
                .mapNotNull { item ->
                    scorePrecomputed(item, ql)?.let { base ->
                        item to (base + usageBoost(item.entry.packageName, launchCounts, recentRanks))
                    }
                }
                .sortedWith(
                    compareByDescending<Pair<PrecomputedSearchApp, Int>> { it.second }
                        .thenByDescending { launchCounts[it.first.entry.packageName] ?: 0 }
                        .thenBy { recentRanks[it.first.entry.packageName] ?: Int.MAX_VALUE }
                        .thenBy { it.first.nameLower },
                )
                .map { it.first.entry }
                .toList()
        } else {
            apps
                .asSequence()
                .filter { it.packageName !in hiddenPackages }
                .mapNotNull { app ->
                    scoreApp(app, ql)?.let { base ->
                        app to (base + usageBoost(app.packageName, launchCounts, recentRanks))
                    }
                }
                .sortedWith(
                    compareByDescending<Pair<AppEntry, Int>> { it.second }
                        .thenByDescending { launchCounts[it.first.packageName] ?: 0 }
                        .thenBy { recentRanks[it.first.packageName] ?: Int.MAX_VALUE }
                        .thenBy { it.first.name.lowercase() },
                )
                .map { it.first }
                .toList()
        }
        val math = evaluateMath(q)
        val matchedHa = homeControls.filter {
            it.name.contains(ql, ignoreCase = true) ||
                it.id.contains(ql, ignoreCase = true) ||
                (ql.length >= 4 && damerauLevenshtein(ql, it.name.lowercase(), 1) <= 1)
        }.take(4)
        return PhoneSearchResults(
            apps = rankedApps,
            mathExpression = if (math != null) q else null,
            mathResult = math,
            haControls = matchedHa,
        )
    }

    /** Returns true when [app] is a high-confidence match suitable for immediate IME Enter launch. */
    fun isStrongAppMatch(query: String, app: AppEntry): Boolean {
        val ql = query.trim().lowercase()
        if (ql.isEmpty()) return false
        val nl = app.name.lowercase()
        if (nl == ql || nl.startsWith(ql)) return true
        val words = WORD_SPLIT_REGEX.split(app.name).filter { it.isNotEmpty() }.map { it.lowercase() }
        if (words.any { it.startsWith(ql) }) return true
        val acronym = words.mapNotNull { it.firstOrNull() }.joinToString("")
        return ql.length >= 2 && acronym.startsWith(ql)
    }

    private fun usageBoost(
        packageName: String,
        launchCounts: Map<String, Int>,
        recentRanks: Map<String, Int>,
    ): Int {
        val freq = (launchCounts[packageName] ?: 0).coerceAtLeast(0)
        val freqBoost = (freq * 2).coerceAtMost(18)
        val recencyIdx = recentRanks[packageName]
        val recencyBoost = if (recencyIdx != null) (14 - recencyIdx * 2).coerceAtLeast(2) else 0
        return freqBoost + recencyBoost
    }

    fun filterByCategory(
        apps: List<AppEntry>,
        category: PhoneAppCategory,
        hiddenPackages: Set<String>,
        resolvedCategories: Map<String, PhoneAppCategory>? = null,
    ): List<AppEntry> {
        val visible = apps.filter { it.packageName !in hiddenPackages }
        return when (category) {
            PhoneAppCategory.ALL -> visible
            PhoneAppCategory.INTEGRATED -> visible.filter { VirtualAppCatalogueBuilder.isVirtualPackage(it.packageName) }
            else -> visible.filter { app ->
                (resolvedCategories?.get(app.packageName) ?: classify(app)) == category
            }
        }
    }

    fun classify(
        app: AppEntry,
        capabilities: CapabilitySnapshot = PhoneAppCategorizer.capabilities.value,
        overrides: Map<String, PhoneAppCategory> = emptyMap(),
    ): PhoneAppCategory = PhoneAppCategorizer.classify(app, capabilities, overrides)

    private fun scorePrecomputed(item: PrecomputedSearchApp, ql: String): Int? =
        scoreFields(item.nameLower, item.pkgLower, item.words, item.acronym, ql)

    private fun scoreApp(app: AppEntry, ql: String): Int? {
        val nl = app.name.lowercase()
        val pl = app.packageName.lowercase()
        val words = WORD_SPLIT_REGEX.split(app.name).filter { it.isNotEmpty() }.map { it.lowercase() }
        val acronym = words.mapNotNull { it.firstOrNull() }.joinToString("")
        return scoreFields(nl, pl, words, acronym, ql)
    }

    private fun scoreFields(
        nl: String,
        pl: String,
        words: List<String>,
        acronym: String,
        ql: String,
    ): Int? {
        if (nl == ql) return 140
        if (nl.startsWith(ql)) return 120 - (nl.length - ql.length).coerceAtMost(20)
        val matchingWord = words.filter { it.startsWith(ql) }.minByOrNull { it.length }
        if (matchingWord != null) return 95 - (matchingWord.length - ql.length).coerceAtMost(15)
        if (ql.length >= 2 && acronym == ql) return 92
        if (ql.length >= 2 && acronym.startsWith(ql)) return 88
        if (nl.contains(ql)) return 66
        if (pl.contains(ql)) return 40
        if (ql.length >= 3) {
            val maxDist = if (ql.length >= 5) 2 else 1
            val fullDist = damerauLevenshtein(ql, nl, maxDist)
            if (fullDist <= maxDist) return (58 - fullDist * 10).coerceAtLeast(32)
            val bestWordDist = words.minOfOrNull { w ->
                if (kotlin.math.abs(w.length - ql.length) > maxDist) maxDist + 1
                else damerauLevenshtein(ql, w, maxDist)
            } ?: (maxDist + 1)
            if (bestWordDist <= maxDist) return (54 - bestWordDist * 10).coerceAtLeast(28)
            if (isOrderedSubsequence(ql, nl)) return 26
        }
        return null
    }

    /** Optimal string alignment (Damerau-Levenshtein) handling transpositions, inserts, deletes & substitutions. */
    internal fun damerauLevenshtein(a: String, b: String, maxDistance: Int = 2): Int {
        val m = a.length
        val n = b.length
        if (kotlin.math.abs(m - n) > maxDistance) return maxDistance + 1
        if (m == 0) return n
        if (n == 0) return m
        val d = Array(m + 1) { IntArray(n + 1) }
        for (i in 0..m) d[i][0] = i
        for (j in 0..n) d[0][j] = j
        for (i in 1..m) {
            var rowMin = Int.MAX_VALUE
            for (j in 1..n) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var best = minOf(
                    d[i - 1][j] + 1,
                    d[i][j - 1] + 1,
                    d[i - 1][j - 1] + cost,
                )
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    best = minOf(best, d[i - 2][j - 2] + 1)
                }
                d[i][j] = best
                if (best < rowMin) rowMin = best
            }
            if (rowMin > maxDistance) return maxDistance + 1
        }
        return d[m][n]
    }

    internal fun isOrderedSubsequence(query: String, target: String): Boolean {
        if (query.isEmpty() || query.length > target.length) return false
        var qi = 0
        for (ch in target) {
            if (ch == query[qi]) {
                qi++
                if (qi == query.length) return true
            }
        }
        return false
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
