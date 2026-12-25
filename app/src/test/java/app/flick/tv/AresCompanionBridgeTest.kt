// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AresCompanionBridgeTest {
    @Test
    fun constantsPointToOfficialAresPackageAndReleases() {
        assertEquals("com.hermesagent.hermes_android", AresCompanionBridge.ARES_PKG)
        assertEquals("com.hermesagent.hermes_android.action.QUICK_CHAT", AresCompanionBridge.ACTION_QUICK_CHAT)
        assertTrue(AresCompanionBridge.RELEASES_URL.startsWith("https://github.com/rusty4444/ares"))
    }
}
