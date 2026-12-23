package app.flick.tv.ambilight

data class LightCommandGroup(
    val entities: List<String>,
    val color: RgbColor,
)

/**
 * Computes minimal HA `light.turn_on` command batches:
 *  - Skips segments whose color changed by less than [deltaEThreshold] from [lastSent]
 *  - Merges adjacent changed segments within [mergeDeltaEThreshold] into a single batched call
 */
object SegmentPlanner {
    fun plan(
        entities: List<String>,
        targetColors: List<RgbColor>,
        lastSent: Map<String, RgbColor>,
        deltaEThreshold: Float,
        mergeDeltaEThreshold: Float,
    ): List<LightCommandGroup> {
        if (entities.isEmpty() || targetColors.isEmpty()) return emptyList()
        val count = minOf(entities.size, targetColors.size)
        val changed = mutableListOf<Pair<Int, RgbColor>>()
        for (i in 0 until count) {
            val entity = entities[i]
            val target = targetColors[i]
            val prev = lastSent[entity]
            if (prev == null || ColorMath.deltaE76(prev, target) >= deltaEThreshold) {
                changed.add(i to target)
            }
        }
        if (changed.isEmpty()) return emptyList()

        val groups = mutableListOf<LightCommandGroup>()
        var currentIndices = mutableListOf(changed[0].first)
        var currentColors = mutableListOf(changed[0].second)
        for (k in 1 until changed.size) {
            val (idx, color) = changed[k]
            val isAdjacent = idx == currentIndices.last() + 1
            val anchor = currentColors.last()
            val closeEnough = ColorMath.deltaE76(anchor, color) <= mergeDeltaEThreshold
            if (isAdjacent && closeEnough) {
                currentIndices.add(idx)
                currentColors.add(color)
            } else {
                groups.add(
                    LightCommandGroup(
                        entities = currentIndices.map { entities[it] },
                        color = ColorMath.average(currentColors),
                    ),
                )
                currentIndices = mutableListOf(idx)
                currentColors = mutableListOf(color)
            }
        }
        groups.add(
            LightCommandGroup(
                entities = currentIndices.map { entities[it] },
                color = ColorMath.average(currentColors),
            ),
        )
        return groups
    }
}
