// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import de.faserf.remotesettings.RemoteDevicePlatform
import de.faserf.remotesettings.RemoteSettingsEntryKind
import de.faserf.remotesettings.RemoteSettingsMutationRequest
import de.faserf.remotesettings.RemoteSettingsPillar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidRemoteSettingsProviderTest {
    @Test
    fun remoteSettingsSchemaContainsAllFivePillars() {
        val pillars = RemoteSettingsPillar.entries.map { it.wireId }.toSet()
        assertEquals(
            setOf("os_settings", "launcher_settings", "in_app_settings", "updates", "about"),
            pillars,
        )
    }

    @Test
    fun mutationRequestCarriesConfirmationFlag() {
        val unconfirmed = RemoteSettingsMutationRequest(
            requestId = "r1",
            targetDeviceId = "tv-1",
            entryId = "os_reboot",
            kind = RemoteSettingsEntryKind.OS_ACTION,
        )
        assertFalse(unconfirmed.confirmed)
        val confirmed = unconfirmed.copy(confirmed = true)
        assertTrue(confirmed.confirmed)
        assertEquals(RemoteDevicePlatform.ANDROID_TV, RemoteDevicePlatform.fromWire("android_tv"))
    }
}
