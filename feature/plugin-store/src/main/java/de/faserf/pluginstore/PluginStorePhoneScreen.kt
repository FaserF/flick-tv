package de.faserf.pluginstore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.common.M3ExpressiveTokens
import de.faserf.plugin.RemotePluginPackage

/**
 * Clean `M3 Expressive` Smartphone variant for the SmartHome Launcher Store.
 * Omitted on TV-only builds via [PluginStoreAdaptiveHost].
 */
@Composable
fun PluginStorePhoneScreen(
    state: PluginStoreUiState,
    onSelectTab: (PluginStoreTab) -> Unit,
    onSelectPlugin: (String?) -> Unit,
    onTogglePluginEnabled: (String, Boolean) -> Unit,
    onSavePluginConfig: (String, Map<String, Any?>, Map<String, String?>) -> Unit,
    onResetPluginConfig: (String) -> Unit,
    onExportPluginConfig: (String) -> Unit,
    onUninstallPlugin: (String) -> Unit,
    onRefreshAudioExtensions: () -> Unit,
    onToggleAudioExtension: (String, Boolean) -> Unit,
    onAddGitHubRepo: (String) -> Unit,
    onRequestInstallRemote: (String, RemotePluginPackage) -> Unit,
    onConfirmPendingInstall: () -> Unit,
    onDismissPendingInstall: () -> Unit,
    onGenerateAiPlugin: (String) -> Unit,
    onPersonalizeAiPlugin: (String, String) -> Unit,
    onInstallGeneratedAiBundle: () -> Unit,
    onExportGeneratedAiZip: () -> Unit,
    onBackHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var repoUrlDraft by remember { mutableStateOf("") }
    var aiPromptDraft by remember { mutableStateOf(state.aiStudio.prompt) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(M3ExpressiveTokens.SurfaceContainerLow, M3ExpressiveTokens.SurfaceBase)))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IconButton(onClick = onBackHome) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = M3ExpressiveTokens.OnSurface)
            }
            Column {
                Text("Store", color = M3ExpressiveTokens.OnSurface, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Plugins, Audio Extensions & AI Studio", color = M3ExpressiveTokens.AccentPrimary, style = MaterialTheme.typography.labelSmall)
            }
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(PluginStoreTab.entries) { tab ->
                FilterChip(selected = state.activeTab == tab, onClick = { onSelectTab(tab) }, label = { Text(tab.label) })
            }
        }

        state.errorMessage?.let { Text(it, color = M3ExpressiveTokens.AccentDanger, style = MaterialTheme.typography.bodySmall) }
        state.statusMessage?.let { Text(it, color = M3ExpressiveTokens.AccentPositive, style = MaterialTheme.typography.bodySmall) }

        state.pendingApproval?.let { pending ->
            Surface(color = M3ExpressiveTokens.SurfaceContainerHigh, shape = RoundedCornerShape(M3ExpressiveTokens.RadiusMd), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Approve Permissions: ${pending.pkg.manifest.name}", color = M3ExpressiveTokens.AccentWarning, fontWeight = FontWeight.Bold)
                    Text(
                        "Permissions: ${pending.diff.addedPermissions.joinToString { it.wireName }.ifEmpty { "none" }}",
                        color = M3ExpressiveTokens.OnSurface,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onConfirmPendingInstall) { Text("Install") }
                        OutlinedButton(onClick = onDismissPendingInstall) { Text("Cancel") }
                    }
                }
            }
        }

        val selected = state.selectedPlugin
        if (selected != null) {
            LazyColumn(modifier = Modifier.weight(1f)) {
                item {
                    PluginConfigForm(
                        item = selected,
                        validationErrors = state.validationErrors,
                        onSave = { opts, secrets -> onSavePluginConfig(selected.slug, opts, secrets) },
                        onReset = { onResetPluginConfig(selected.slug) },
                        onExportJson = { onExportPluginConfig(selected.slug) },
                        onClose = { onSelectPlugin(null) },
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (state.activeTab) {
                    PluginStoreTab.OFFICIAL -> {
                        items(state.officialPlugins, key = { it.slug }) { item ->
                            PhonePluginCard(
                                item = item,
                                onConfigure = { onSelectPlugin(item.slug) },
                                onToggle = { checked -> onTogglePluginEnabled(item.slug, checked) },
                                onAiCustomize = { onPersonalizeAiPlugin(item.slug, "Polish mobile defaults") },
                                onUninstall = null,
                            )
                        }
                    }

                    PluginStoreTab.AUDIO_EXTENSIONS -> {
                        item { AssistChip(onClick = onRefreshAudioExtensions, label = { Text("Sync Media Hub Extensions") }) }
                        items(state.liveAudioExtensions, key = { "live_${it.id}" }) { ext ->
                            Surface(color = M3ExpressiveTokens.SurfaceContainer, shape = RoundedCornerShape(M3ExpressiveTokens.RadiusMd), modifier = Modifier.fillMaxWidth()) {
                                Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${ext.name} ${ext.version}", color = Color.White, fontWeight = FontWeight.SemiBold)
                                        Text(ext.description, color = M3ExpressiveTokens.OnSurfaceMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Switch(checked = ext.enabled, onCheckedChange = { onToggleAudioExtension(ext.id, it) })
                                }
                            }
                        }
                        items(state.audioCatalog, key = { "cat_${it.id}" }) { cat ->
                            Surface(color = M3ExpressiveTokens.SurfaceContainer, shape = RoundedCornerShape(M3ExpressiveTokens.RadiusMd), modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text("${cat.name} v${cat.version}", color = Color.White, fontWeight = FontWeight.SemiBold)
                                    Text(cat.description, color = M3ExpressiveTokens.OnSurfaceMuted, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }

                    PluginStoreTab.GITHUB_PLUGINS -> {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(value = repoUrlDraft, onValueChange = { repoUrlDraft = it }, label = { Text("GitHub Repository URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Button(onClick = { onAddGitHubRepo(repoUrlDraft) }) { Text("Add Repository") }
                            }
                        }
                        items(state.availableRemotePackages, key = { "remote_${it.manifest.slug}" }) { pkg ->
                            Surface(color = M3ExpressiveTokens.SurfaceContainer, shape = RoundedCornerShape(M3ExpressiveTokens.RadiusMd), modifier = Modifier.fillMaxWidth()) {
                                Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${pkg.manifest.name} v${pkg.manifest.version}", color = Color.White, fontWeight = FontWeight.SemiBold)
                                        Text(pkg.manifest.description, color = M3ExpressiveTokens.OnSurfaceMuted, style = MaterialTheme.typography.bodySmall)
                                    }
                                    Button(onClick = { onRequestInstallRemote(state.githubRepoUrls.lastOrNull().orEmpty(), pkg) }) { Text("Install") }
                                }
                            }
                        }
                        items(state.installedThirdPartyPlugins, key = { "tp_${it.slug}" }) { item ->
                            PhonePluginCard(
                                item = item,
                                onConfigure = { onSelectPlugin(item.slug) },
                                onToggle = { checked -> onTogglePluginEnabled(item.slug, checked) },
                                onAiCustomize = { onPersonalizeAiPlugin(item.slug, "Polish mobile defaults") },
                                onUninstall = { onUninstallPlugin(item.slug) },
                            )
                        }
                    }

                    PluginStoreTab.AI_STUDIO -> {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(value = aiPromptDraft, onValueChange = { aiPromptDraft = it }, label = { Text("Describe a new plugin") }, modifier = Modifier.fillMaxWidth())
                                Button(onClick = { onGenerateAiPlugin(aiPromptDraft) }) {
                                    Text(if (state.aiStudio.isGenerating) "Generating..." else "Generate Plugin")
                                }
                            }
                        }
                        state.aiStudio.previewDocument?.let { doc ->
                            item {
                                Surface(color = M3ExpressiveTokens.SurfaceContainer, shape = RoundedCornerShape(M3ExpressiveTokens.RadiusMd), modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        PluginDslRenderer(document = doc)
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(onClick = onInstallGeneratedAiBundle) { Text("Install") }
                                            OutlinedButton(onClick = onExportGeneratedAiZip) { Text("Export ZIP") }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhonePluginCard(
    item: PluginCardItem,
    onConfigure: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onAiCustomize: () -> Unit,
    onUninstall: (() -> Unit)?,
) {
    Surface(color = M3ExpressiveTokens.SurfaceContainer, shape = RoundedCornerShape(M3ExpressiveTokens.RadiusMd), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.displayTitle, color = Color.White, fontWeight = FontWeight.SemiBold)
                    if (item.isProtected) {
                        Icon(Icons.Default.Lock, "Built-in protected", tint = M3ExpressiveTokens.AccentSecondary, modifier = Modifier.size(14.dp))
                    }
                }
                Switch(checked = item.isEnabled, onCheckedChange = onToggle)
            }
            Text(item.manifest.description, color = M3ExpressiveTokens.OnSurfaceMuted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = onConfigure, label = { Text("Configure") })
                AssistChip(onClick = onAiCustomize, label = { Text("AI Customize") })
                if (onUninstall != null && !item.isProtected) {
                    AssistChip(onClick = onUninstall, label = { Text("Uninstall") })
                }
            }
        }
    }
}
