// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.notifications

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherNtfyWakeReceiverTest {
    @Test
    fun generatesUniqueHighEntropyConnectorTokens() {
        val first = LauncherNtfyWakeReceiver.generateConnectorToken()
        val second = LauncherNtfyWakeReceiver.generateConnectorToken()
        assertTrue(first.length >= 43)
        assertNotEquals(first, second)
    }

    @Test
    fun constantTimeEqualsMatchesStrictly() {
        val token = LauncherNtfyWakeReceiver.generateConnectorToken()
        assertTrue(LauncherNtfyWakeReceiver.constantTimeEquals(token, token))
        assertFalse(LauncherNtfyWakeReceiver.constantTimeEquals(token, "${token}x"))
        assertFalse(LauncherNtfyWakeReceiver.constantTimeEquals(token, ""))
    }
}
