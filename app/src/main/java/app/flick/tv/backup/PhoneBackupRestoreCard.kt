// SPDX-License-Identifier: MIT
package app.flick.tv.backup

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.FlickApplication
import de.faserf.common.M3ExpressiveTokens
import de.faserf.configbackup.ConfigSection
import de.faserf.configbackup.LauncherConfigBundle
import de.faserf.configbackup.LauncherConfigDocument
import de.faserf.configbackup.RemoteBackupClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/**
 * Unified Phone & Mobile Backup/Restore card supporting JSON & ZIP export/import,
 * selective section restore, diff preview, optional AES-256-GCM passphrase,
 * and 24h single-latest server auto-backup controls.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhoneBackupRestoreCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val app = context.applicationContext as? FlickApplication
    val ecoState by (app?.ecosystem?.configStore?.state
        ?: kotlinx.coroutines.flow.MutableStateFlow(de.faserf.common.FaserfRuntimeConfig())).collectAsState()
    val adapter = remember(context) { UnifiedLauncherConfigAdapter(context) }

    var status by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var pendingDoc by remember { mutableStateOf<LauncherConfigDocument?>(null) }
    var selectedSections by remember { mutableStateOf(ConfigSection.ALL) }
    var lastAt by remember { mutableStateOf(AutoBackupScheduler.lastUploadedAt(context)) }
    var lastSha by remember { mutableStateOf(AutoBackupScheduler.lastUploadedSha256(context)) }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            runCatching {
                val (doc, bytes) = adapter.exportBytes(asZip = false, secretsPassphrase = passphrase.ifBlank { null })
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("Cannot open output")
                doc.meta.contentSha256
            }.onSuccess { sha ->
                withContext(Dispatchers.Main) { status = "Exported JSON (${sha.take(8)})" }
            }.onFailure { err ->
                withContext(Dispatchers.Main) { status = "Export failed: ${err.message}" }
            }
        }
    }

    val exportZipLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            runCatching {
                val (doc, bytes) = adapter.exportBytes(asZip = true, secretsPassphrase = passphrase.ifBlank { null })
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("Cannot open output")
                doc.meta.contentSha256
            }.onSuccess { sha ->
                withContext(Dispatchers.Main) { status = "Exported ZIP (${sha.take(8)})" }
            }.onFailure { err ->
                withContext(Dispatchers.Main) { status = "Export failed: ${err.message}" }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Cannot read file")
                LauncherConfigBundle.read(bytes).document
            }.onSuccess { doc ->
                withContext(Dispatchers.Main) {
                    pendingDoc = doc
                    status = "Loaded ${doc.meta.platform.wire} backup (${doc.meta.contentSha256.take(8)})"
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) { status = "Invalid config: ${err.message}" }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0x330F172A))
            .border(1.dp, M3ExpressiveTokens.GlassHairline, RoundedCornerShape(20.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Config Backup & Restore (v2)", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("24h Server Auto-Backup (1 latest)", color = Color.White, fontSize = 13.sp)
                val tsText = if (lastAt > 0L) DateFormat.getDateTimeInstance().format(Date(lastAt)) else "Never"
                Text("$tsText · ${lastSha.take(8).ifBlank { "—" }}", color = Color(0xB3FFFFFF), fontSize = 11.sp)
            }
            Switch(
                checked = ecoState.autoBackupEnabled,
                onCheckedChange = { enabled ->
                    app?.ecosystem?.configStore?.update { it.copy(autoBackupEnabled = enabled) }
                    AutoBackupScheduler.syncWithConfig(context)
                },
            )
        }

        OutlinedTextField(
            value = passphrase,
            onValueChange = { passphrase = it },
            label = { Text("Optional AES-256 Passphrase (secrets)") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { exportJsonLauncher.launch("launcher-config-${ecoState.deviceId.ifBlank { "phone" }}.json") }) {
                Text("Export JSON")
            }
            OutlinedButton(onClick = { exportZipLauncher.launch("launcher-config-${ecoState.deviceId.ifBlank { "phone" }}.zip") }) {
                Text("Export ZIP")
            }
            OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "application/zip", "*/*")) }) {
                Text("Import File")
            }
            OutlinedButton(onClick = {
                scope.launch(Dispatchers.IO) {
                    val res = AutoBackupWorker.runBackupNow(context, auto = false, force = true)
                    withContext(Dispatchers.Main) {
                        lastAt = AutoBackupScheduler.lastUploadedAt(context)
                        lastSha = AutoBackupScheduler.lastUploadedSha256(context)
                        status = if (res.optBoolean("ok")) {
                            if (res.optBoolean("unchanged")) "Server already up to date" else "Uploaded latest backup"
                        } else {
                            res.optString("error", "Upload failed")
                        }
                    }
                }
            }) { Text("Back Up Now") }
            OutlinedButton(onClick = {
                scope.launch(Dispatchers.IO) {
                    val res = RemoteBackupClient().downloadLatest(
                        ecoState.mediaHubUrl,
                        ecoState.mediaHubToken,
                        ecoState.deviceId.ifBlank { "default" },
                    )
                    res.onSuccess { bytes ->
                        runCatching { LauncherConfigBundle.read(bytes).document }
                            .onSuccess { doc ->
                                withContext(Dispatchers.Main) {
                                    pendingDoc = doc
                                    status = "Fetched latest from server (${doc.meta.contentSha256.take(8)})"
                                }
                            }
                            .onFailure { err -> withContext(Dispatchers.Main) { status = "Parse failed: ${err.message}" } }
                    }.onFailure { err ->
                        withContext(Dispatchers.Main) { status = "Download failed: ${err.message}" }
                    }
                }
            }) { Text("Restore Latest") }
        }

        pendingDoc?.let { doc ->
            val diff = remember(doc) { adapter.previewDiff(doc) }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0x44000000))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "Preview: ${diff.platform.wire} · ${diff.phonePages}p / ${diff.phoneItems} items / ${diff.smartWidgets} smart widgets",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (sec in ConfigSection.entries) {
                        val checked = sec in selectedSections
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { on ->
                                    selectedSections = if (on) selectedSections + sec else selectedSections - sec
                                },
                            )
                            Text(sec.wire, color = Color.White, fontSize = 11.sp)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        scope.launch {
                            val res = adapter.importDocument(doc, selectedSections.ifEmpty { ConfigSection.ALL }, passphrase = passphrase.ifBlank { null })
                            pendingDoc = null
                            status = if (res.optBoolean("ok")) "Restored ${res.optJSONArray("appliedSections")?.length() ?: 0} sections" else "Restore failed"
                        }
                    }) { Text("Apply Restore") }
                    OutlinedButton(onClick = { pendingDoc = null }) { Text("Cancel") }
                }
            }
        }

        if (status.isNotBlank()) {
            Text(status, color = Color(0xCCFFFFFF), fontSize = 11.sp)
        }
    }
}
