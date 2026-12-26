// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.updates

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopUpdateLogicTest {
    @Test
    fun devChannelSwitchAutoSetsFourHourInterval() {
        assertEquals(
            4,
            DesktopUpdateLogic.effectiveIntervalForChannelChange(
                previous = DesktopUpdateChannel.STABLE,
                next = DesktopUpdateChannel.DEV,
                currentIntervalHours = 24,
            ),
        )
        assertEquals(
            12,
            DesktopUpdateLogic.effectiveIntervalForChannelChange(
                previous = DesktopUpdateChannel.STABLE,
                next = DesktopUpdateChannel.DEV,
                currentIntervalHours = 24,
                explicitIntervalHours = 12,
            ),
        )
        assertEquals(
            24,
            DesktopUpdateLogic.effectiveIntervalForChannelChange(
                previous = DesktopUpdateChannel.BETA,
                next = DesktopUpdateChannel.STABLE,
                currentIntervalHours = 24,
            ),
        )
    }

    @Test
    fun semverAndChannelFilteringWork() {
        assertTrue(DesktopUpdateLogic.isNewerVersion("v1.2.0", "1.1.9"))
        assertTrue(DesktopUpdateLogic.isNewerVersion("1.2.0", "1.2.0-beta.1"))
        assertFalse(DesktopUpdateLogic.isNewerVersion("1.2.0-dev.1", "1.2.0"))

        assertTrue(DesktopUpdateLogic.matchesChannel("v1.0.0", false, DesktopUpdateChannel.STABLE))
        assertFalse(DesktopUpdateLogic.matchesChannel("v1.0.0-beta.1", true, DesktopUpdateChannel.STABLE))
        assertTrue(DesktopUpdateLogic.matchesChannel("v1.0.0-beta.1", true, DesktopUpdateChannel.BETA))
        assertFalse(DesktopUpdateLogic.matchesChannel("v1.0.0-dev.3", true, DesktopUpdateChannel.BETA))
        assertTrue(DesktopUpdateLogic.matchesChannel("v1.0.0-dev.3", true, DesktopUpdateChannel.DEV))
    }

    @Test
    fun changelogParserCategorizesSections() {
        val sections = DesktopUpdateLogic.parseChangelogSections(
            """
            ## Highlights
            - New OS update banner
            ## Fixes
            - Fixed silent install retry
            ## Features
            - Added channel selector
            """.trimIndent(),
        )
        val byName = sections.associate { it.category to it.items }
        assertEquals(listOf("New OS update banner"), byName["Highlights"])
        assertEquals(listOf("Fixed silent install retry"), byName["Fixes"])
        assertEquals(listOf("Added channel selector"), byName["Features"])
    }

    @Test
    fun snoozeHelperChecksExpiration() {
        assertTrue(DesktopUpdateLogic.isSnoozed(snoozedUntilMs = 2_000L, nowMs = 1_000L))
        assertFalse(DesktopUpdateLogic.isSnoozed(snoozedUntilMs = 1_000L, nowMs = 2_000L))
        assertFalse(DesktopUpdateLogic.isSnoozed(snoozedUntilMs = 0L, nowMs = 1_000L))
    }
}
