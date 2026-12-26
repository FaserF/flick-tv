// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.phonelink

import de.faserf.desktop.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.phonelink.DesktopPhoneLinkClient
import de.faserf.desktop.phonelink.PhoneLinkState
import de.faserf.desktop.shell.FaserfContextMenuArea
import de.faserf.desktop.shell.FaserfScrollableLazyColumn
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.ui.GlassCard
import de.faserf.desktop.ui.ProviderPill
import de.faserf.desktop.ui.desktopContextMenuItems
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import javax.swing.JFileChooser

private val Folders = listOf("download", "dcim", "pictures", "documents")

/** Remote phone/TV file browser with upload picker, drag-drop path box, download, delete & cache cleanup. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhoneFilesTab(state: PhoneLinkState, client: DesktopPhoneLinkClient) {
    val scope = rememberCoroutineScope()
    var localPathInput by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (f in Folders) {
                ProviderPill(
                    label = f.replaceFirstChar { it.uppercase() },
                    selected = state.currentFolder == f,
                    onClick = { scope.launch { client.sendRpc("file_list", JSONObject().put("folder", f)); client.refreshAll() } },
                )
            }
            OutlinedButton(onClick = {
                scope.launch {
                    val res = client.sendRpc("cleanup_execute")
                    val freed = res.optJSONObject("result")?.optLong("freed_bytes") ?: res.optLong("freed_bytes")
                    feedback = "Freed ${freed / 1024} KB app cache"
                }
            }) { Text(tr("desk_pl_clean_cache")) }
        }

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = localPathInput,
                    onValueChange = { localPathInput = it },
                    placeholder = { Text("Local file path to send to ${state.currentFolder}…") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = {
                    runCatching {
                        val chooser = JFileChooser()
                        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                            val file: File = chooser.selectedFile
                            localPathInput = file.absolutePath
                        }
                    }
                }) { Text(tr("desk_pl_browse")) }
                Button(
                    enabled = localPathInput.isNotBlank(),
                    onClick = {
                        val p = Paths.get(localPathInput.trim())
                        localPathInput = ""
                        scope.launch {
                            val ok = client.uploadFile(state.currentFolder, p)
                            feedback = if (ok) "Uploaded ${p.fileName}" else "Upload failed"
                        }
                    },
                ) { Text(tr("desk_pl_upload")) }
            }
        }

        if (feedback.isNotBlank()) Text(feedback, color = DesktopColors.AccentSecondary)

        FaserfScrollableLazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(state.files, key = { "${it.folder}:${it.name}" }) { f ->
                FaserfContextMenuArea(
                    items = {
                        desktopContextMenuItems(
                            copyLabel = "Copy File Name",
                            copyText = f.name,
                            refreshLabel = "Refresh Folder",
                            onRefresh = { scope.launch { client.sendRpc("file_list", JSONObject().put("folder", f.folder)); client.refreshAll() } },
                        )
                    },
                ) {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(f.name, color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text("${f.sizeBytes / 1024} KB", color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = {
                                    scope.launch {
                                        val bytes = client.downloadFile(f.folder, f.name)
                                        if (bytes != null) {
                                            val dir = Paths.get(System.getProperty("user.home"), "Downloads", "SmartHomeLauncher")
                                            Files.createDirectories(dir)
                                            val dest = dir.resolve(f.name)
                                            Files.write(dest, bytes)
                                            feedback = "Saved $dest"
                                        } else {
                                            feedback = "Download failed"
                                        }
                                    }
                                }) { Text(tr("desk_pl_download")) }
                                OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = {
                                    scope.launch {
                                        client.sendRpc("file_delete", JSONObject().put("folder", f.folder).put("filename", f.name))
                                        client.refreshAll()
                                    }
                                }) { Text(tr("desk_pl_delete")) }
                            }
                        }
                    }
                }
            }
        }
    }
}
