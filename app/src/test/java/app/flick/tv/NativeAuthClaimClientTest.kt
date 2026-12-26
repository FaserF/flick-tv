// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeAuthClaimClientTest {
    @After
    fun tearDown() {
        NativeAuthClaimClient.clearPendingAuthState()
    }

    @Test
    fun rejectsUnsolicitedStateWhenNoLoginStarted() {
        assertFalse(NativeAuthClaimClient.consumeValidAuthState("anything"))
        assertFalse(NativeAuthClaimClient.consumeValidAuthState(""))
        assertFalse(NativeAuthClaimClient.consumeValidAuthState(null))
    }

    @Test
    fun issuedStateIsSingleUseAndRejectsMismatch() {
        val state = NativeAuthClaimClient.issuePendingAuthState(nowMs = 1_000L)
        assertTrue(state.length >= 24)
        val second = NativeAuthClaimClient.issuePendingAuthState(nowMs = 2_000L)
        assertNotEquals(state, second)

        assertFalse(NativeAuthClaimClient.consumeValidAuthState(state, nowMs = 2_500L))
        assertFalse(NativeAuthClaimClient.consumeValidAuthState("wrong-state", nowMs = 2_500L))
        assertTrue(NativeAuthClaimClient.consumeValidAuthState(second, nowMs = 2_500L))
        assertFalse(NativeAuthClaimClient.consumeValidAuthState(second, nowMs = 2_600L))
    }

    @Test
    fun expiredStateIsRejectedAndCleared() {
        val state = NativeAuthClaimClient.issuePendingAuthState(nowMs = 10_000L)
        val expiredAt = 10_000L + NativeAuthClaimClient.STATE_TTL_MS + 1L
        assertFalse(NativeAuthClaimClient.consumeValidAuthState(state, nowMs = expiredAt))
        assertFalse(NativeAuthClaimClient.consumeValidAuthState(state, nowMs = 10_500L))
    }

    @Test
    fun passDeepLinkValidatesMediaHubUrlAndBearerTransport() {
        assertTrue(PassDeepLinkHandler.isValidMediaHubUrl("https://hub.example.org"))
        assertTrue(PassDeepLinkHandler.isValidMediaHubUrl("http://127.0.0.1:8080"))
        assertFalse(PassDeepLinkHandler.isValidMediaHubUrl(""))
        assertFalse(PassDeepLinkHandler.isValidMediaHubUrl("javascript:alert(1)"))
        assertFalse(PassDeepLinkHandler.isValidMediaHubUrl("https://user:pass@hub.example.org"))
        assertFalse(PassDeepLinkHandler.isValidMediaHubUrl("https://hub.example.org/with space"))

        assertTrue(PassDeepLinkHandler.allowsBearerToken("https://hub.example.org"))
        assertTrue(PassDeepLinkHandler.allowsBearerToken("http://192.168.1.20:8080"))
        assertTrue(PassDeepLinkHandler.allowsBearerToken("http://localhost:8080"))
        assertFalse(PassDeepLinkHandler.allowsBearerToken("http://hub.example.org"))
        assertEquals(false, PassDeepLinkHandler.allowsBearerToken("ftp://hub.example.org"))
    }
}
