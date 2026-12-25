// SPDX-License-Identifier: MIT
package de.faserf.feature.privatedns

import de.faserf.privatedns.AndroidPrivateDnsBackend
import de.faserf.privatedns.InMemoryPrivateDnsPrefs
import de.faserf.privatedns.PrivateDnsApplyResult
import de.faserf.privatedns.PrivateDnsBackend
import de.faserf.privatedns.PrivateDnsController
import de.faserf.privatedns.PrivateDnsElevationTier
import de.faserf.privatedns.PrivateDnsMode
import de.faserf.privatedns.PrivateDnsState
import de.faserf.privatedns.PrivateDnsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateDnsTileControllerTest {
    private class FakePrivateDnsBackend(
        private var mode: PrivateDnsMode = PrivateDnsMode.HOSTNAME,
        private var hostname: String = "dns.example.org",
    ) : PrivateDnsBackend {
        override val packageName: String = "de.faserf.launcher.test"

        override fun readMode(): PrivateDnsMode = mode

        override fun readHostname(): String = hostname

        override fun detectElevationTier(): PrivateDnsElevationTier =
            PrivateDnsElevationTier.WRITE_SECURE_SETTINGS

        override fun writeGlobalSetting(key: String, value: String): Result<Unit> {
            when (key) {
                AndroidPrivateDnsBackend.KEY_MODE -> mode = PrivateDnsMode.fromSetting(value)
                AndroidPrivateDnsBackend.KEY_SPECIFIER -> hostname = value
            }
            return Result.success(Unit)
        }
    }

    private fun createFixture(
        initialMode: PrivateDnsMode = PrivateDnsMode.HOSTNAME,
        initialHostname: String = "dns.example.org",
        tileMode: PrivateDnsTileMode = PrivateDnsTileMode.OFF_ON,
    ): PrivateDnsTileController {
        val backend = FakePrivateDnsBackend(initialMode, initialHostname)
        val store = PrivateDnsStore(InMemoryPrivateDnsPrefs())
        val controller = PrivateDnsController(backend, store)
        val prefs = InMemoryPrivateDnsTilePrefs(tileMode = tileMode)
        return PrivateDnsTileController(controller, prefs)
    }

    @Test
    fun offOnModeRemembersSystemHostnameAcrossToggle() {
        val tile = createFixture(
            initialMode = PrivateDnsMode.HOSTNAME,
            initialHostname = "dns.custom.example",
            tileMode = PrivateDnsTileMode.OFF_ON,
        )

        val offResult = tile.toggleNext() as PrivateDnsApplyResult.Success
        assertEquals(PrivateDnsMode.OFF, offResult.state.mode)
        assertEquals("dns.custom.example", tile.tilePrefs.getLastHostname())

        val onResult = tile.toggleNext() as PrivateDnsApplyResult.Success
        assertEquals(PrivateDnsMode.HOSTNAME, onResult.state.mode)
        assertEquals("dns.custom.example", onResult.state.hostname)
    }

    @Test
    fun offOnAutoCyclesDeterministically() {
        val tile = createFixture(
            initialMode = PrivateDnsMode.OFF,
            initialHostname = "dns.adguard-dns.com",
            tileMode = PrivateDnsTileMode.OFF_ON_AUTO,
        )

        val first = tile.toggleNext() as PrivateDnsApplyResult.Success
        assertEquals(PrivateDnsMode.HOSTNAME, first.state.mode)
        assertEquals("dns.adguard-dns.com", first.state.hostname)

        val second = tile.toggleNext() as PrivateDnsApplyResult.Success
        assertEquals(PrivateDnsMode.OPPORTUNISTIC, second.state.mode)

        val third = tile.toggleNext() as PrivateDnsApplyResult.Success
        assertEquals(PrivateDnsMode.OFF, third.state.mode)
    }

    @Test
    fun cycleAllDelegatesToController() {
        val tile = createFixture(
            initialMode = PrivateDnsMode.OFF,
            initialHostname = "",
            tileMode = PrivateDnsTileMode.CYCLE_ALL,
        )

        val next = tile.toggleNext() as PrivateDnsApplyResult.Success
        assertEquals(PrivateDnsMode.OPPORTUNISTIC, next.state.mode)

        val afterAuto = tile.toggleNext() as PrivateDnsApplyResult.Success
        assertEquals(PrivateDnsMode.HOSTNAME, afterAuto.state.mode)
        assertTrue(afterAuto.state.hostname.isNotBlank())
    }

    @Test
    fun effectiveHostnameFallsBackToEnabledProviderWhenSystemBlank() {
        val tile = createFixture(
            initialMode = PrivateDnsMode.OFF,
            initialHostname = "",
            tileMode = PrivateDnsTileMode.OFF_ON,
        )
        assertEquals("dns.adguard-dns.com", tile.effectiveHostname())
    }

    @Test
    fun resolveIconStateMapsAllModes() {
        val tile = createFixture()
        assertEquals(PrivateDnsIconState.OFF, tile.resolveIconState(PrivateDnsState(PrivateDnsMode.OFF)))
        assertEquals(PrivateDnsIconState.AUTO, tile.resolveIconState(PrivateDnsState(PrivateDnsMode.OPPORTUNISTIC)))
        assertEquals(PrivateDnsIconState.ON, tile.resolveIconState(PrivateDnsState(PrivateDnsMode.HOSTNAME, "dns.quad9.net")))
    }
}
