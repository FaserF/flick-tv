// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.omnidesk

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

class OmniDeskClientTest {
    @Test
    fun `dispatches keyboard ambilight logitech and pc commands`() = runTest {
        val seenPaths = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        server.createContext("/") { ex ->
            seenPaths.add(ex.requestURI.path)
            val body = when (ex.requestURI.path) {
                "/api/status" -> JSONObject().put("lighting_mode", "screen_ambilight").put("active_profile", 1).put("polling_hz", 8000)
                "/api/devices" -> "[{\"id\":\"tk75\",\"model_name\":\"GamaKay TK75 HE V2\",\"online\":true,\"has_screen\":true,\"has_hall_effect\":true}]"
                "/api/ambilight/status" -> JSONObject().put("power", true).put("mode", "ambilight").put("desk_glow", true)
                "/api/logitech/status" -> JSONObject().put("name", "MX Master 3").put("online", true).put("battery_pct", 82).put("current_dpi", 1600)
                else -> JSONObject().put("ok", true)
            }.toString().toByteArray(Charsets.UTF_8)
            ex.responseHeaders.set("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val client = OmniDeskClient(baseUrlProvider = { "http://127.0.0.1:$port" })
            val status = client.fetchFullStatus()
            assertTrue(status.daemonOnline)
            assertEquals(OmniDeskLightingMode.SCREEN_AMBILIGHT, status.lightingMode)
            assertEquals(1, status.keyboards.size)
            assertEquals(82, status.logitech.batteryPct)

            assertTrue(client.setLightingSource(OmniDeskLightingMode.AUDIO_RHYTHM))
            assertTrue(client.setMonitorAmbilightPower(true))
            assertTrue(client.pushScreenCard("Test", "Hello"))
            assertTrue(client.setHallEffectConfig(HallEffectConfig(1.2f, true)))
            assertTrue(client.setLogitechDpi(2000))
            assertTrue(client.setPcCaseLight(true, "#38BDF8"))
            assertTrue(seenPaths.containsAll(listOf("/api/lighting/source", "/api/ambilight/power", "/api/screen/card", "/api/he/config", "/api/logitech/dpi", "/api/pc/case_light")))
        } finally {
            server.stop(0)
        }
    }
}
