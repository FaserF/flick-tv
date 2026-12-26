package app.flick.tv.home

/**
 * Pure filtering and sorting engine for Home Assistant entities across TV, Phone & Search:
 *  - Auto-hides noisy system/router/adaptive-lighting/unavailable entities unless explicitly pinned/shown
 *  - Applies optional `ha_synced_entities` allowlist for a clean curated TV view
 *  - Hides `ha_hidden_entities`, `ha_excluded_patterns` (* / ? globs), and HA `hidden_by="user"` by default
 *  - Sorts `ha_pinned_entities` always to the top
 */
internal object HaEntityFilter {
    private val noisyPatterns = listOf(
        "physical_radio",
        "ssid",
        "adaptive_lighting",
        "_wan",
        "_wps",
        "port_forward",
        "_identify",
        "_segment_",
        "eth0",
        "eth1",
        "_route_",
        "internetzugang",
        "internetzugriff",
    )

    fun parseCsv(raw: String): Set<String> = raw
        .split(',', '\n', ';')
        .map { it.trim().lowercase() }
        .filter { it.isNotBlank() }
        .toSet()

    fun matchesAnyPattern(entityId: String, patterns: Collection<String>): Boolean {
        if (patterns.isEmpty()) return false
        val target = entityId.trim().lowercase()
        return patterns.any { rawPat ->
            val pat = rawPat.trim().lowercase()
            when {
                pat.isEmpty() -> false
                '*' !in pat && '?' !in pat -> target == pat
                else -> globToRegex(pat).matches(target)
            }
        }
    }

    private fun globToRegex(glob: String): Regex {
        val sb = StringBuilder("^")
        for (ch in glob) {
            when (ch) {
                '*' -> sb.append(".*")
                '?' -> sb.append('.')
                else -> if (ch in "\\.^$|+()[]{}") sb.append('\\').append(ch) else sb.append(ch)
            }
        }
        sb.append('$')
        return Regex(sb.toString())
    }

    fun isAutoNoisy(entityId: String, state: String): Boolean {
        val lowerState = state.lowercase()
        if (lowerState == "unavailable" || lowerState == "unknown") return true
        val lowerId = entityId.lowercase()
        return noisyPatterns.any { it in lowerId }
    }

    fun <T> curate(
        items: List<T>,
        entityIdOf: (T) -> String,
        stateOf: (T) -> String,
        syncedCsv: String,
        pinnedCsv: String,
        hiddenCsv: String,
        showHidden: Boolean,
        ignoreSyncedAllowlist: Boolean = false,
        onlyHidden: Boolean = false,
        excludedPatternsCsv: String = "",
        isHaHiddenOf: (T) -> Boolean = { false },
    ): List<T> {
        val synced = parseCsv(syncedCsv)
        val pinned = parseCsv(pinnedCsv)
        val hidden = parseCsv(hiddenCsv)
        val excludedPatterns = parseCsv(excludedPatternsCsv)

        return items.filter { item ->
            val id = entityIdOf(item).lowercase()
            val st = stateOf(item)
            val isHidden = id in hidden || isHaHiddenOf(item) || matchesAnyPattern(id, excludedPatterns)
            val isPinned = id in pinned
            if (onlyHidden) return@filter isHidden
            if (isHidden && !showHidden) return@filter false
            if (isPinned) return@filter true
            if (isAutoNoisy(id, st) && !showHidden) return@filter false
            if (!ignoreSyncedAllowlist && synced.isNotEmpty() && id !in synced) return@filter false
            true
        }.sortedWith(
            compareByDescending<T> { entityIdOf(it).lowercase() in pinned }
                .thenBy { entityIdOf(it).lowercase() },
        )
    }

    fun toggleCsvEntry(rawCsv: String, entityId: String): String {
        val target = entityId.trim()
        val list = rawCsv.split(',', '\n', ';').map { it.trim() }.filter { it.isNotBlank() }.toMutableList()
        val existingIdx = list.indexOfFirst { it.equals(target, ignoreCase = true) }
        if (existingIdx >= 0) list.removeAt(existingIdx) else list.add(target)
        return list.joinToString(",")
    }
}
