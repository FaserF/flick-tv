// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveUpdateParserTest {
    @Test fun extractShortCriticalTextPrefersRawAndCapsLength() {
        assertEquals(
            "4m left",
            LiveUpdateParser.extractShortCriticalText("  4m   left ", 0.5f, "Ignored title"),
        )
        val truncated = LiveUpdateParser.extractShortCriticalText(
            "Arriving very soon at entrance",
            0.9f,
            "Delivery",
        )
        assertTrue(truncated.length <= LiveUpdateParser.MAX_SHORT_CRITICAL_CHARS)
        assertTrue(truncated.endsWith("…"))
    }

    @Test fun extractShortCriticalTextFormatsProgressPercentageWhenRawMissing() {
        assertEquals("0%", LiveUpdateParser.extractShortCriticalText(null, -0.2f, "Download"))
        assertEquals("63%", LiveUpdateParser.extractShortCriticalText("   ", 0.628f, "OTA Update"))
        assertEquals("100%", LiveUpdateParser.extractShortCriticalText("", 1.4f, "Done"))
    }

    @Test fun extractShortCriticalTextExtractsTimerOrMetricFromTitle() {
        assertEquals("04:12", LiveUpdateParser.extractShortCriticalText(null, null, "Pasta timer 04:12"))
        assertEquals("12m", LiveUpdateParser.extractShortCriticalText(null, null, "Driver arriving in 12m"))
        assertEquals("75%", LiveUpdateParser.extractShortCriticalText(null, null, "Syncing 75% complete"))
        assertEquals("Build running", LiveUpdateParser.extractShortCriticalText(null, null, "Build running"))
        assertEquals("", LiveUpdateParser.extractShortCriticalText(null, null, "   "))
    }

    @Test fun scoreLiveUpdatePrioritizesPromotedAndProgressStyle() {
        val promotedProgress = LiveUpdateParser.scoreLiveUpdate(
            isPromoted = true,
            isProgressStyle = true,
            hasProgress = true,
            progressIndeterminate = false,
            hasShortCriticalText = true,
            category = "navigation",
        )
        val indeterminateProgress = LiveUpdateParser.scoreLiveUpdate(
            isPromoted = false,
            isProgressStyle = false,
            hasProgress = true,
            progressIndeterminate = true,
            hasShortCriticalText = false,
            category = "progress",
        )
        val plainStatus = LiveUpdateParser.scoreLiveUpdate(
            isPromoted = false,
            isProgressStyle = false,
            hasProgress = false,
            progressIndeterminate = false,
            hasShortCriticalText = false,
            category = "status",
        )
        assertTrue(promotedProgress > indeterminateProgress)
        assertTrue(indeterminateProgress > plainStatus)
    }

    @Test fun rankAndDedupePicksHigherScoreAndRespectsLimit() {
        val items = listOf(
            LiveUpdateNotification(
                key = "k1",
                packageName = "com.example.ride",
                title = "Ride arriving",
                text = "Plain ongoing",
                category = "status",
                postTimeMs = 5_000L,
            ),
            LiveUpdateNotification(
                key = "k2",
                packageName = "com.example.ride",
                title = "Ride arriving",
                text = "Promoted progress",
                category = "navigation",
                progress = 0.7f,
                postTimeMs = 3_000L,
                shortCriticalText = "3m",
                isPromoted = true,
                isProgressStyle = true,
            ),
            LiveUpdateNotification(
                key = "k3",
                packageName = "com.example.timer",
                title = "Kitchen timer",
                text = "Pasta",
                category = "stopwatch",
                postTimeMs = 4_000L,
                shortCriticalText = "04:12",
            ),
            LiveUpdateNotification(
                key = "k4",
                packageName = "com.example.dl",
                title = "Update",
                text = "Downloading",
                category = "progress",
                progress = 0.4f,
                postTimeMs = 6_000L,
            ),
            LiveUpdateNotification(
                key = "k5",
                packageName = "com.example.call",
                title = "Active call",
                text = "Mom",
                category = "call",
                postTimeMs = 2_000L,
            ),
        )

        val ranked = LiveUpdateParser.rankAndDedupe(items, limit = 3)
        assertEquals(listOf("k2", "k4", "k3"), ranked.map { it.key })
        assertTrue(LiveUpdateParser.rankAndDedupe(items, limit = 0).isEmpty())
    }

    @Test fun liveUpdateNotificationDefaultsPreserveBackwardCompatibility() {
        val legacy = LiveUpdateNotification(
            key = "legacy",
            packageName = "com.example.app",
            title = "Title",
            text = "Body",
            category = "ongoing",
        )
        assertNull(legacy.progress)
        assertNull(legacy.contentIntent)
        assertEquals(0L, legacy.postTimeMs)
        assertEquals("", legacy.shortCriticalText)
        assertEquals("", legacy.appLabel)
        assertFalse(legacy.isPromoted)
        assertFalse(legacy.isProgressStyle)
        assertFalse(legacy.progressIndeterminate)
        assertNull(legacy.accentColor)
        assertTrue(legacy.actions.isEmpty())
    }
}
