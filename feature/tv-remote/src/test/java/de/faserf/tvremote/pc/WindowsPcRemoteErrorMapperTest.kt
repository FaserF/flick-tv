// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.tvremote.pc

import de.faserf.remotecontrol.ApprovalMode
import de.faserf.remotecontrol.RemoteError
import de.faserf.remotecontrol.RemoteTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsPcRemoteErrorMapperTest {
    @Test
    fun approvalRequiredMapsTierAndMode() {
        val banner = mapRemoteErrorToBanner(
            RemoteError.ApprovalRequired(
                tier = RemoteTier.TIER_2_PRIVILEGED,
                mode = ApprovalMode.TELEGRAM_APPROVAL,
            ),
            "Shutdown",
        )
        assertEquals(BannerSeverity.WARNING, banner.severity)
        assertTrue(banner.isApprovalRequired)
        assertTrue(banner.title.contains("Shutdown"))
        assertTrue(banner.message.contains("Tier 2"))
        assertTrue(banner.message.contains("Telegram"))
    }

    @Test
    fun killSwitchAndUnauthorizedSetDedicatedFlags() {
        val ks = mapRemoteErrorToBanner(RemoteError.KillSwitchActive(), "Shell")
        assertEquals(BannerSeverity.ERROR, ks.severity)
        assertTrue(ks.isKillSwitch)
        assertFalse(ks.isUnauthorized)

        val unauth = mapRemoteErrorToBanner(RemoteError.Unauthorized(), "Apps")
        assertEquals(BannerSeverity.ERROR, unauth.severity)
        assertTrue(unauth.isUnauthorized)
        assertFalse(unauth.isKillSwitch)
    }

    @Test
    fun networkAndBadResponseFormatDetails() {
        val blankNet = mapRemoteErrorToBanner(RemoteError.NetworkError(""), "Ping")
        assertTrue(blankNet.message.contains("Windows PC Companion"))

        val bad = mapRemoteErrorToBanner(RemoteError.BadResponse(503, "Busy"), "Restart")
        assertTrue(bad.message.contains("503"))
        assertTrue(bad.message.contains("Busy"))
    }
}
