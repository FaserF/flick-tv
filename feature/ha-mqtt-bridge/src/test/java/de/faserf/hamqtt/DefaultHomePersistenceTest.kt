// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultHomePersistenceTest {

    @Test
    fun resolveDefaultHomeCommands_buildsRoleAndSetHomeActivity() {
        val cmds = DefaultHomePersistence.resolveDefaultHomeCommands("app.flick.tv")
        assertEquals(
            listOf(
                "cmd role add-role-holder --user 0 android.app.role.HOME app.flick.tv",
                "cmd package set-home-activity --user 0 app.flick.tv/app.flick.tv.MainActivity",
            ),
            cmds,
        )
    }

    @Test
    fun resolveDefaultHomeCommands_blankPackageReturnsEmpty() {
        assertTrue(DefaultHomePersistence.resolveDefaultHomeCommands("   ").isEmpty())
    }

    @Test
    fun shouldAttemptAutoRestore_enforcesTvConfiguredAndCooldown() {
        assertTrue(
            DefaultHomePersistence.shouldAttemptAutoRestore(
                isTv = true,
                wasConfigured = true,
                currentlyDefault = false,
                nowMs = 100_000L,
                lastAttemptMs = 0L,
            ),
        )
        assertFalse(
            DefaultHomePersistence.shouldAttemptAutoRestore(
                isTv = false,
                wasConfigured = true,
                currentlyDefault = false,
                nowMs = 100_000L,
                lastAttemptMs = 0L,
            ),
        )
        assertFalse(
            DefaultHomePersistence.shouldAttemptAutoRestore(
                isTv = true,
                wasConfigured = false,
                currentlyDefault = false,
                nowMs = 100_000L,
                lastAttemptMs = 0L,
            ),
        )
        assertFalse(
            DefaultHomePersistence.shouldAttemptAutoRestore(
                isTv = true,
                wasConfigured = true,
                currentlyDefault = true,
                nowMs = 100_000L,
                lastAttemptMs = 0L,
            ),
        )
        assertFalse(
            DefaultHomePersistence.shouldAttemptAutoRestore(
                isTv = true,
                wasConfigured = true,
                currentlyDefault = false,
                nowMs = 100_000L,
                lastAttemptMs = 80_000L,
            ),
        )
    }
}
