// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.common.EcosystemConfigStore
import de.faserf.mediahub.controller.ExtensionsStoreSnapshot
import de.faserf.mediahub.controller.InstalledExtensionInfo
import de.faserf.mediahub.controller.MusicExtensionsStoreClient
import kotlinx.coroutines.launch
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * 1-click native Extension Store for Media Hub QuickJS plugins (TV D-Pad & Phone touch):
 * - Curated community repo presets (SoundCloud, Lossless FLAC, YTM, Multi-Source, Fresh Home)
 * - Custom `index.json` / GitHub / `.zip` installer
 * - Installed plugin toggles, Uninstall, Check/Update All, and dynamic manifest schema settings dialog
 */
@Composable
fun MusicExtensionsStoreView(
    configStore: EcosystemConfigStore,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val client = remember(configStore) {
        MusicExtensionsStoreClient(
            baseUrlProvider = { configStore.current.mediaHubUrl },
            tokenProvider = { configStore.current.mediaHubToken },
        )
    }
    var snapshot by remember { mutableStateOf(ExtensionsStoreSnapshot()) }
    var isLoading by remember { mutableStateOf(true) }
    var customUrl by remember { mutableStateOf("") }
    var statusMsg by remember { mutableStateOf("") }
    var editingExt by remember { mutableStateOf<InstalledExtensionInfo?>(null) }

    suspend fun reload() {
        isLoading = true
        snapshot = client.fetchStoreSnapshot()
        isLoading = false
    }

    LaunchedEffect(Unit) { reload() }

    Column(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = customUrl,
                onValueChange = { customUrl = it },
                placeholder = { Text(androidx.compose.ui.res.stringResource(de.faserf.mediahub.R.string.media_ext_url_hint), fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = {
                    val u = customUrl.trim()
                    if (u.isNotBlank()) scope.launch {
                        val res = if (u.endsWith(".zip", ignoreCase = true)) client.installByZipUrl(u) else client.addRepository(u)
                        statusMsg = res.fold({ customUrl = ""; "Added successfully" }, { it.message ?: "Failed" })
                        reload()
                    }
                },
            ) { Text(androidx.compose.ui.res.stringResource(de.faserf.mediahub.R.string.media_ext_add_install), fontSize = 12.sp) }
            OutlinedButton(onClick = {
                scope.launch {
                    val res = client.updateAll()
                    statusMsg = res.fold({ "Updated $it plugin(s)" }, { it.message ?: "Update failed" })
                    reload()
                }
            }) { Text(androidx.compose.ui.res.stringResource(de.faserf.mediahub.R.string.media_ext_update_all), fontSize = 12.sp) }
        }

        if (statusMsg.isNotBlank()) {
            Text(statusMsg, color = FaserfDarkColors.Info, fontSize = 12.sp)
        }
        if (snapshot.error.isNotBlank()) {
            Text(snapshot.error, color = M3ExpressiveTokens.AccentDanger, fontSize = 12.sp)
        }

        if (isLoading) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = M3ExpressiveTokens.AccentPrimary)
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item(key = "presets") {
                    Text(androidx.compose.ui.res.stringResource(de.faserf.mediahub.R.string.media_ext_curated_repos), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                        items(MusicExtensionsStoreClient.CURATED_REPOS, key = { it.id }) { preset ->
                            val added = snapshot.repos.any { it.url.contains(preset.url, ignoreCase = true) }
                            Column(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(FaserfDarkColors.Surface2)
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(preset.label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(preset.description, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Button(
                                    onClick = {
                                        scope.launch {
                                            statusMsg = client.addRepository(preset.url)
                                                .fold({ "Added ${preset.label}" }, { it.message ?: "Add failed" })
                                            reload()
                                        }
                                    },
                                ) { Text(if (added) "Refresh" else "Add Repo", fontSize = 11.sp) }
                            }
                        }
                    }
                }

                if (snapshot.installed.isNotEmpty()) {
                    item(key = "inst_hdr") {
                        Text("Installed Plugins (${snapshot.installed.size})", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                    items(snapshot.installed, key = { "inst_${it.id}" }) { ext ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(FaserfDarkColors.Surface2)
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("${ext.name} v${ext.version}", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                Text(ext.description.ifBlank { ext.author }, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                ext.pendingUpdateVersion?.let {
                                    Text("Update available: v$it", color = FaserfDarkColors.Warn, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            if (ext.schema.isNotEmpty()) {
                                OutlinedButton(onClick = { editingExt = ext }) { Text(androidx.compose.ui.res.stringResource(de.faserf.mediahub.R.string.media_ext_settings), fontSize = 11.sp) }
                            }
                            Switch(checked = ext.enabled, onCheckedChange = { next ->
                                scope.launch {
                                    client.toggleEnabled(ext.id, next)
                                    reload()
                                }
                            })
                            TextButton(onClick = {
                                scope.launch {
                                    statusMsg = client.uninstall(ext.id).fold({ "Removed ${ext.name}" }, { it.message ?: "Remove failed" })
                                    reload()
                                }
                            }) { Text(androidx.compose.ui.res.stringResource(de.faserf.mediahub.R.string.media_ext_remove), color = M3ExpressiveTokens.AccentDanger, fontSize = 11.sp) }
                        }
                    }
                }

                if (snapshot.available.isNotEmpty()) {
                    item(key = "avail_hdr") {
                        Text("Available to Install (${snapshot.available.size})", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                    items(snapshot.available, key = { "avail_${it.id}" }) { ext ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(M3ExpressiveTokens.SurfaceContainerLow)
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("${ext.name} v${ext.version}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(ext.description.ifBlank { ext.author }, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, maxLines = 2)
                            }
                            Button(onClick = {
                                scope.launch {
                                    statusMsg = client.installById(ext.id).fold({ "Installed ${ext.name}" }, { it.message ?: "Install failed" })
                                    reload()
                                }
                            }) { Text(androidx.compose.ui.res.stringResource(de.faserf.mediahub.R.string.media_ext_install), fontSize = 11.sp) }
                        }
                    }
                }
            }
        }
    }

    editingExt?.let { ext ->
        val draft = remember(ext.id) {
            mutableStateMapOf<String, String>().apply {
                ext.schema.forEach { f -> put(f.key, ext.settings[f.key] ?: f.defaultValue) }
            }
        }
        AlertDialog(
            onDismissRequest = { editingExt = null },
            containerColor = FaserfDarkColors.Surface2,
            title = { Text("${ext.name} Settings", color = Color.White) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ext.schema.forEach { field ->
                        if (field.type == "boolean" || field.type == "bool") {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text(field.label, color = Color.White, modifier = Modifier.weight(1f), fontSize = 13.sp)
                                Switch(
                                    checked = draft[field.key].equals("true", ignoreCase = true),
                                    onCheckedChange = { draft[field.key] = it.toString() },
                                )
                            }
                        } else {
                            OutlinedTextField(
                                value = draft[field.key].orEmpty(),
                                onValueChange = { draft[field.key] = it },
                                label = { Text(field.label) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        statusMsg = client.saveSettings(ext.id, draft.toMap())
                            .fold({ "Saved settings for ${ext.name}" }, { it.message ?: "Save failed" })
                        editingExt = null
                        reload()
                    }
                }) { Text(androidx.compose.ui.res.stringResource(de.faserf.mediahub.R.string.media_ext_save)) }
            },
            dismissButton = { TextButton(onClick = { editingExt = null }) { Text(androidx.compose.ui.res.stringResource(de.faserf.mediahub.R.string.media_ext_cancel)) } },
        )
    }
}
