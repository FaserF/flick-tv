package de.faserf.desktop.companion

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URI

class DesktopCompanionTest {
    @Test
    fun `info pair and authorized updates work`() {
        val freePort = ServerSocket(0).use { it.localPort }
        val srv = DesktopCompanionServer(
            port = freePort,
            deviceId = "win-test-1",
            deviceName = "Test PC",
            onUpdatesQuery = {
                JSONArray().put(
                    JSONObject()
                        .put("id", "windows_desktop")
                        .put("name", "Smart Home Launcher Desktop")
                        .put("source", "github")
                        .put("installed_version", "8.6.0")
                        .put("latest_version", "8.6.1"),
                )
            },
        )
        val pin = srv.rotatePin()
        srv.start()
        try {
            val infoConn = URI("http://127.0.0.1:$freePort/api/v1/info").toURL().openConnection() as HttpURLConnection
            val info = JSONObject(infoConn.inputStream.bufferedReader().readText())
            assertEquals("windows_desktop", info.getString("device_class"))
            assertEquals(2, info.getInt("protocol_version"))

            val pairConn = (URI("http://127.0.0.1:$freePort/api/v1/pair").toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            pairConn.outputStream.use { it.write(JSONObject().put("pin", pin).toString().toByteArray()) }
            val pairResp = JSONObject(pairConn.inputStream.bufferedReader().readText())
            assertTrue(pairResp.getBoolean("ok"))
            val token = pairResp.getString("token")

            val updConn = (URI("http://127.0.0.1:$freePort/api/v1/updates").toURL().openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $token")
            }
            val updResp = JSONObject(updConn.inputStream.bufferedReader().readText())
            assertEquals(1, updResp.getJSONArray("updates").length())

            val caps = info.getJSONArray("capabilities").let { arr -> (0 until arr.length()).map { arr.getString(it) } }
            assertTrue(caps.contains("omnidesk"))
            assertTrue(caps.contains("ambilight"))

            val unauthOmni = URI("http://127.0.0.1:$freePort/api/v1/omnidesk/status").toURL().openConnection() as HttpURLConnection
            assertEquals(401, unauthOmni.responseCode)

            val omniConn = (URI("http://127.0.0.1:$freePort/api/v1/omnidesk/status").toURL().openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $token")
            }
            assertEquals(200, omniConn.responseCode)

            val vitalsConn = (URI("http://127.0.0.1:$freePort/api/v1/vitals").toURL().openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $token")
            }
            val vitals = JSONObject(vitalsConn.inputStream.bufferedReader().readText())
            assertTrue(vitals.has("os_vitals"))

            val permConn = (URI("http://127.0.0.1:$freePort/api/v1/permissions").toURL().openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $token")
            }
            val perms = JSONObject(permConn.inputStream.bufferedReader().readText())
            assertTrue(perms.getJSONArray("checks").length() >= 9)

            val blockedSys = (URI("http://127.0.0.1:$freePort/api/v1/system/lock").toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Content-Type", "application/json")
            }
            blockedSys.outputStream.use { it.write("{}".toByteArray()) }
            assertEquals(403, blockedSys.responseCode)
        } finally {
            srv.stop()
        }
    }

    @Test
    fun `system action succeeds when telegram approval passed`() {
        val freePort = ServerSocket(0).use { it.localPort }
        val srv = DesktopCompanionServer(
            port = freePort,
            deviceId = "win-test-2",
            deviceName = "Test PC",
            onSystemAction = { action, _ -> JSONObject().put("ok", true).put("action", action) },
            approvalTokenVerifier = { it == "tg-approved-token-1" },
        )
        val pin = srv.rotatePin()
        srv.start()
        try {
            val pairConn = (URI("http://127.0.0.1:$freePort/api/v1/pair").toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            pairConn.outputStream.use { it.write(JSONObject().put("pin", pin).toString().toByteArray()) }
            val token = JSONObject(pairConn.inputStream.bufferedReader().readText()).getString("token")

            val spoofedSys = (URI("http://127.0.0.1:$freePort/api/v1/system/play_pause").toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Content-Type", "application/json")
            }
            spoofedSys.outputStream.use { it.write("""{"telegram_approved":true}""".toByteArray()) }
            assertEquals(403, spoofedSys.responseCode)

            val okSys = (URI("http://127.0.0.1:$freePort/api/v1/system/play_pause").toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Content-Type", "application/json")
            }
            okSys.outputStream.use { it.write("""{"approval_token":"tg-approved-token-1"}""".toByteArray()) }
            assertEquals(200, okSys.responseCode)
        } finally {
            srv.stop()
        }
    }
}
