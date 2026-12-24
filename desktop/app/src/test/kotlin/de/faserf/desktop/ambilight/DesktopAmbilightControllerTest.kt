// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ambilight

import com.sun.net.httpserver.HttpServer
import de.faserf.ambilight.SpatialHaLightClient
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

class DesktopAmbilightControllerTest {
    @Test
    fun `processes frame and enforces schlafzimmer min brightness`() = runTest {
        val payloads = CopyOnWriteArrayList<JSONObject>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        server.createContext("/") { ex ->
            val raw = ex.requestBody.bufferedReader().readText()
            if (raw.isNotBlank()) payloads.add(JSONObject(raw))
            val out = "[]".toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.start()
        val client = SpatialHaLightClient(authProvider = { "http://127.0.0.1:$port" to "tok" })
        val controller = DesktopAmbilightController(haClient = client)
        try {
            controller.markActiveForTest("light.stehlampe_schlafzimmer")
            controller.markActiveForTest("light.yeelink_bslamp2_22e2_light")
            val darkFrame = CapturedDesktopFrame(IntArray(100) { 0x050505 }, 10, 10)
            val updates = controller.processFrameOnce(darkFrame, nightModeActive = true)
            assertEquals(2, updates)
            payloads.forEach { p ->
                assertTrue("Expected min brightness >= 10, got $p", p.getInt("brightness_pct") >= 10)
            }
        } finally {
            controller.close()
            client.close()
            server.stop(0)
        }
    }
}
