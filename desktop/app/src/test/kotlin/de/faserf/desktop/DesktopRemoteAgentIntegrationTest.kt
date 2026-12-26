// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.desktop.companion.DesktopCompanionServer
import de.faserf.desktop.remote.ApprovalMode
import de.faserf.desktop.remote.RemoteCompanionBridge
import de.faserf.desktop.remote.RemoteTier
import de.faserf.desktop.state.DesktopRemoteAgentController
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DesktopRemoteAgentIntegrationTest {
    @get:Rule
    val tempDir = TemporaryFolder()

    @Test
    fun `preset defaults match contract and persist without exposing raw token in snapshot`() {
        val minDir = tempDir.newFolder("min").toPath()
        val defDir = tempDir.newFolder("def").toPath()
        val faserfDir = tempDir.newFolder("faserf").toPath()

        DesktopRemoteAgentController(dataDir = minDir, initialPreset = "minimal_standalone", requestedPortOverride = freePort()).use { min ->
            val snap = min.state.value
            assertFalse(snap.enabled)
            assertFalse(snap.policy.tier2.enabled)
            assertEquals(ApprovalMode.DISABLED, snap.policy.tier2.approvalMode)
        }
        DesktopRemoteAgentController(dataDir = defDir, initialPreset = "default", requestedPortOverride = freePort()).use { def ->
            val snap = def.state.value
            assertTrue(snap.enabled)
            assertEquals(ApprovalMode.LOCAL_PROMPT, snap.policy.tier2.approvalMode)
            assertEquals(8, snap.tokenFingerprint.length)
            val persistedText = Files.readString(defDir.resolve(DesktopRemoteAgentController.CONFIG_FILE_NAME), StandardCharsets.UTF_8)
            val rawToken = JSONObject(persistedText).getString("token")
            assertFalse(snap.toString().contains(rawToken))
        }
        DesktopRemoteAgentController(dataDir = faserfDir, initialPreset = "faserf_default", requestedPortOverride = freePort()).use { faserf ->
            val snap = faserf.state.value
            assertTrue(snap.enabled)
            assertEquals(ApprovalMode.PAIRED_TOKEN, snap.policy.tier2.approvalMode)
            faserf.setTierMode(RemoteTier.TIER_2_PRIVILEGED, ApprovalMode.TELEGRAM_APPROVAL)
            assertEquals(ApprovalMode.TELEGRAM_APPROVAL, faserf.state.value.policy.tier2.approvalMode)
        }
        DesktopRemoteAgentController(dataDir = faserfDir, initialPreset = "default").use { reloaded ->
            assertEquals(ApprovalMode.TELEGRAM_APPROVAL, reloaded.state.value.policy.tier2.approvalMode)
        }
    }

    @Test
    fun `companion mounts mcp remote rest ws and accepts both pairing and remote agent tokens`() {
        val dataDir = tempDir.newFolder("agent").toPath()
        val mcpPort = freePort()
        val compPort = freePort()
        val agent = DesktopRemoteAgentController(
            dataDir = dataDir,
            initialPreset = "faserf_default",
            companionPort = compPort,
            requestedPortOverride = mcpPort,
            host = "127.0.0.1",
        )
        val companion = DesktopCompanionServer(
            port = compPort,
            deviceId = "win-integ-1",
            deviceName = "Integ PC",
            remoteAgentProvider = { agent },
        )
        val pin = companion.rotatePin()
        agent.start()
        companion.start()
        try {
            val agentToken = JSONObject(
                Files.readString(dataDir.resolve(DesktopRemoteAgentController.CONFIG_FILE_NAME), StandardCharsets.UTF_8),
            ).getString("token")

            val infoResp = httpRequest("GET", "http://127.0.0.1:$compPort/api/v1/info")
            assertEquals(200, infoResp.first)
            val info = JSONObject(infoResp.second)
            val caps = info.getJSONArray("capabilities").let { arr -> (0 until arr.length()).map { arr.getString(it) } }
            assertTrue(caps.containsAll(listOf("mcp", "remote_agent", "remote_shell", "remote_files", "remote_windows")))
            assertEquals(mcpPort, info.getInt("mcp_port"))
            assertEquals("PAIRED_TOKEN", info.getString("policy_tier2_mode"))
            assertTrue(info.getString("mcp_url").endsWith(":$mcpPort/mcp"))

            val pairResp = httpRequest("POST", "http://127.0.0.1:$compPort/api/v1/pair", body = JSONObject().put("pin", pin).toString())
            assertEquals(200, pairResp.first)
            val pairToken = JSONObject(pairResp.second).getString("token")

            val healthResp = httpRequest("GET", "http://127.0.0.1:$compPort/mcp/health")
            assertEquals(200, healthResp.first)
            assertTrue(JSONObject(healthResp.second).getBoolean("ok"))

            val unauthMcp = httpRequest("POST", "http://127.0.0.1:$compPort/mcp", body = """{"jsonrpc":"2.0","id":1,"method":"ping"}""")
            assertEquals(401, unauthMcp.first)

            val initBody = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "initialize").toString()
            val mcpWithAgentTok = httpRequest("POST", "http://127.0.0.1:$compPort/mcp", bearer = agentToken, body = initBody)
            assertEquals(200, mcpWithAgentTok.first)
            assertEquals("2025-03-26", JSONObject(mcpWithAgentTok.second).getJSONObject("result").getString("protocolVersion"))

            val listToolsBody = JSONObject().put("jsonrpc", "2.0").put("id", 2).put("method", "tools/list").toString()
            val mcpWithPairTok = httpRequest("POST", "http://127.0.0.1:$compPort/mcp", bearer = pairToken, body = listToolsBody)
            assertEquals(200, mcpWithPairTok.first)
            assertTrue(JSONObject(mcpWithPairTok.second).getJSONObject("result").getJSONArray("tools").length() >= 15)

            val procResp = httpRequest("GET", "http://127.0.0.1:$compPort/api/v1/remote/processes", bearer = agentToken)
            assertEquals(200, procResp.first)
            assertTrue(JSONObject(procResp.second).getBoolean("ok"))

            val legacyInputBlocked = httpRequest(
                "POST",
                "http://127.0.0.1:$compPort/api/v1/remote/input",
                bearer = pairToken,
                body = """{"action":"mouse_click","params":{"button":"left"}}""",
            )
            assertEquals(403, legacyInputBlocked.first)

            val auditResp = httpRequest("GET", "http://127.0.0.1:$compPort/api/v1/remote/audit", bearer = pairToken)
            assertEquals(200, auditResp.first)
            assertTrue(JSONObject(auditResp.second).getJSONArray("payload").length() >= 1)

            val policyResp = httpRequest(
                "POST",
                "http://127.0.0.1:$compPort/api/v1/remote/policy",
                bearer = agentToken,
                body = JSONObject().put("tier2", JSONObject().put("enabled", true).put("approvalMode", "TELEGRAM_APPROVAL")).toString(),
            )
            assertEquals(200, policyResp.first)
            assertEquals(ApprovalMode.TELEGRAM_APPROVAL, agent.state.value.policy.tier2.approvalMode)

            val blockedSys = httpRequest("POST", "http://127.0.0.1:$compPort/api/v1/system/lock", bearer = pairToken, body = "{}")
            assertEquals(403, blockedSys.first)

            verifyWebSocketPing(compPort, agentToken)
            verifyWebSocketUnauthorized(compPort)

            val oldFp = agent.state.value.tokenFingerprint
            val rotated = agent.rotateToken()
            assertNotEquals(oldFp, rotated.tokenFingerprint)
            assertFalse(agent.verifyBearerToken(agentToken))
            val unauthAfterRotate = httpRequest("GET", "http://127.0.0.1:$compPort/api/v1/remote/processes", bearer = agentToken)
            assertEquals(401, unauthAfterRotate.first)
        } finally {
            companion.stop()
            agent.close()
        }
    }

    @Test
    fun `occupied mcp port falls back gracefully while companion mcp continues serving`() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { blocker ->
            val occupiedPort = blocker.localPort
            val compPort = freePort()
            val dataDir = tempDir.newFolder("occupied").toPath()
            val agent = DesktopRemoteAgentController(
                dataDir = dataDir,
                initialPreset = "faserf_default",
                companionPort = compPort,
                requestedPortOverride = occupiedPort,
                host = "127.0.0.1",
            )
            val companion = DesktopCompanionServer(
                port = compPort,
                deviceId = "win-integ-2",
                deviceName = "Integ Fallback",
                remoteAgentProvider = { agent },
            )
            val snap = agent.start()
            companion.start()
            try {
                assertTrue(snap.running)
                assertFalse(snap.mcpBound)
                assertNotNull(snap.mcpBindError)
                assertTrue(snap.companionMcpUrl.endsWith(":$compPort/mcp"))

                val agentToken = JSONObject(
                    Files.readString(dataDir.resolve(DesktopRemoteAgentController.CONFIG_FILE_NAME), StandardCharsets.UTF_8),
                ).getString("token")
                val ping = httpRequest(
                    "POST",
                    "http://127.0.0.1:$compPort/mcp",
                    bearer = agentToken,
                    body = """{"jsonrpc":"2.0","id":1,"method":"ping"}""",
                )
                assertEquals(200, ping.first)
                assertTrue(JSONObject(ping.second).has("result"))
            } finally {
                companion.stop()
                agent.close()
            }
        }
    }

    @Test
    fun `kill switch denies tool execution and local prompt supports approve and deny`() {
        val dataDir = tempDir.newFolder("policy").toPath()
        val exec = Executors.newSingleThreadExecutor()
        DesktopRemoteAgentController(
            dataDir = dataDir,
            initialPreset = "default",
            requestedPortOverride = freePort(),
            host = "127.0.0.1",
            approvalTimeoutMs = 5_000L,
        ).use { agent ->
            agent.start()
            agent.setEnabled(false)
            val killed = agent.executor.execute("Process-List-Tool", caller = "test")
            assertFalse(killed.ok)
            assertTrue(killed.error.orEmpty().contains("kill_switch_disabled"))

            agent.setEnabled(true)
            agent.setTierMode(RemoteTier.TIER_0_READ, ApprovalMode.LOCAL_PROMPT)

            val approveFuture = exec.submit<Boolean> {
                agent.executor.execute("Process-List-Tool", caller = "test-approve").ok
            }
            waitForPending(agent)
            assertTrue(agent.approvePending())
            assertTrue(approveFuture.get(3, TimeUnit.SECONDS))

            val denyFuture = exec.submit<Boolean> {
                agent.executor.execute("Process-List-Tool", caller = "test-deny").ok
            }
            waitForPending(agent)
            assertTrue(agent.denyPending())
            assertFalse(denyFuture.get(3, TimeUnit.SECONDS))
        }
        exec.shutdownNow()
    }

    private fun waitForPending(agent: DesktopRemoteAgentController) {
        val deadline = System.currentTimeMillis() + 2_000L
        while (agent.state.value.pendingApproval == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(15)
        }
        assertNotNull("Expected pending approval prompt", agent.state.value.pendingApproval)
    }

    private fun verifyWebSocketPing(port: Int, token: String) {
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 3_000
            val key = Base64.getEncoder().encodeToString("0123456789abcdef".toByteArray(StandardCharsets.US_ASCII))
            val req = "GET /ws/remote HTTP/1.1\r\n" +
                "Host: 127.0.0.1:$port\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Key: $key\r\n" +
                "Sec-WebSocket-Version: 13\r\n" +
                "Authorization: Bearer $token\r\n\r\n"
            socket.getOutputStream().write(req.toByteArray(StandardCharsets.US_ASCII))
            socket.getOutputStream().flush()
            val statusHeader = readUntilDoubleCrlf(socket.getInputStream())
            assertTrue("Expected 101 handshake, got: $statusHeader", statusHeader.startsWith("HTTP/1.1 101"))
            val expectedAccept = RemoteCompanionBridge.computeWsAcceptKey(key)
            assertTrue(statusHeader.contains("Sec-WebSocket-Accept: $expectedAccept"))

            val pingFrame = RemoteCompanionBridge.buildWsTextFrame("""{"type":"ping"}""")
            socket.getOutputStream().write(pingFrame)
            socket.getOutputStream().flush()
            var pongReceived = false
            repeat(3) {
                if (!pongReceived) {
                    val reply = RemoteCompanionBridge.readWsTextFrame(socket.getInputStream())
                    assertNotNull(reply)
                    val type = JSONObject(reply!!).getString("type")
                    if (type == "pong") {
                        pongReceived = true
                    } else {
                        assertEquals("frame", type)
                    }
                }
            }
            assertTrue("Expected pong reply after ping", pongReceived)
        }
    }

    private fun verifyWebSocketUnauthorized(port: Int) {
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 3_000
            val key = Base64.getEncoder().encodeToString("fedcba9876543210".toByteArray(StandardCharsets.US_ASCII))
            val req = "GET /ws/remote HTTP/1.1\r\n" +
                "Host: 127.0.0.1:$port\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Key: $key\r\n" +
                "Sec-WebSocket-Version: 13\r\n\r\n"
            socket.getOutputStream().write(req.toByteArray(StandardCharsets.US_ASCII))
            socket.getOutputStream().flush()
            val statusHeader = readUntilDoubleCrlf(socket.getInputStream())
            assertTrue("Expected 401 unauthorized, got: $statusHeader", statusHeader.startsWith("HTTP/1.1 401"))
        }
    }

    private fun readUntilDoubleCrlf(input: java.io.InputStream): String {
        val sb = StringBuilder()
        while (sb.length < 4096) {
            val b = input.read()
            if (b < 0) break
            sb.append(b.toChar())
            if (sb.endsWith("\r\n\r\n")) break
        }
        return sb.toString()
    }

    private fun httpRequest(
        method: String,
        url: String,
        bearer: String? = null,
        body: String? = null,
    ): Pair<Int, String> {
        val conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 3_000
            readTimeout = 3_000
            if (!bearer.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $bearer")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        if (body != null) {
            conn.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
        return code to text
    }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }
}
