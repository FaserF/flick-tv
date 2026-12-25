// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PhoneGestureMotionTest {
    @Test
    fun snapDragTracksFingerAndClampsBounds() = runTest {
        val motion = PhoneDrawerMotion(this) { 1000f }
        // Pixel shiftRangePx = max(340f, 1000f * 0.66f) = 660f
        motion.snapDrag(-330f)
        advanceUntilIdle()
        assertEquals(0.5f, motion.currentFraction(), 0.001f)

        motion.snapDrag(-2000f)
        advanceUntilIdle()
        assertEquals(1.0f, motion.currentFraction(), 0.001f)

        motion.snapDrag(2000f)
        advanceUntilIdle()
        assertEquals(0.0f, motion.currentFraction(), 0.001f)
    }

    private class FakeFrameClock : MonotonicFrameClock {
        private var timeNs = 0L
        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            timeNs += 16_666_666L
            return onFrame(timeNs)
        }
    }

    @Test
    fun settleRespectsVelocityAndMidpointThreshold() = runTest {
        withContext(FakeFrameClock()) {
            val motion = PhoneDrawerMotion(kotlinx.coroutines.CoroutineScope(coroutineContext)) { 1000f }
            // Low progress but fast upward fling -> opens
            motion.progress.snapTo(0.15f)
            motion.settle(-1200f)
            advanceUntilIdle()
            assertEquals(1.0f, motion.progress.value, 0.01f)

            // High progress but fast downward fling -> closes
            motion.progress.snapTo(0.85f)
            motion.settle(1200f)
            advanceUntilIdle()
            assertEquals(0.0f, motion.progress.value, 0.01f)

            // Slow release above threshold -> opens
            motion.progress.snapTo(0.50f)
            motion.settle(0f)
            advanceUntilIdle()
            assertEquals(1.0f, motion.progress.value, 0.01f)

            // Slow release below threshold -> closes
            motion.progress.snapTo(0.30f)
            motion.settle(0f)
            advanceUntilIdle()
            assertEquals(0.0f, motion.progress.value, 0.01f)
        }
    }

    @Test
    fun nestedScrollPullsDrawerClosedOnlyAtListTop() = runTest {
        var atTop = false
        val motion = PhoneDrawerMotion(this) { 1000f }
        motion.progress.snapTo(1.0f)
        val conn = motion.createDrawerNestedScroll { atTop }

        // Not at top: post-scroll down must NOT close drawer
        val ignored = conn.onPostScroll(Offset.Zero, Offset(0f, 200f), NestedScrollSource.UserInput)
        advanceUntilIdle()
        assertEquals(Offset.Zero, ignored)
        assertEquals(1.0f, motion.currentFraction(), 0.001f)

        // At top: post-scroll down MUST consume and drag drawer closed (shiftRange = 660f)
        atTop = true
        val consumed = conn.onPostScroll(Offset.Zero, Offset(0f, 330f), NestedScrollSource.UserInput)
        advanceUntilIdle()
        assertEquals(330f, consumed.y, 0.001f)
        assertEquals(0.5f, motion.currentFraction(), 0.001f)

        // While partially open, pre-scroll consumes drag directly
        val pre = conn.onPreScroll(Offset(0f, -165f), NestedScrollSource.UserInput)
        advanceUntilIdle()
        assertEquals(-165f, pre.y, 0.001f)
        assertEquals(0.75f, motion.currentFraction(), 0.001f)
    }

    @Test
    fun codecRoundTripsAllTileAndDockVariants() {
        val state = PhoneWorkspaceState(
            pageCount = 2,
            items = listOf(
                PhoneGridItem.AppTile("a1", "pkg.a", 0, 0, 0, swipeShortcutId = "sc1"),
                PhoneGridItem.ShortcutTile("s1", "pkg.b", "sc2", "Search", "faserf-app://settings", 0, 1, 0),
                PhoneGridItem.FolderTile("f1", "Tools", listOf("pkg.c", "pkg.d"), 0, 2, 0, swipeFirstApp = false),
                PhoneGridItem.WidgetTile("w1", 42, "pkg/.Widget", 1, 0, 0, 4, 2),
            ),
            dock = listOf(
                PhoneDockItem.App("pkg.dial"),
                PhoneDockItem.Folder("df1", "Comms", listOf("pkg.x", "pkg.y"), swipeFirstApp = true),
                PhoneDockItem.Shortcut("pkg.s", "s9", "Quick", "faserf-app://tv_remote"),
                PhoneDockItem.Empty,
                PhoneDockItem.Empty,
            ),
        )
        val decoded = PhoneWorkspaceCodec.decode(PhoneWorkspaceCodec.encode(state))
        assertNotNull(decoded)
        assertEquals(state.normalized(), decoded)
        assertTrue(decoded!!.items.any { it is PhoneGridItem.WidgetTile && it.appWidgetId == 42 })
    }

    @Test
    fun recentsHoldZoneMatchesMidSwipeOnly() {
        assertEquals(false, isRecentsHoldProgress(0.02f))
        assertEquals(true, isRecentsHoldProgress(0.25f))
        assertEquals(true, isRecentsHoldProgress(0.55f))
        assertEquals(false, isRecentsHoldProgress(0.85f))
    }

    @Test
    fun recentsHoldEligibleRequiresSlowSettledVelocity() {
        assertEquals(false, isRecentsHoldEligible(progress = 0.30f, velocityYPxPerSec = -900f))
        assertEquals(false, isRecentsHoldEligible(progress = 0.30f, velocityYPxPerSec = 250f))
        assertEquals(false, isRecentsHoldEligible(progress = 0.30f, velocityYPxPerSec = 220f))
        assertEquals(true, isRecentsHoldEligible(progress = 0.30f, velocityYPxPerSec = -120f))
        assertEquals(true, isRecentsHoldEligible(progress = 0.30f, velocityYPxPerSec = 0f))
        assertEquals(false, isRecentsHoldEligible(progress = 0.04f, velocityYPxPerSec = 0f))
        assertEquals(false, isRecentsHoldEligible(progress = 0.80f, velocityYPxPerSec = 0f))
    }

    @Test
    fun resetIfPartialClearsMidDragAndPreservesSettledOpen() = runTest {
        val motion = PhoneDrawerMotion(this) { 1000f }

        // Partial drag must reset to closed (0f)
        motion.snapDrag(-264f)
        assertEquals(0.4f, motion.currentFraction(), 0.001f)
        motion.resetIfPartial()
        advanceUntilIdle()
        assertEquals(0.0f, motion.currentFraction(), 0.001f)
        assertEquals(false, motion.isDragging)

        // Fully settled open drawer must be preserved
        motion.progress.snapTo(1.0f)
        motion.resetIfPartial()
        advanceUntilIdle()
        assertEquals(1.0f, motion.currentFraction(), 0.001f)
    }

    @Test
    fun settleDecisionMatchesPixelThresholds() {
        assertEquals(true, shouldSettleDrawerOpen(fraction = 0.1f, velocityYPxPerSec = -1100f, flickThresholdPxPerSec = 950f))
        assertEquals(false, shouldSettleDrawerOpen(fraction = 0.9f, velocityYPxPerSec = 1100f, flickThresholdPxPerSec = 950f))
        assertEquals(true, shouldSettleDrawerOpen(fraction = 0.35f, velocityYPxPerSec = 0f, flickThresholdPxPerSec = 950f))
        assertEquals(false, shouldSettleDrawerOpen(fraction = 0.33f, velocityYPxPerSec = 0f, flickThresholdPxPerSec = 950f))
    }
}
