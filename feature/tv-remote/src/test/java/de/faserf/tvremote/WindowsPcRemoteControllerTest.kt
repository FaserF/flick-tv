// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.tvremote

import de.faserf.remotecontrol.RemoteDeviceClient
import de.faserf.remotecontrol.RemoteError
import de.faserf.remotecontrol.RemoteInputEvent
import de.faserf.tvremote.pc.BannerSeverity
import de.faserf.tvremote.pc.PairedPcEndpoint
import de.faserf.tvremote.pc.PcEndpointStore
import de.faserf.tvremote.pc.WindowsPcRemoteController
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class InMemoryPcEndpointStore(
    initial: List<PairedPcEndpoint> = emptyList(),
    initialSelectedId: String? = null,
) : PcEndpointStore {
    private val items = initial.toMutableList()
    private var selectedId: String? = initialSelectedId

    override fun loadEndpoints(): List<PairedPcEndpoint> = items.toList()

    override fun saveEndpoints(endpoints: List<PairedPcEndpoint>) {
        items.clear()
        items.addAll(endpoints)
    }

    override fun loadSelectedId(): String? = selectedId

    override fun saveSelectedId(id: String?) {
        selectedId = id
    }
}

class WindowsPcRemoteControllerTest {
    private lateinit var server: MockWebServer
    private lateinit var store: InMemoryPcEndpointStore
    private lateinit var controller: WindowsPcRemoteController

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        store = InMemoryPcEndpointStore()
        controller = WindowsPcRemoteController(
            store = store,
            clientFactory = { ep -> RemoteDeviceClient(ep, OkHttpClient()) },
        )
    }

    @After
    fun tearDown() {
        controller.close()
        server.shutdown()
    }

    @Test
    fun pairPersistsTokenLoadsInfoAndVitals() = runTest {
        server.enqueue(MockResponse().setBody("""{"ok":true,"token":"tok-abc"}"""))
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"device_id":"win-1","device_name":"Office PC","device_class":"windows_desktop","protocol_version":2,"capabilities":["remote","shell","files"]}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"ram_percent":51.0,"os_vitals":{"battery_percent":92,"ac_online":true,"total_ram_mb":32768,"used_ram_mb":16711,"active_window_title":"Terminal","focus_assist_busy":true}}""",
            ),
        )
        server.enqueue(MockResponse().setResponseCode(200))

        val result = controller.pair(
            pin = "123456",
            hostOverride = server.hostName,
            portOverride = server.port,
            mcpPortOverride = server.port,
            deviceNameOverride = "Office PC",
        )
        assertTrue(result.isSuccess)
        assertEquals("tok-abc", result.getOrNull())

        val st = controller.state.value
        assertTrue(st.isPaired)
        assertEquals("Office PC", st.selectedEndpoint?.deviceName)
        assertEquals("tok-abc", store.loadEndpoints().single().bearerToken)
        assertEquals(92, st.vitals?.batteryPercent)
        assertEquals(true, st.vitals?.acOnline)
        assertEquals(51.0, st.vitals?.ramPercent ?: 0.0, 0.01)
        assertEquals("Terminal", st.vitals?.activeWindowTitle)
        assertEquals(true, st.vitals?.focusAssistBusy)
        assertTrue(st.mcpStatusText.startsWith("Reachable"))

        val pairReq = server.takeRequest()
        assertEquals("/api/v1/pair", pairReq.path)
        assertEquals("123456", JSONObject(pairReq.body.readUtf8()).getString("pin"))
    }

    @Test
    fun refreshVitalsUpdatesStateFromPairedEndpoint() = runTest {
        seedPairedEndpoint()
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"ram_percent":37.5,"screen_on":true,"os_vitals":{"battery_percent":64,"ac_online":false,"total_ram_mb":16384,"used_ram_mb":6144,"active_window_title":"Browser"}}""",
            ),
        )
        server.enqueue(MockResponse().setResponseCode(200))
        controller.refreshVitals()
        val vitals = controller.state.value.vitals
        assertNotNull(vitals)
        assertEquals(64, vitals?.batteryPercent)
        assertFalse(vitals?.acOnline ?: true)
        assertEquals("Browser", vitals?.activeWindowTitle)
        assertTrue(controller.state.value.mcpStatusText.startsWith("Reachable"))
    }

    @Test
    fun mouseInputSerializesDeltaAndNormalizedCoordinates() = runTest {
        seedPairedEndpoint()
        server.enqueue(MockResponse().setBody("""{"ok":true,"message":"moved"}"""))
        server.enqueue(MockResponse().setBody("""{"ok":true,"message":"clicked"}"""))

        controller.sendInput(RemoteInputEvent.mouseMove(dx = 14, dy = -8))
        val moveReq = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("mouse_move_delta", moveReq.getString("action"))
        assertEquals(14, moveReq.getJSONObject("params").getInt("dx"))
        assertEquals(-8, moveReq.getJSONObject("params").getInt("dy"))

        controller.sendInput(RemoteInputEvent.mouseClick(button = "left", xPct = 0.25, yPct = 0.75))
        val clickReq = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("mouse_click", clickReq.getString("action"))
        assertEquals(0.25, clickReq.getJSONObject("params").getDouble("x_pct"), 0.001)
        assertEquals(0.75, clickReq.getJSONObject("params").getDouble("y_pct"), 0.001)
        assertEquals("clicked", controller.state.value.actionFeedback)
    }

    @Test
    fun runShellRecordsOutputAndHistory() = runTest {
        seedPairedEndpoint()
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"exit_code":0,"stdout":"PSVersion 7.5\n","stderr":"","duration_ms":42}""",
            ),
        )

        controller.runShell("Get-Host", shell = "powershell")
        val last = controller.state.value.lastShellResult
        assertNotNull(last)
        assertEquals(0, last?.exitCode)
        assertEquals("PSVersion 7.5\n", last?.stdout)
        assertEquals(1, controller.state.value.shellHistory.size)

        val body = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("Get-Host", body.getString("command"))
        assertEquals("powershell", body.getString("shell"))
    }

    @Test
    fun tier2ApprovalRequiredMapsToWarningBanner() = runTest {
        seedPairedEndpoint()
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setBody(
                    """{"error":"Telegram approval required","status":"TELEGRAM_APPROVAL_REQUIRED","tier":"tier_2_privileged","telegram_approval_required":true}""",
                ),
        )

        controller.runShell("Stop-Computer", shell = "powershell")
        val st = controller.state.value
        assertTrue(st.lastError is RemoteError.ApprovalRequired)
        val banner = st.banner
        assertNotNull(banner)
        assertEquals(BannerSeverity.WARNING, banner?.severity)
        assertTrue(banner?.isApprovalRequired == true)
        assertTrue(banner?.message?.contains("Tier 2") == true)
        assertTrue(banner?.message?.contains("Telegram") == true)
    }

    @Test
    fun killSwitchAndUnauthorizedMapToExplicitErrorBanners() = runTest {
        seedPairedEndpoint()
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setBody("""{"error":"Halted","status":"KILL_SWITCH_ACTIVE","kill_switch_active":true}"""),
        )
        controller.systemAction("lock")
        assertTrue(controller.state.value.banner?.isKillSwitch == true)
        assertEquals(BannerSeverity.ERROR, controller.state.value.banner?.severity)

        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"error":"Invalid bearer token"}"""),
        )
        controller.listWindows()
        assertTrue(controller.state.value.banner?.isUnauthorized == true)
        assertEquals(BannerSeverity.ERROR, controller.state.value.banner?.severity)
    }

    private fun seedPairedEndpoint() {
        val ep = PairedPcEndpoint(
            id = "test-pc",
            deviceName = "Lab PC",
            host = server.hostName,
            port = server.port,
            mcpPort = server.port,
            bearerToken = "seeded-token",
        )
        controller.saveEndpoint(ep, select = true)
    }
}
