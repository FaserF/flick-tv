// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.FaserfContextMenuArea
import de.faserf.desktop.shell.FaserfScrollableColumn
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopSwitchCraftController
import de.faserf.desktop.state.SwitchCraftUiState
import de.faserf.desktop.windows.AuthenticodeSignRequest
import de.faserf.desktop.windows.DetectionRule
import de.faserf.desktop.windows.SapPackageCommand
import de.faserf.desktop.windows.WindowsRegistry
import de.faserf.desktop.windows.WsbConfig
import de.faserf.desktop.windows.WsbMappedFolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.swing.JFileChooser

/**
 * Modular Compose Desktop UI for the SwitchCraft `.exe` Packaging Virtual App.
 * Gated by `pluginHost.isPluginActive("switchcraft")` in [DesktopShellNavigation].
 */
@Composable
fun SwitchCraftView(controller: DesktopAppController) {
    val sc = controller.switchCraft
    val ui by sc.state.collectAsState()
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableStateOf("detection") }

    val tabs = listOf(
        "detection" to tr("desk_sc_tab_detection"),
        "winget" to tr("desk_sc_tab_winget"),
        "sandbox" to tr("desk_sc_tab_sandbox"),
        "sign" to tr("desk_sc_tab_sign"),
        "sap" to tr("desk_sc_tab_sap"),
        "hub" to tr("desk_sc_tab_hub"),
        "generate" to "Generators",
        "library" to "Library & Stacks",
    )

    FaserfScrollableColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(tr("desk_sc_title"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
            Text(tr("desk_sc_subtitle"), style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for ((id, label) in tabs) {
                ProviderPill(label = label, selected = activeTab == id, onClick = { activeTab = id })
            }
        }

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (activeTab) {
                    "detection" -> ScDetectionTab(sc)
                    "winget" -> ScWingetTab(sc)
                    "sandbox" -> ScSandboxTab(sc, ui)
                    "sign" -> ScSignTab(sc)
                    "sap" -> ScSapTab(sc)
                    "hub" -> ScHubTab(sc, ui, scope)
                    "generate" -> ScGenerateTab(sc, ui, scope)
                    "library" -> ScLibraryTab(sc, ui, scope)
                }
            }
        }

        ui.lastError?.let { err ->
            Text(err, color = DesktopColors.Accent, style = MaterialTheme.typography.bodySmall)
        }

        if (ui.lastOutput.isNotBlank()) {
            FaserfContextMenuArea(
                items = { desktopContextMenuItems(copyLabel = "Copy Output", copyText = ui.lastOutput) },
            ) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(tr("desk_sc_output"), color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                        Text(
                            ui.lastOutput.take(6000),
                            color = DesktopColors.TextPrimary,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScDetectionTab(sc: DesktopSwitchCraftController) {
    var ruleType by remember { mutableStateOf("file") }
    var targetPath by remember { mutableStateOf("") }
    var regValueName by remember { mutableStateOf("") }
    var expectedVal by remember { mutableStateOf("") }

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("file" to "File", "registry" to "Registry", "msi" to "MSI GUID").forEach { (id, lbl) ->
            ProviderPill(label = lbl, selected = ruleType == id, onClick = { ruleType = id })
        }
    }
    OutlinedTextField(value = targetPath, onValueChange = { targetPath = it }, label = { Text(tr("desk_sc_target_path")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    if (ruleType == "registry") {
        OutlinedTextField(value = regValueName, onValueChange = { regValueName = it }, label = { Text(tr("desk_sc_value_name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
    if (ruleType != "msi") {
        OutlinedTextField(value = expectedVal, onValueChange = { expectedVal = it }, label = { Text(tr("desk_sc_expected")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
    Button(onClick = {
        val rule = when (ruleType) {
            "registry" -> DetectionRule.RegistryDetectionRule(WindowsRegistry.Root.LOCAL_MACHINE, targetPath, regValueName, expectedVal.ifBlank { null })
            "msi" -> DetectionRule.MsiProductCodeRule(targetPath)
            else -> DetectionRule.FileDetectionRule(path = targetPath, minVersion = expectedVal.ifBlank { null })
        }
        sc.evaluateDetectionRule(rule)
    }) { Text(tr("desk_sc_evaluate")) }
}

@Composable
private fun ScWingetTab(sc: DesktopSwitchCraftController) {
    var wingetInput by remember { mutableStateOf("") }
    OutlinedTextField(value = wingetInput, onValueChange = { wingetInput = it }, label = { Text(tr("desk_sc_winget_id")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { sc.wingetInstall(wingetInput) }) { Text(tr("desk_sc_winget_install")) }
        OutlinedButton(onClick = { sc.wingetList(wingetInput.ifBlank { null }) }) { Text(tr("desk_sc_winget_list")) }
        OutlinedButton(onClick = { sc.wingetValidate(wingetInput) }) { Text(tr("desk_sc_winget_validate")) }
    }
}

@Composable
private fun ScSandboxTab(sc: DesktopSwitchCraftController, ui: SwitchCraftUiState) {
    var wsbFolder by remember { mutableStateOf("") }
    var wsbLogon by remember { mutableStateOf("") }
    var wsbNetworking by remember { mutableStateOf(false) }

    OutlinedTextField(value = wsbFolder, onValueChange = { wsbFolder = it }, label = { Text(tr("desk_sc_wsb_host_folder")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(value = wsbLogon, onValueChange = { wsbLogon = it }, label = { Text(tr("desk_sc_wsb_logon")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("desk_sc_wsb_networking"), color = DesktopColors.TextPrimary)
        Switch(checked = wsbNetworking, onCheckedChange = { wsbNetworking = it })
    }
    val buildCfg = {
        WsbConfig(
            mappedFolders = if (wsbFolder.isNotBlank()) listOf(WsbMappedFolder(wsbFolder)) else emptyList(),
            networking = wsbNetworking,
            logonCommand = wsbLogon.ifBlank { null },
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { sc.buildWsbXml(buildCfg()) }) { Text(tr("desk_sc_wsb_preview")) }
        Button(onClick = {
            sc.writeWsbFile(DesktopCache.dataDirectory().resolve("switchcraft").resolve("test.wsb"), buildCfg())
        }) { Text(tr("desk_sc_wsb_write")) }
        OutlinedButton(enabled = ui.lastWsbPath.isNotBlank(), onClick = { sc.launchSandbox(ui.lastWsbPath) }) {
            Text(tr("desk_sc_wsb_launch"))
        }
    }
}

@Composable
private fun ScSignTab(sc: DesktopSwitchCraftController) {
    var exeOrScriptPath by remember { mutableStateOf("") }
    var certThumbprint by remember { mutableStateOf("") }

    OutlinedTextField(value = exeOrScriptPath, onValueChange = { exeOrScriptPath = it }, label = { Text(tr("desk_sc_exe_path")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(value = certThumbprint, onValueChange = { certThumbprint = it }, label = { Text(tr("desk_sc_cert_thumb")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { sc.signScript(AuthenticodeSignRequest(exeOrScriptPath, certThumbprint = certThumbprint.ifBlank { null })) }) {
            Text(tr("desk_sc_sign_btn"))
        }
        OutlinedButton(onClick = { sc.discoverHelpSwitches(exeOrScriptPath) }) { Text(tr("desk_sc_probe_flags")) }
    }
}

@Composable
private fun ScSapTab(sc: DesktopSwitchCraftController) {
    val sapModes = listOf("SingleFileInstaller", "MergeUpdates", "ListPackages")
    var sapMode by remember { mutableStateOf("SingleFileInstaller") }
    var menuExpanded by remember { mutableStateOf(false) }
    var sapSource by remember { mutableStateOf("") }
    var sapOutput by remember { mutableStateOf("") }
    var sapPackages by remember { mutableStateOf("") }

    Box {
        OutlinedButton(onClick = { menuExpanded = true }) { Text("Mode: $sapMode") }
        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
            sapModes.forEach { mode ->
                DropdownMenuItem(text = { Text(mode) }, onClick = { sapMode = mode; menuExpanded = false })
            }
        }
    }

    when (sapMode) {
        "MergeUpdates" -> {
            OutlinedTextField(value = sapSource, onValueChange = { sapSource = it }, label = { Text("Source Update Dir") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = sapOutput, onValueChange = { sapOutput = it }, label = { Text("Target Server Dir") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        "ListPackages" -> {
            OutlinedTextField(value = sapSource, onValueChange = { sapSource = it }, label = { Text("Server Dir") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        else -> {
            OutlinedTextField(value = sapSource, onValueChange = { sapSource = it }, label = { Text(tr("desk_sc_sap_source")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = sapOutput, onValueChange = { sapOutput = it }, label = { Text(tr("desk_sc_sap_output")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = sapPackages, onValueChange = { sapPackages = it }, label = { Text(tr("desk_sc_sap_packages")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
    }

    val buildCmd: () -> SapPackageCommand = {
        when (sapMode) {
            "MergeUpdates" -> SapPackageCommand.MergeUpdates(sourceUpdateDir = sapSource, targetServerDir = sapOutput)
            "ListPackages" -> SapPackageCommand.ListPackages(serverDir = sapSource)
            else -> SapPackageCommand.SingleFileInstaller(
                sourceServerDir = sapSource,
                outputPath = sapOutput,
                packages = sapPackages.split(",").map { it.trim() }.filter { it.isNotEmpty() },
                silent = true,
            )
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { runCatching { sc.buildSapArgs(buildCmd()) } }) { Text(tr("desk_sc_sap_preview_args")) }
        Button(onClick = { sc.runNwSapSetupAdmin(buildCmd()) }) { Text(tr("desk_sc_sap_run")) }
    }
}

@Composable
private fun ScHubTab(sc: DesktopSwitchCraftController, ui: SwitchCraftUiState, scope: CoroutineScope) {
    var installerPath by remember { mutableStateOf("") }
    var hubQuery by remember { mutableStateOf("") }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = installerPath, onValueChange = { installerPath = it }, label = { Text("Installer File Path (.exe / .msi / .zip)") }, singleLine = true, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = { pickInstallerFile()?.let { installerPath = it } }) { Text("Browse…") }
    }
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = !ui.busy && installerPath.isNotBlank(), onClick = {
            scope.launch { sc.analyzeWithHub(File(installerPath.trim())) }
        }) { Text("Analyze (Multipart)") }
        OutlinedButton(enabled = !ui.busy && installerPath.isNotBlank(), onClick = {
            scope.launch { sc.buildIntunewinHub(File(installerPath.trim())) }
        }) { Text("Build .intunewin") }
    }

    OutlinedTextField(value = hubQuery, onValueChange = { hubQuery = it }, label = { Text("Winget / Community Switch DB / Intune Filter") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = !ui.busy, onClick = { scope.launch { sc.searchWingetHub(hubQuery) } }) { Text(tr("desk_sc_hub_search")) }
        OutlinedButton(enabled = !ui.busy, onClick = { scope.launch { sc.searchCommunitySwitches(hubQuery) } }) { Text("Community DB") }
        OutlinedButton(enabled = !ui.busy, onClick = { scope.launch { sc.fetchIntuneApps(hubQuery.ifBlank { null }) } }) { Text("Intune Apps") }
        OutlinedButton(enabled = !ui.busy, onClick = { scope.launch { sc.fetchEntraGroups(hubQuery.ifBlank { null }) } }) { Text("Entra Groups") }
        OutlinedButton(enabled = !ui.busy, onClick = { scope.launch { sc.fetchHubHistory() } }) { Text(tr("desk_sc_hub_history")) }
    }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val statusLabel = when {
            ui.agentRegistered -> "Agent registered (${ui.agentId}) · tasks=${ui.agentTasksHandled}"
            ui.agentRunning -> "Agent connecting…"
            else -> "Agent stopped"
        }
        Text(statusLabel, color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { if (ui.agentRunning) sc.stopAgentLoop() else sc.startAgentLoop(scope) }) {
            Text(if (ui.agentRunning) "Stop Agent" else "Start Agent")
        }
    }
}

@Composable
private fun ScGenerateTab(sc: DesktopSwitchCraftController, ui: SwitchCraftUiState, scope: CoroutineScope) {
    val generators = listOf("ps", "psadt", "macos", "wsb", "winget-manifest")
    var genKind by remember { mutableStateOf("ps") }
    var appName by remember { mutableStateOf("") }
    var installerFile by remember { mutableStateOf("setup.msi") }
    var version by remember { mutableStateOf("1.0.0") }
    var publisher by remember { mutableStateOf("") }
    var installArgs by remember { mutableStateOf("/qn /norestart") }

    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        generators.forEach { g -> ProviderPill(label = g, selected = genKind == g, onClick = { genKind = g }) }
    }
    OutlinedTextField(value = appName, onValueChange = { appName = it }, label = { Text("App Name / Package ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(value = installerFile, onValueChange = { installerFile = it }, label = { Text("Installer File / Host Folder (wsb)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(value = version, onValueChange = { version = it }, label = { Text("Version") }, singleLine = true, modifier = Modifier.weight(1f))
        OutlinedTextField(value = publisher, onValueChange = { publisher = it }, label = { Text("Publisher") }, singleLine = true, modifier = Modifier.weight(1f))
    }
    OutlinedTextField(value = installArgs, onValueChange = { installArgs = it }, label = { Text("Install Args / Logon Cmd") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Button(enabled = !ui.busy, onClick = {
        val payload = when (genKind) {
            "wsb" -> JSONObject()
                .put("mapped_folders", JSONArray().put(JSONObject().put("host_folder", installerFile.ifBlank { "C:\\Tools" })))
                .put("logon_command", installArgs.ifBlank { null })
            "macos" -> JSONObject().put("app_name", appName).put("file_path", installerFile).put("version", version)
            "psadt" -> JSONObject().put("app_name", appName).put("installer_file", installerFile).put("app_version", version).put("app_vendor", publisher).put("install_args", installArgs)
            "winget-manifest" -> JSONObject().put("package_identifier", appName).put("package_version", version).put("publisher", publisher).put("package_name", appName).put("installers", JSONArray())
            else -> JSONObject().put("app_name", appName).put("installer_file", installerFile).put("version", version).put("publisher", publisher).put("install_args", installArgs)
        }
        scope.launch { sc.generateWithHub(genKind, payload) }
    }) { Text("Generate Preview") }
}

@Composable
private fun ScLibraryTab(sc: DesktopSwitchCraftController, ui: SwitchCraftUiState, scope: CoroutineScope) {
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = !ui.busy, onClick = { scope.launch { sc.fetchLibrary() } }) { Text("Load Library") }
        OutlinedButton(enabled = !ui.busy, onClick = { scope.launch { sc.fetchStacks() } }) { Text("Load Stacks") }
        OutlinedButton(enabled = !ui.busy, onClick = { scope.launch { sc.fetchHubHistory() } }) { Text(tr("desk_sc_hub_history")) }
        OutlinedButton(enabled = !ui.busy, onClick = { scope.launch { sc.fetchIntuneApps() } }) { Text("Refresh Intune") }
    }
    listOf(
        "Library" to ui.lastLibraryJson,
        "Stacks" to ui.lastStacksJson,
        "Community DB" to ui.lastCommunityJson,
        "Intune / Entra" to ui.lastIntuneJson,
    ).filter { it.second.isNotBlank() }.forEach { (title, json) ->
        Text(title, color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
        Text(json.take(1200), color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
    }
}

private fun pickInstallerFile(): String? = runCatching {
    val chooser = JFileChooser()
    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile?.absolutePath else null
}.getOrNull()
