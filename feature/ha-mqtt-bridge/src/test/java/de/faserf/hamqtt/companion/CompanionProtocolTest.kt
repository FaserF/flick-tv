package de.faserf.hamqtt.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionProtocolTest {
    @Test
    fun webSocketAcceptMatchesRfc6455Vector() {
        val accept = TvCompanionServer.computeWebSocketAccept("dGhlIHNhbXBsZSBub25jZQ==")
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", accept)
    }

    @Test
    fun debloatCatalogProtectsCorePackages() {
        assertFalse(TvDebloatCatalog.isSafeToDisable("android"))
        assertFalse(TvDebloatCatalog.isSafeToDisable("com.android.systemui"))
        assertFalse(TvDebloatCatalog.isSafeToDisable("de.fabiseitz.launcher"))
        assertFalse(TvDebloatCatalog.isSafeToDisable("com.unknown.random"))
        assertTrue(TvDebloatCatalog.isSafeToDisable("com.tcl.bi"))
        assertTrue(TvDebloatCatalog.isSafeToDisable("com.google.android.play.games"))
    }

    @Test
    fun authStoreHashingAndConstantTimeCompare() {
        val h1 = CompanionAuthStore.sha256Hex("secret-token")
        val h2 = CompanionAuthStore.sha256Hex("secret-token")
        val h3 = CompanionAuthStore.sha256Hex("other-token")
        assertEquals(64, h1.length)
        assertTrue(CompanionAuthStore.constantTimeEquals(h1, h2))
        assertFalse(CompanionAuthStore.constantTimeEquals(h1, h3))
    }
}
