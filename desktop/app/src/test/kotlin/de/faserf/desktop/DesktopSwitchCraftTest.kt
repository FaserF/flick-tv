// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import com.sun.net.httpserver.HttpServer
import de.faserf.desktop.secrets.DesktopPluginSecretVault
import de.faserf.desktop.secrets.InMemorySecretStore
import de.faserf.desktop.state.DesktopPluginHost
import de.faserf.desktop.state.DesktopPluginV2Support
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.desktop.state.DesktopSwitchCraftController
import de.faserf.desktop.windows.CommandExecutionResult
import de.faserf.desktop.windows.DetectionRule
import de.faserf.desktop.windows.FileInspectionProvider
import de.faserf.desktop.windows.PackagingResult
import de.faserf.desktop.windows.SapPackageCommand
import de.faserf.desktop.windows.WindowsCommandRunner
import de.faserf.desktop.windows.WindowsPackagingBridge
import de.faserf.desktop.windows.WindowsRegistry
import de.faserf.desktop.windows.WindowsRegistryLookup
import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.PluginAvailability
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginKind
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginPlatform
import de.faserf.plugin.PluginPlatformMode
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopSwitchCraftTest {
    private class FakeRunner(private val exitCode: Int = 0, private val stdout: String = "ok") : WindowsCommandRunner {
        val commands = mutableListOf<List<String>>()
        override fun run(command: List<String>, timeoutMillis: Long): CommandExecutionResult {
            commands.add(command)
            return CommandExecutionResult(exitCode = exitCode, stdout = stdout, stderr = "")
        }
    }

    private class FakeRegistry(
        private val strings: Map<Triple<WindowsRegistry.Root, String, String>, String> = emptyMap(),
    ) : WindowsRegistryLookup {
        override fun exists(root: WindowsRegistry.Root, key: String, value: String): Boolean =
            strings.containsKey(Triple(root, key, value))
        override fun string(root: WindowsRegistry.Root, key: String, value: String): String? =
            strings[Triple(root, key, value)]
        override fun dword(root: WindowsRegistry.Root, key: String, value: String): Long? = null
    }

    private class FakeFiles(private val versions: Map<String, String> = emptyMap()) : FileInspectionProvider {
        override fun exists(path: String): Boolean = versions.containsKey(path)
        override fun fileVersion(path: String): String? = versions[path]
    }

    @Test
    fun nonWindowsBridgeGuardReturnsUnsupportedPlatform() {
        val controller = DesktopSwitchCraftController(
            bridge = WindowsPackagingBridge(FakeRunner(), FakeRegistry(), FakeFiles(), isWindows = false),
        )
        assertTrue(controller.evaluateDetectionRule(DetectionRule.FileDetectionRule("C:\\app.exe")) is PackagingResult.UnsupportedPlatform)
        assertTrue(controller.wingetList() is PackagingResult.UnsupportedPlatform)
        assertTrue(controller.discoverHelpSwitches("C:\\setup.exe") is PackagingResult.UnsupportedPlatform)
        val relayRes = controller.handleRelayAction("winget_list", JSONObject())
        assertFalse(relayRes.getBoolean("ok"))
        assertTrue(relayRes.optBoolean("unsupported_platform"))
    }

    @Test
    fun detectionRulesEvaluateFileRegistryAndMsiOnWindows() {
        val guid = "{12345678-1234-1234-1234-1234567890AB}"
        val regKey = "SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\$guid"
        val controller = DesktopSwitchCraftController(
            bridge = WindowsPackagingBridge(
                FakeRunner(),
                FakeRegistry(
                    mapOf(
                        Triple(WindowsRegistry.Root.LOCAL_MACHINE, regKey, "DisplayName") to "Demo App",
                        Triple(WindowsRegistry.Root.LOCAL_MACHINE, "SOFTWARE\\Demo", "Version") to "2.5.0",
                    ),
                ),
                FakeFiles(mapOf("C:\\Program Files\\Demo\\demo.exe" to "2.4.0")),
                isWindows = true,
            ),
        )
        val fileRes = controller.handleRelayAction("detect", JSONObject().put("type", "file").put("path", "C:\\Program Files\\Demo\\demo.exe").put("min_version", "2.0.0"))
        assertTrue(fileRes.getBoolean("ok"))
        assertTrue(fileRes.getJSONObject("result").getBoolean("detected"))

        val regRes = controller.handleRelayAction(
            "detection_rule",
            JSONObject().put("type", "registry").put("root", "HKLM").put("key_path", "SOFTWARE\\Demo").put("value_name", "Version").put("expected_value", "2.5.0"),
        )
        assertTrue(regRes.getBoolean("ok"))
        assertTrue(regRes.getJSONObject("result").getBoolean("detected"))

        val msiRes = controller.handleRelayAction("detect", JSONObject().put("type", "msi").put("product_code", guid))
        assertTrue(msiRes.getBoolean("ok"))
        assertTrue(msiRes.getJSONObject("result").getBoolean("detected"))
        assertEquals("Demo App", msiRes.getJSONObject("result").getString("observed_value"))
    }

    @Test
    fun canonicalEightRelayActionsAndAllThreeSapModesWork() {
        val runner = FakeRunner(stdout = "ok")
        val controller = DesktopSwitchCraftController(
            bridge = WindowsPackagingBridge(
                commandRunner = runner,
                fileInspector = FakeFiles(mapOf("C:\\demo.exe" to "1.0.0")),
                isWindows = true,
            ),
        )
        val payloads = mapOf(
            "detect" to JSONObject().put("type", "file").put("path", "C:\\demo.exe"),
            "sign" to JSONObject().put("script_path", "C:\\install.ps1").put("cert_thumbprint", "0123456789ABCDEF0123456789ABCDEF01234567"),
            "winget_install" to JSONObject().put("id", "7zip.7zip"),
            "winget_list" to JSONObject().put("query", "7zip"),
            "winget_validate" to JSONObject().put("manifest_dir", "C:\\manifests"),
            "brute_force_help" to JSONObject().put("executable_path", "C:\\setup.exe"),
            "launch_sandbox" to JSONObject().put("path", "C:\\test.wsb"),
            "sap_admin" to JSONObject().put("mode", "SingleFileInstaller").put("source_server_dir", "C:\\SAP\\Src").put("output_path", "C:\\SAP\\Out.exe").put("packages", JSONArray().put("SAPGUI")),
        )
        for (canonical in DesktopSwitchCraftController.CANONICAL_RELAY_ACTIONS) {
            val res = controller.handleRelayAction(canonical, payloads.getValue(canonical))
            assertFalse(res.optString("error").startsWith("Unknown switchcraft action"), "Action $canonical should be recognized")
            assertEquals(canonical, res.getString("action"))
            assertTrue(res.getBoolean("ok"), "Action $canonical failed: $res")
        }

        val single = controller.handleRelayAction("sap_admin", JSONObject().put("mode", "SingleFileInstaller").put("source_server_dir", "C:\\S").put("output_path", "C:\\O.exe").put("dry_run", true))
        val merge = controller.handleRelayAction("sap_admin", JSONObject().put("mode", "MergeUpdates").put("source_update_dir", "C:\\U").put("target_server_dir", "C:\\T").put("dry_run", true))
        val list = controller.handleRelayAction("sap_admin", JSONObject().put("mode", "ListPackages").put("server_dir", "C:\\S").put("dry_run", true))
        assertTrue(single.getBoolean("ok") && single.getJSONArray("args").length() > 1)
        assertTrue(merge.getBoolean("ok") && merge.getJSONArray("args").length() > 1)
        assertTrue(list.getBoolean("ok") && list.getJSONArray("args").length() > 1)

        val expectedMerge = WindowsPackagingBridge.buildNwSapSetupAdminArgs(command = SapPackageCommand.MergeUpdates("C:\\U", "C:\\T"))
        assertEquals(expectedMerge, (0 until merge.getJSONArray("args").length()).map { merge.getJSONArray("args").getString(it) })
        assertFalse(controller.handleRelayAction("nope", JSONObject()).getBoolean("ok"))
    }

    @Test
    fun wsbGenerationWriteAndHelpProbeWorkCrossPlatform() {
        val tempDir = Files.createTempDirectory("shl-switchcraft-test")
        try {
            val controller = DesktopSwitchCraftController(bridge = WindowsPackagingBridge(commandRunner = FakeRunner(stdout = "found"), isWindows = true))
            val buildRes = controller.handleRelayAction(
                "build_wsb",
                JSONObject().put("networking", true).put("memory_in_mb", 4096).put("logon_command", "cmd /c echo A&B")
                    .put("mapped_folders", JSONArray().put(JSONObject().put("host_folder", "C:\\Tools").put("read_only", true))),
            )
            assertTrue(buildRes.getBoolean("ok"))
            val xml = buildRes.getString("xml")
            assertTrue(xml.contains("<Networking>Enable</Networking>") && xml.contains("<MemoryInMB>4096</MemoryInMB>") && xml.contains("A&amp;B"))

            val wsbPath = tempDir.resolve("sandbox.wsb")
            assertTrue(controller.handleRelayAction("write_wsb", JSONObject().put("path", wsbPath.toString()).put("networking", false)).getBoolean("ok"))
            assertTrue(Files.readString(wsbPath, StandardCharsets.UTF_8).contains("<Networking>Disable</Networking>"))

            val helpRes = controller.handleRelayAction("discover_help_switches", JSONObject().put("executable_path", "C:\\setup.exe"))
            assertTrue(helpRes.getBoolean("ok"))
            assertEquals(15, helpRes.getJSONObject("result").getJSONArray("captures").length())
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun agentPollLoopAndMultipartHubEndpointsMatchContract() = runBlocking {
        val seenRequests = CopyOnWriteArrayList<String>()
        val postedBodies = ConcurrentHashMap<String, String>()
        val postedContentTypes = ConcurrentHashMap<String, String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val baseUrl = "http://127.0.0.1:${server.address.port}"
        val tempFile = Files.createTempFile("sc-installer-", ".exe").toFile().apply { writeText("MZ-FAKE-INSTALLER", StandardCharsets.UTF_8) }

        server.createContext("/api/v1/switchcraft/") { ex ->
            val path = ex.requestURI.path + (ex.requestURI.rawQuery?.let { "?$it" }.orEmpty())
            seenRequests.add("${ex.requestMethod} $path")
            postedContentTypes[ex.requestURI.path] = ex.requestHeaders.getFirst("Content-Type").orEmpty()
            val body = ex.requestBody.readBytes().toString(StandardCharsets.UTF_8)
            if (body.isNotEmpty()) postedBodies[ex.requestURI.path] = body
            val resp = when {
                ex.requestURI.path.endsWith("/windows-agent/tasks/win-test-1") ->
                    JSONObject().put("tasks", JSONArray().put(
                        JSONObject().put("task_id", "task-42").put("action", "detect")
                            .put("payload", JSONObject().put("type", "file").put("path", "C:\\demo.exe")),
                    )).toString()
                else -> JSONObject().put("ok", true).toString()
            }
            val bytes = resp.toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val sc = DesktopSwitchCraftController(
                bridge = WindowsPackagingBridge(FakeRunner(), FakeRegistry(), FakeFiles(mapOf("C:\\demo.exe" to "3.1.0")), isWindows = true),
                hubBaseUrlProvider = { baseUrl },
                hubTokenProvider = { "tok-123" },
            )
            assertTrue(sc.registerWindowsAgent(agentId = "win-test-1", hostname = "host-1").isSuccess)
            val regBody = JSONObject(postedBodies.getValue("/api/v1/switchcraft/windows-agent/register"))
            assertEquals("win-test-1", regBody.getString("agent_id"))
            assertEquals("host-1", regBody.getString("hostname"))
            assertEquals(8, regBody.getJSONArray("capabilities").length())

            val polled = sc.pollAndExecuteAgentTasks("win-test-1")
            assertEquals(1, polled.getOrThrow())
            val resBody = JSONObject(postedBodies.getValue("/api/v1/switchcraft/windows-agent/results/task-42"))
            assertTrue(resBody.getBoolean("ok"))
            assertTrue(resBody.getJSONObject("result").getBoolean("detected"))

            assertTrue(sc.analyzeWithHub(tempFile).isSuccess)
            assertTrue(postedContentTypes["/api/v1/switchcraft/analyze"].orEmpty().startsWith("multipart/form-data"))
            assertTrue(postedBodies["/api/v1/switchcraft/analyze"].orEmpty().contains("MZ-FAKE-INSTALLER"))

            assertTrue(sc.buildIntunewinHub(tempFile).isSuccess)
            assertTrue(postedContentTypes["/api/v1/switchcraft/intunewin"].orEmpty().startsWith("multipart/form-data"))

            assertTrue(sc.fetchIntuneApps().isSuccess)
            assertTrue(sc.generateIntuneHub(JSONObject().put("action", "list")).isSuccess)
            assertTrue(sc.fetchEntraGroups().isSuccess)
            assertTrue(sc.searchCommunitySwitches("7zip").isSuccess)
            assertTrue(sc.fetchLibrary().isSuccess)
            assertTrue(sc.fetchStacks().isSuccess)
            for (gen in listOf("ps", "psadt", "macos", "winget-manifest", "wsb")) {
                assertTrue(sc.generateWithHub(gen, JSONObject().put("app_name", "Demo")).isSuccess)
                assertTrue(seenRequests.contains("POST /api/v1/switchcraft/generate/$gen"))
            }
            assertTrue(seenRequests.contains("GET /api/v1/switchcraft/intune/apps"))
            assertTrue(seenRequests.contains("POST /api/v1/switchcraft/intune/apps"))
            assertTrue(seenRequests.contains("GET /api/v1/switchcraft/community-switches?q=7zip"))
            assertTrue(seenRequests.contains("GET /api/v1/switchcraft/library"))
            assertTrue(seenRequests.contains("GET /api/v1/switchcraft/stacks"))
        } finally {
            server.stop(0)
            tempFile.delete()
        }
    }

    @Test
    fun switchCraftRespectsDeclarativeOptInAndPluginGating() {
        val dir = Files.createTempDirectory("shl-sc-gate-test")
        try {
            val host = DesktopPluginHost(dataDir = dir, secretVault = DesktopPluginSecretVault(InMemorySecretStore()))
            host.initialize(DesktopPreferences())
            val scManifest = PluginManifest(
                slug = "switchcraft", name = "SwitchCraft", version = "1.0.0", schemaVersion = "2.0",
                builtin = true, removable = true, defaultEnabled = false, availability = PluginAvailability.OPT_IN,
                kind = PluginKind.VIRTUAL_APP, platforms = listOf(PluginPlatform.WINDOWS, PluginPlatform.WEB),
                platformCapabilities = mapOf(
                    PluginPlatform.WINDOWS to PluginPlatformMode.NATIVE,
                    PluginPlatform.WEB to PluginPlatformMode.REMOTE_RELAY,
                    PluginPlatform.ANDROID_TV to PluginPlatformMode.UNSUPPORTED,
                ),
                companionRequirements = listOf("windows_desktop"),
                presetDefaults = mapOf("minimal_standalone" to false, "faserf_default" to true),
            )
            host.registry.register(object : LauncherPlugin {
                override val manifest: PluginManifest = scManifest
                override suspend fun checkHealth(): PluginHealthReport = PluginHealthReport(scManifest.slug, PluginHealthStatus.HEALTHY, "test")
            })
            assertEquals("desk_plugin_availability_opt_in", DesktopPluginV2Support.availabilityBadgeKey(scManifest.availability))
            assertFalse(host.isPluginActive("switchcraft"))
            host.setPluginEnabled("switchcraft", true)
            assertTrue(host.isPluginActive("switchcraft"))
            assertTrue(host.softUninstallPlugin("switchcraft").isSuccess)
            assertFalse(host.isPluginActive("switchcraft"))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
