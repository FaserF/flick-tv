package app.flick.tv.ambilight

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentPlannerTest {
    @Test
    fun unchangedSegmentsProduceNoCommands() {
        val entities = listOf("light.s1", "light.s2", "light.s3")
        val colors = listOf(RgbColor(200, 0, 0), RgbColor(0, 200, 0), RgbColor(0, 0, 200))
        val last = entities.zip(colors).toMap()
        val plan = SegmentPlanner.plan(entities, colors, last, deltaEThreshold = 12f, mergeDeltaEThreshold = 8f)
        assertTrue(plan.isEmpty())
    }

    @Test
    fun adjacentSimilarChangedSegmentsAreMerged() {
        val entities = listOf("light.s1", "light.s2", "light.s3", "light.s4")
        val colors = listOf(
            RgbColor(250, 20, 20),
            RgbColor(246, 22, 22),
            RgbColor(10, 10, 250),
            RgbColor(14, 14, 246),
        )
        val plan = SegmentPlanner.plan(entities, colors, emptyMap(), deltaEThreshold = 10f, mergeDeltaEThreshold = 10f)
        assertEquals(2, plan.size)
        assertEquals(listOf("light.s1", "light.s2"), plan[0].entities)
        assertEquals(listOf("light.s3", "light.s4"), plan[1].entities)
    }

    @Test
    fun nonAdjacentSameColorSegmentsStaySeparate() {
        val entities = listOf("light.s1", "light.s2", "light.s3")
        val colors = listOf(RgbColor(255, 0, 0), RgbColor(0, 255, 0), RgbColor(255, 0, 0))
        val last = mapOf("light.s2" to RgbColor(0, 255, 0))
        val plan = SegmentPlanner.plan(entities, colors, last, deltaEThreshold = 12f, mergeDeltaEThreshold = 8f)
        assertEquals(2, plan.size)
        assertEquals(listOf("light.s1"), plan[0].entities)
        assertEquals(listOf("light.s3"), plan[1].entities)
    }
}
