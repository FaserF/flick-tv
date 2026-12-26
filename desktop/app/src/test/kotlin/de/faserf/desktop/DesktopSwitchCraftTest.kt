// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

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
import de.faserf.desktop.windows.WsbConfig
import de.faserf.desktop.windows.WsbMappedFolder
import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.PluginAvailability
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginKind
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginPlatform
import de.faserf.plugin.PluginPlatformMode
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.nio.file.Files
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

    private class FakeFiles(
        private val versions: Map<String, String> = emptyMap(),
    ) : FileInspectionProvider {
        override fun exists(path: String): Boolean = versions.containsKey(path)
        override fun fileVersion(path: String): String? = versions[path]
    }

    @Test
    fun nonWindowsBridgeGuardReturnsUnsupportedPlatform() {
        val controller = DesktopSwitchCraftController(
            bridge = WindowsPackagingBridge(
                commandRunner = FakeRunner(),
                registryLookup = FakeRegistry(),
                fileInspector = FakeFiles(),
                isWindows = false,
            ),
        )
        assertTrue(
            controller.evaluateDetectionRule(DetectionRule.FileDetectionRule("C:\\app.exe"))
                is PackagingResult.UnsupportedPlatform,
        )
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
                commandRunner = FakeRunner(),
                registryLookup = FakeRegistry(
                    mapOf(
                        Triple(WindowsRegistry.Root.LOCAL_MACHINE, regKey, "DisplayName") to "Demo App",
                        Triple(WindowsRegistry.Root.LOCAL_MACHINE, "SOFTWARE\\Demo", "Version") to "2.5.0",
                    ),
                ),
                fileInspector = FakeFiles(mapOf("C:\\Program Files\\Demo\\demo.exe" to "2.4.0")),
                isWindows = true,
            ),
        )

        val fileRes = controller.handleRelayAction(
            "detection_rule",
            JSONObject().put("type", "file").put("path", "C:\\Program Files\\Demo\\demo.exe").put("min_version", "2.0.0"),
        )
        assertTrue(fileRes.getBoolean("ok"))
        assertTrue(fileRes.getJSONObject("result").getBoolean("detected"))

        val regRes = controller.handleRelayAction(
            "detection_rule",
            JSONObject()
                .put("type", "registry")
                .put("root", "HKLM")
                .put("key_path", "SOFTWARE\\Demo")
                .put("value_name", "Version")
                .put("expected_value", "2.5.0"),
        )
        assertTrue(regRes.getBoolean("ok"))
        assertTrue(regRes.getJSONObject("result").getBoolean("detected"))

        val msiRes = controller.handleRelayAction(
            "detection_rule",
            JSONObject().put("type", "msi").put("product_code", guid),
        )
        assertTrue(msiRes.getBoolean("ok"))
        assertTrue(msiRes.getJSONObject("result").getBoolean("detected"))
        assertEquals("Demo App", msiRes.getJSONObject("result").getString("observed_value"))
    }

    @Test
    fun wsbGenerationWriteAndSapArgsWorkCrossPlatform() {
        val tempDir = Files.createTempDirectory("shl-switchcraft-test")
        try {
            val runner = FakeRunner(stdout = "found")
            val controller = DesktopSwitchCraftController(
                bridge = WindowsPackagingBridge(commandRunner = runner, isWindows = true),
            )

            val buildRes = controller.handleRelayAction(
                "build_wsb",
                JSONObject()
                    .put("networking", true)
                    .put("memory_in_mb", 4096)
                    .put("logon_command", "cmd /c echo A&B")
                    .put(
                        "mapped_folders",
                        JSONArray().put(JSONObject().put("host_folder", "C:\\Tools").put("read_only", true)),
                    ),
            )
            assertTrue(buildRes.getBoolean("ok"))
            val xml = buildRes.getString("xml")
            assertTrue(xml.contains("<Networking>Enable</Networking>"))
            assertTrue(xml.contains("<MemoryInMB>4096</MemoryInMB>"))
            assertTrue(xml.contains("A&amp;B"))

            val wsbPath = tempDir.resolve("sandbox.wsb")
            val writeRes = controller.handleRelayAction(
                "write_wsb",
                JSONObject().put("path", wsbPath.toString()).put("networking", false),
            )
            assertTrue(writeRes.getBoolean("ok"))
            val onDisk = Files.readString(wsbPath, StandardCharsets.UTF_8)
            assertTrue(onDisk.contains("<Networking>Disable</Networking>"))

            val sapArgs = controller.handleRelayAction(
                "sap_args",
                JSONObject()
                    .put("command", "single_file")
                    .put("source_server_dir", "C:\\SAP\\Src")
                    .put("output_path", "C:\\SAP\\Out.exe")
                    .put("packages", JSONArray().put("SAPGUI"))
                    .put("silent", true),
            )
            assertTrue(sapArgs.getBoolean("ok"))
            val args = sapArgs.getJSONArray("args").let { a -> (0 until a.length()).map { a.getString(it) } }
            assertEquals(SapPackageCommand.SingleFileInstaller("C:\\SAP\\Src", "C:\\SAP\\Out.exe", listOf("SAPGUI"), true).let {
                WindowsPackagingBridge.buildNwSapSetupAdminArgs(command = it)
            }, args)

            val helpRes = controller.handleRelayAction(
                "discover_help_switches",
                JSONObject().put("executable_path", "C:\\setup.exe"),
            )
            assertTrue(helpRes.getBoolean("ok"))
            assertEquals(15, helpRes.getJSONObject("result").getJSONArray("captures").length())

            val unknownRes = controller.handleRelayAction("nope", JSONObject())
            assertFalse(unknownRes.getBoolean("ok"))
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun switchCraftRespectsDeclarativeOptInAndPluginGating() {
        val dir = Files.createTempDirectory("shl-sc-gate-test")
        try {
            val host = DesktopPluginHost(dataDir = dir, secretVault = DesktopPluginSecretVault(InMemorySecretStore()))
            host.initialize(DesktopPreferences())
            val scManifest = PluginManifest(
                slug = "switchcraft",
                name = "SwitchCraft",
                version = "1.0.0",
                schemaVersion = "2.0",
                builtin = true,
                removable = true,
                defaultEnabled = false,
                availability = PluginAvailability.OPT_IN,
                kind = PluginKind.VIRTUAL_APP,
                platforms = listOf(PluginPlatform.WINDOWS, PluginPlatform.WEB),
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
                override suspend fun checkHealth(): PluginHealthReport =
                    PluginHealthReport(scManifest.slug, PluginHealthStatus.HEALTHY, "test")
            })

            assertEquals("desk_plugin_availability_opt_in", DesktopPluginV2Support.availabilityBadgeKey(scManifest.availability))
            assertEquals(PluginPlatformMode.NATIVE, host.platformModeOnWindows(scManifest))
            assertEquals(PluginPlatformMode.REMOTE_RELAY, scManifest.platformModeFor(PluginPlatform.WEB))
            assertEquals(PluginPlatformMode.UNSUPPORTED, scManifest.platformModeFor(PluginPlatform.ANDROID_TV))
            assertFalse(DesktopPluginV2Support.isEnabledForPreset(scManifest, "minimal_standalone"))
            assertTrue(DesktopPluginV2Support.isEnabledForPreset(scManifest, "faserf_default"))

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
