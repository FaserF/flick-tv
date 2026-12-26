// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.windows.AuthenticodeSignRequest
import de.faserf.desktop.windows.DetectionRule
import de.faserf.desktop.windows.SapPackageCommand
import de.faserf.desktop.windows.WindowsRegistry
import de.faserf.desktop.windows.WsbConfig
import de.faserf.desktop.windows.WsbMappedFolder
import kotlinx.coroutines.launch
import org.json.JSONObject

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

    var ruleType by remember { mutableStateOf("file") }
    var targetPath by remember { mutableStateOf("") }
    var regValueName by remember { mutableStateOf("") }
    var expectedVal by remember { mutableStateOf("") }

    var wingetInput by remember { mutableStateOf("") }

    var wsbFolder by remember { mutableStateOf("") }
    var wsbLogon by remember { mutableStateOf("") }
    var wsbNetworking by remember { mutableStateOf(false) }

    var exeOrScriptPath by remember { mutableStateOf("") }
    var certThumbprint by remember { mutableStateOf("") }

    var sapSource by remember { mutableStateOf("") }
    var sapOutput by remember { mutableStateOf("") }
    var sapPackages by remember { mutableStateOf("") }

    var hubQuery by remember { mutableStateOf("") }

    val tabs = listOf(
        "detection" to tr("desk_sc_tab_detection"),
        "winget" to tr("desk_sc_tab_winget"),
        "sandbox" to tr("desk_sc_tab_sandbox"),
        "sign" to tr("desk_sc_tab_sign"),
        "sap" to tr("desk_sc_tab_sap"),
        "hub" to tr("desk_sc_tab_hub"),
    )

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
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
                    "detection" -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("file" to "File", "registry" to "Registry", "msi" to "MSI GUID").forEach { (id, lbl) ->
                                ProviderPill(label = lbl, selected = ruleType == id, onClick = { ruleType = id })
                            }
                        }
                        OutlinedTextField(
                            value = targetPath,
                            onValueChange = { targetPath = it },
                            label = { Text(tr("desk_sc_target_path")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (ruleType == "registry") {
                            OutlinedTextField(
                                value = regValueName,
                                onValueChange = { regValueName = it },
                                label = { Text(tr("desk_sc_value_name")) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (ruleType != "msi") {
                            OutlinedTextField(
                                value = expectedVal,
                                onValueChange = { expectedVal = it },
                                label = { Text(tr("desk_sc_expected")) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Button(onClick = {
                            val rule = when (ruleType) {
                                "registry" -> DetectionRule.RegistryDetectionRule(
                                    root = WindowsRegistry.Root.LOCAL_MACHINE,
                                    keyPath = targetPath,
                                    valueName = regValueName,
                                    expectedValue = expectedVal.ifBlank { null },
                                )
                                "msi" -> DetectionRule.MsiProductCodeRule(targetPath)
                                else -> DetectionRule.FileDetectionRule(
                                    path = targetPath,
                                    minVersion = expectedVal.ifBlank { null },
                                )
                            }
                            sc.evaluateDetectionRule(rule)
                        }) { Text(tr("desk_sc_evaluate")) }
                    }

                    "winget" -> {
                        OutlinedTextField(
                            value = wingetInput,
                            onValueChange = { wingetInput = it },
                            label = { Text(tr("desk_sc_winget_id")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { sc.wingetInstall(wingetInput) }) { Text(tr("desk_sc_winget_install")) }
                            OutlinedButton(onClick = { sc.wingetList(wingetInput.ifBlank { null }) }) { Text(tr("desk_sc_winget_list")) }
                            OutlinedButton(onClick = { sc.wingetValidate(wingetInput) }) { Text(tr("desk_sc_winget_validate")) }
                        }
                    }

                    "sandbox" -> {
                        OutlinedTextField(
                            value = wsbFolder,
                            onValueChange = { wsbFolder = it },
                            label = { Text(tr("desk_sc_wsb_host_folder")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = wsbLogon,
                            onValueChange = { wsbLogon = it },
                            label = { Text(tr("desk_sc_wsb_logon")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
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
                                val target = DesktopCache.dataDirectory().resolve("switchcraft").resolve("test.wsb")
                                sc.writeWsbFile(target, buildCfg())
                            }) { Text(tr("desk_sc_wsb_write")) }
                            OutlinedButton(
                                enabled = ui.lastWsbPath.isNotBlank(),
                                onClick = { sc.launchSandbox(ui.lastWsbPath) },
                            ) { Text(tr("desk_sc_wsb_launch")) }
                        }
                    }

                    "sign" -> {
                        OutlinedTextField(
                            value = exeOrScriptPath,
                            onValueChange = { exeOrScriptPath = it },
                            label = { Text(tr("desk_sc_exe_path")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = certThumbprint,
                            onValueChange = { certThumbprint = it },
                            label = { Text(tr("desk_sc_cert_thumb")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                sc.signScript(AuthenticodeSignRequest(exeOrScriptPath, certThumbprint = certThumbprint.ifBlank { null }))
                            }) { Text(tr("desk_sc_sign_btn")) }
                            OutlinedButton(onClick = { sc.discoverHelpSwitches(exeOrScriptPath) }) {
                                Text(tr("desk_sc_probe_flags"))
                            }
                        }
                    }

                    "sap" -> {
                        OutlinedTextField(
                            value = sapSource,
                            onValueChange = { sapSource = it },
                            label = { Text(tr("desk_sc_sap_source")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = sapOutput,
                            onValueChange = { sapOutput = it },
                            label = { Text(tr("desk_sc_sap_output")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = sapPackages,
                            onValueChange = { sapPackages = it },
                            label = { Text(tr("desk_sc_sap_packages")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        val sapCmd = {
                            SapPackageCommand.SingleFileInstaller(
                                sourceServerDir = sapSource,
                                outputPath = sapOutput,
                                packages = sapPackages.split(",").map { it.trim() }.filter { it.isNotEmpty() },
                                silent = true,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { runCatching { sc.buildSapArgs(sapCmd()) } }) {
                                Text(tr("desk_sc_sap_preview_args"))
                            }
                            Button(onClick = { sc.runNwSapSetupAdmin(sapCmd()) }) {
                                Text(tr("desk_sc_sap_run"))
                            }
                        }
                    }

                    "hub" -> {
                        OutlinedTextField(
                            value = hubQuery,
                            onValueChange = { hubQuery = it },
                            label = { Text(tr("desk_sc_hub_query")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(enabled = !ui.busy, onClick = { scope.launch { sc.searchWingetHub(hubQuery) } }) {
                                Text(tr("desk_sc_hub_search"))
                            }
                            OutlinedButton(enabled = !ui.busy, onClick = {
                                scope.launch { sc.analyzeWithHub(JSONObject().put("query", hubQuery)) }
                            }) { Text(tr("desk_sc_hub_analyze")) }
                            OutlinedButton(enabled = !ui.busy, onClick = {
                                scope.launch { sc.generateIntuneHub(JSONObject().put("query", hubQuery)) }
                            }) { Text(tr("desk_sc_hub_intune")) }
                            OutlinedButton(enabled = !ui.busy, onClick = { scope.launch { sc.fetchHubHistory() } }) {
                                Text(tr("desk_sc_hub_history"))
                            }
                        }
                    }
                }
            }
        }

        ui.lastError?.let { err ->
            Text(err, color = DesktopColors.Accent, style = MaterialTheme.typography.bodySmall)
        }

        if (ui.lastOutput.isNotBlank()) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr("desk_sc_output"), color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                    Text(
                        ui.lastOutput.take(4000),
                        color = DesktopColors.TextPrimary,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    )
                }
            }
        }
    }
}
