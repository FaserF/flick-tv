package app.flick.tv.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class TvSsoAuthTest {
    @Test
    fun pairingCodeFormatAndRandomness() {
        val alphabet = Regex("^[A-HJ-NP-Z2-9]{3}-[A-HJ-NP-Z2-9]{3}$")
        val codes = (1..20).map { generateLocalCode() }.toSet()
        assertTrue("Expected varied codes, got $codes", codes.size > 15)
        codes.forEach { assertTrue("Bad format: $it", alphabet.matches(it)) }
    }

    private fun generateLocalCode(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val rnd = java.security.SecureRandom()
        val buf = CharArray(6) { chars[rnd.nextInt(chars.length)] }
        return "${String(buf, 0, 3)}-${String(buf, 3, 3)}"
    }

    @Test
    fun callbackServerValidatesStateAndDeliversCode() {
        val latch = CountDownLatch(1)
        var receivedCode = ""
        val server = TvSsoCallbackServer(
            expectedState = "ABC-234",
            pairingCode = "ABC-234",
            authorizeUrlProvider = { "https://ha.example.com/auth/authorize" },
            onCodeReceived = {
                receivedCode = it
                latch.countDown()
            },
            onTokenSubmitted = { _, _ -> },
        )
        server.use { s ->
            s.start()
            // Wrong state must be rejected with HTTP 400.
            val bad = URL("http://127.0.0.1:${s.port}/callback?code=xyz&state=WRONG").openConnection() as HttpURLConnection
            assertEquals(400, bad.responseCode)
            bad.disconnect()
            assertEquals("", receivedCode)

            // Matching state delivers authorization code cleanly.
            val ok = URL("http://127.0.0.1:${s.port}/callback?code=good_code_123&state=ABC-234").openConnection() as HttpURLConnection
            assertEquals(200, ok.responseCode)
            ok.disconnect()
            assertTrue("Callback did not fire", latch.await(3, TimeUnit.SECONDS))
            assertEquals("good_code_123", receivedCode)
        }
    }

    @Test
    fun parseFormDecodesUrlEncodedValues() {
        val map = TvSsoCallbackServer.parseForm("token=abc%2B123&ha_url=https%3A%2F%2Fha.example.com")
        assertEquals("abc+123", map["token"])
        assertEquals("https://ha.example.com", map["ha_url"])
        assertNotEquals("", map["token"])
    }

    @Test
    fun tokenPostRequiresMatchingState() {
        val latch = CountDownLatch(1)
        var receivedToken = ""
        val server = TvSsoCallbackServer(
            expectedState = "STATE-777",
            pairingCode = "STATE-777",
            authorizeUrlProvider = { "https://ha.example.com/auth/authorize" },
            onCodeReceived = { },
            onTokenSubmitted = { token, _ ->
                receivedToken = token
                latch.countDown()
            },
        )
        server.use { s ->
            s.start()
            val badConn = URL("http://127.0.0.1:${s.port}/token").openConnection() as HttpURLConnection
            badConn.requestMethod = "POST"
            badConn.doOutput = true
            badConn.outputStream.use { it.write("token=abc&state=WRONG".toByteArray(Charsets.UTF_8)) }
            assertEquals(403, badConn.responseCode)
            badConn.disconnect()
            assertEquals("", receivedToken)

            val okConn = URL("http://127.0.0.1:${s.port}/token").openConnection() as HttpURLConnection
            okConn.requestMethod = "POST"
            okConn.doOutput = true
            okConn.outputStream.use { it.write("token=abc123&ha_url=https%3A%2F%2Fha.example.com&state=STATE-777".toByteArray(Charsets.UTF_8)) }
            assertEquals(200, okConn.responseCode)
            okConn.disconnect()
            assertTrue("Token callback did not fire", latch.await(3, TimeUnit.SECONDS))
            assertEquals("abc123", receivedToken)
        }
    }
}
