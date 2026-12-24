package de.faserf.desktop

import com.sun.net.httpserver.HttpServer
import de.faserf.cast.dlna.DlnaAvTransportClient
import de.faserf.cast.dlna.DlnaDevice
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.HandoffDeviceCategory
import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.desktop.state.DesktopCastCoordinator
import de.faserf.desktop.state.DesktopCastCoordinator.Companion.InterfaceCandidate
import de.faserf.desktop.state.DesktopHandoffBridge
import de.faserf.desktop.state.DesktopUniversalHandoff
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class DesktopUniversalHandoffTest {
    private fun ipv4(addr: String): Inet4Address = InetAddress.getByName(addr) as Inet4Address

    @Test
    fun resolveLanIpv4SkipsLoopbackLinkLocalAndVirtualInterfaces() {
        val candidates = listOf(
            InterfaceCandidate("lo", "Loopback", isUp = true, isLoopback = true, isVirtual = false, addresses = listOf(ipv4("127.0.0.1"))),
            InterfaceCandidate("docker0", "Docker Bridge", isUp = true, isLoopback = false, isVirtual = false, addresses = listOf(ipv4("172.17.0.1"))),
            InterfaceCandidate("veth123", "Virtual Eth", isUp = true, isLoopback = false, isVirtual = true, addresses = listOf(ipv4("10.0.0.2"))),
            InterfaceCandidate("eth1", "LinkLocalOnly", isUp = true, isLoopback = false, isVirtual = false, addresses = listOf(ipv4("169.254.10.20"))),
            InterfaceCandidate("wlan0", "Wi-Fi", isUp = true, isLoopback = false, isVirtual = false, addresses = listOf(ipv4("192.168.178.42"))),
        )
        val resolved = DesktopCastCoordinator.resolveLanIpv4(candidates)
        assertEquals("192.168.178.42", resolved)
        assertNotEquals("127.0.0.1", resolved)
    }

    @Test
    fun resolveLanIpv4PrefersSiteLocalOverNonSiteLocal() {
        val candidates = listOf(
            InterfaceCandidate("eth0", "WAN", isUp = true, isLoopback = false, isVirtual = false, addresses = listOf(ipv4("198.51.100.10"))),
            InterfaceCandidate("wlan0", "LAN", isUp = true, isLoopback = false, isVirtual = false, addresses = listOf(ipv4("192.168.1.55"))),
        )
        assertEquals("192.168.1.55", DesktopCastCoordinator.resolveLanIpv4(candidates))
    }

    @Test
    fun deduplicatesPhysicalReceiverAndDispatchesAcrossProtocols() = runTest {
        val soapActions = mutableListOf<String>()
        val bridgeBodies = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/upnp/control/avtransport") { ex ->
            soapActions.add(ex.requestHeaders.getFirst("SOAPAction").orEmpty())
            ex.requestBody.readBytes()
            val out = "<ok/>".toByteArray()
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.createContext("/api/v1/handoff") { ex ->
            bridgeBodies.add(ex.requestBody.readBytes().toString(Charsets.UTF_8))
            val out = """{"ok":true,"status":"dispatched"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        server.start()
        val tmpDir = Files.createTempDirectory("cast-handoff-test")
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val soapUrl = "$baseUrl/upnp/control/avtransport"
            var pauseCalls = 0
            val gcLaunched = mutableListOf<String>()

            val cast = DesktopCastCoordinator(receiverId = "win-test", dataDir = tmpDir)
            val handoff = DesktopUniversalHandoff(
                localDeviceId = "win-test",
                localDeviceName = "Test Desktop",
                cast = cast,
                http = OkHttpClient(),
                hubUrlProvider = { baseUrl },
                hubTokenProvider = { "tok" },
                serverAccessProvider = { null },
                onPauseLocalSource = { pauseCalls += 1 },
                dlnaDiscoverer = { emptyList() },
                dlnaClient = DlnaAvTransportClient(OkHttpClient()),
                googleCastLauncher = { host, port, p ->
                    gcLaunched.add("$host:$port:${p.title}")
                    true to "Google Cast launched"
                },
            )

            val gcTv = HandoffTarget("gcast:tv1", "Living Room TV", HandoffProtocol.GOOGLE_CAST, HandoffDeviceCategory.TV_DISPLAY, "192.168.178.90", 8009, true, true)
            val dlnaTv = DlnaDevice("uuid:tv1-dlna", "Living Room TV", "http://192.168.178.90:8080/desc.xml", "192.168.178.90", 8080, avTransportControlUrl = soapUrl)
            val airplayTv = HandoffTarget("airplay:tv1", "Living Room TV", HandoffProtocol.AIRPLAY_2, HandoffDeviceCategory.TV_DISPLAY, "192.168.178.90", null, true, true)

            handoff.seedTargetsForTest(listOf(gcTv), listOf(dlnaTv), listOf(airplayTv), HandoffContentKind.CINEMA_VIDEO)

            val groups = handoff.deviceGroups.value
            assertEquals(1, groups.size)
            assertEquals(HandoffProtocol.GOOGLE_CAST, groups.first().primaryRoute.protocol)
            assertEquals(3, groups.first().routes.size)

            val payload = UniversalHandoffPayload(
                kind = HandoffContentKind.CINEMA_VIDEO,
                title = "Demo Movie",
                streamUrl = "http://192.168.178.10:8096/stream.mp4",
                contentType = "video/mp4",
            )

            val gcRoute = groups.first().routes.first { it.protocol == HandoffProtocol.GOOGLE_CAST }
            assertTrue(handoff.dispatch(gcRoute, payload, "Living Room TV").ok)
            assertEquals(1, gcLaunched.size)
            assertEquals(1, pauseCalls)

            val dlnaRoute = groups.first().routes.first { it.protocol == HandoffProtocol.DLNA_UPNP }
            assertTrue(handoff.dispatch(dlnaRoute, payload, "Living Room TV").ok)
            assertTrue(soapActions.any { it.contains("SetAVTransportURI") })
            assertTrue(soapActions.any { it.contains("Play") })

            val apRoute = groups.first().routes.first { it.protocol == HandoffProtocol.AIRPLAY_2 }
            assertTrue(handoff.dispatch(apRoute, payload, "Living Room TV").ok)
            assertTrue(bridgeBodies.single().contains("airplay_2"))

            handoff.close()
            cast.close()
        } finally {
            server.stop(0)
            tmpDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun bridgeParsesTargetsAndTogetherRoom() {
        val json = JSONObject(
            """
            {
              "targets": [
                {
                  "device_key": "k-1",
                  "name": "Bedroom Speaker",
                  "device_type": "speaker",
                  "room": "Bedroom",
                  "host": "192.168.178.50",
                  "routes": [
                    {"target_id": "ha:media_player.bed", "protocol": "home_assistant", "entity_id": "media_player.bed", "supports_audio": true, "supports_video": false}
                  ]
                }
              ]
            }
            """.trimIndent(),
        )
        val targets = DesktopHandoffBridge.parseBridgeTargets(json)
        assertEquals(1, targets.size)
        assertEquals(HandoffProtocol.HOME_ASSISTANT, targets.first().protocol)
        assertEquals("Bedroom", targets.first().roomName)

        val room = DesktopHandoffBridge.parseTogetherRoom(
            JSONObject("""{"room_id":"ABCD","media_kind":"music","item_id":"t1","position_sec":12.5,"playing":true,"participants":["u1","u2"]}"""),
        )
        assertEquals("ABCD", room?.roomId)
        assertEquals(12_500L, room?.positionMs)
        assertEquals(2, room?.participants?.size)
    }

    @Test
    fun bridgeSendsServerCompliantControlPullAndProximityRuleBodies() = runTest {
        val captured = mutableMapOf<String, String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        listOf("/api/v1/handoff/control", "/api/v1/handoff/pull", "/api/v1/handoff/proximity/rules").forEach { path ->
            server.createContext(path) { ex ->
                captured[path] = ex.requestBody.readBytes().toString(Charsets.UTF_8)
                val out = """{"ok":true}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, out.size.toLong())
                ex.responseBody.use { it.write(out) }
            }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val bridge = DesktopHandoffBridge(OkHttpClient(), { base }, { "tok" }, "win-1", "Desktop") { _, _ -> }

            bridge.controlRemote("gcast:tv1", "seek", 15_000L)
            val seekBody = JSONObject(captured.getValue("/api/v1/handoff/control"))
            assertEquals(15_000L, seekBody.getLong("position_ms"))

            bridge.controlRemote("gcast:tv1", "volume", 60)
            val volBody = JSONObject(captured.getValue("/api/v1/handoff/control"))
            assertEquals(0.6, volBody.getDouble("volume"), 0.001)

            bridge.requestPull("pixel-1")
            val pullBody = JSONObject(captured.getValue("/api/v1/handoff/pull"))
            assertEquals("win-1", pullBody.getString("requester_device_id"))
            assertEquals("pixel-1", pullBody.getString("source_device_id"))

            bridge.setProximityRule("Living Room", "gcast:tv1", true)
            val ruleBody = JSONObject(captured.getValue("/api/v1/handoff/proximity/rules"))
            assertEquals("gcast:tv1", ruleBody.getString("primary_target_id"))
            assertEquals(true, ruleBody.getBoolean("auto_switch"))
        } finally {
            server.stop(0)
        }
    }
}
