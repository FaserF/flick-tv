package de.faserf.pluginstore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.designsystem.components.FaserfEmptyStateCard
import de.faserf.designsystem.components.FaserfGlassChip
import de.faserf.designsystem.components.FaserfGlassChipRow
import de.faserf.plugin.RemotePluginPackage
import org.json.JSONObject

/**
 * Clean `M3 Expressive` Smartphone variant for the SmartHome Launcher Unified Store Hub.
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
    onSyncNow: () -> Unit = {},
    appsTabContent: (@Composable () -> Unit)? = null,
    onBackHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var repoUrlDraft by remember { mutableStateOf("") }
    var aiPromptDraft by remember { mutableStateOf(state.aiStudio.prompt) }
    val unifiedMode = appsTabContent != null
    val visibleTabs = if (unifiedMode) PluginStoreTab.UNIFIED_TABS else PluginStoreTab.PLUGIN_ONLY_TABS

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(M3ExpressiveTokens.SurfaceContainerLow, M3ExpressiveTokens.SurfaceBase)))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconButton(onClick = onBackHome) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.plugin_store_back), tint = M3ExpressiveTokens.OnSurface)
                }
                Column {
                    Text(stringResource(R.string.plugin_store_title), color = M3ExpressiveTokens.OnSurface, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.plugin_store_subtitle), color = M3ExpressiveTokens.AccentPrimary, style = MaterialTheme.typography.labelSmall)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = {
                    val stateJson = JSONObject()
                        .put("initialTab", state.activeTab.name.lowercase())
                        .put("initialAppId", state.selectedPlugin?.slug.orEmpty())
                        .toString()
                    UniversalHandoffBridgeHost.instance?.requestHandoff(
                        UniversalHandoffPayload(
                            kind = HandoffContentKind.VIRTUAL_APP,
                            title = state.selectedPlugin?.manifest?.name ?: "Plugin Store",
                            virtualAppId = "store",
                            virtualAppRoute = "faserf-app://store",
                            virtualAppStateJson = stateJson,
                        ),
                        state.selectedPlugin?.manifest?.name ?: "Plugin Store",
                    )
                }) {
                    Icon(Icons.Default.Cast, contentDescription = "Handoff Store", tint = M3ExpressiveTokens.AccentPrimary)
                }
                AssistChip(
                    onClick = onSyncNow,
                    enabled = !state.isSyncing,
                    colors = pluginGlassChipColors(),
                    border = pluginGlassChipBorder(),
                    leadingIcon = { Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text(stringResource(if (state.isSyncing) R.string.plugin_store_syncing else R.string.plugin_store_sync_now)) },
                )
            }
        }

        FaserfGlassChipRow(modifier = Modifier.fillMaxWidth()) {
            visibleTabs.forEach { tab ->
                val label = when {
                    tab == PluginStoreTab.APPS -> stringResource(R.string.plugin_store_tab_apps)
                    tab == PluginStoreTab.OFFICIAL && unifiedMode -> stringResource(R.string.plugin_store_tab_launcher_plugins)
                    tab == PluginStoreTab.OFFICIAL -> stringResource(R.string.plugin_store_tab_official)
                    tab == PluginStoreTab.AUDIO_EXTENSIONS -> stringResource(R.string.plugin_store_tab_audio)
                    tab == PluginStoreTab.GITHUB_PLUGINS -> stringResource(R.string.plugin_store_tab_github)
                    else -> stringResource(R.string.plugin_store_tab_ai)
                }
                FaserfGlassChip(
                    label = label,
                    selected = state.activeTab == tab,
                    onClick = { onSelectTab(tab) },
                    accentColor = M3ExpressiveTokens.AccentPrimary,
                )
            }
        }

        state.errorMessage?.let { Text(it, color = M3ExpressiveTokens.AccentDanger, style = MaterialTheme.typography.bodySmall) }
        state.statusMessage?.let { Text(it, color = M3ExpressiveTokens.AccentPositive, style = MaterialTheme.typography.bodySmall) }

        state.pendingApproval?.let { pending ->
            Surface(color = M3ExpressiveTokens.SurfaceContainerHigh, shape = RoundedCornerShape(M3ExpressiveTokens.RadiusMd), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.plugin_store_approve_permissions, pending.pkg.manifest.name), color = M3ExpressiveTokens.AccentWarning, fontWeight = FontWeight.Bold)
                    val perms = pending.diff.addedPermissions.joinToString { it.wireName }.ifEmpty { stringResource(R.string.plugin_store_none) }
                    Text(stringResource(R.string.plugin_store_permissions_list, perms), color = M3ExpressiveTokens.OnSurface, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onConfirmPendingInstall, colors = pluginPrimaryButtonColors()) { Text(stringResource(R.string.plugin_store_install)) }
                        OutlinedButton(onClick = onDismissPendingInstall, colors = pluginOutlinedButtonColors(), border = pluginGlassChipBorder()) { Text(stringResource(R.string.plugin_store_cancel)) }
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
        } else if (state.activeTab == PluginStoreTab.APPS && appsTabContent != null) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) { appsTabContent() }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (state.activeTab) {
                    PluginStoreTab.APPS -> Unit

                    PluginStoreTab.OFFICIAL -> {
                        item {
                            Text(stringResource(R.string.plugin_store_section_official), color = M3ExpressiveTokens.OnSurfaceMuted, style = MaterialTheme.typography.labelMedium)
                        }
                        if (state.officialPlugins.isEmpty()) {
                            item {
                                FaserfEmptyStateCard(
                                    title = stringResource(R.string.plugin_store_section_official),
                                    icon = Icons.Default.Extension,
                                    accentColor = M3ExpressiveTokens.AccentPrimary,
                                    actionLabel = stringResource(R.string.plugin_store_sync_now),
                                    onAction = onSyncNow,
                                    compact = true,
                                )
                            }
                        }
                        items(state.officialPlugins, key = { it.slug }) { item ->
                            PhonePluginCard(
                                item = item,
                                onConfigure = { onSelectPlugin(item.slug) },
                                onToggle = { checked -> onTogglePluginEnabled(item.slug, checked) },
                                onAiCustomize = { onPersonalizeAiPlugin(item.slug, "Polish mobile defaults") },
                                onUninstall = null,
                            )
                        }
                        if (unifiedMode) {
                            item {
                                Text(stringResource(R.string.plugin_store_section_third_party), color = M3ExpressiveTokens.OnSurfaceMuted, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp))
                            }
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = repoUrlDraft,
                                        onValueChange = { repoUrlDraft = it },
                                        label = { Text(stringResource(R.string.plugin_store_github_url_label)) },
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp),
                                        colors = pluginGlassFieldColors(),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Button(onClick = { onAddGitHubRepo(repoUrlDraft) }, colors = pluginPrimaryButtonColors()) { Text(stringResource(R.string.plugin_store_add_repo)) }
                                }
                            }
                            items(state.availableRemotePackages, key = { "u_remote_${it.manifest.slug}" }) { pkg ->
                                PhoneRemotePackageCard(pkg, pkg.repo.htmlUrl, onRequestInstallRemote)
                            }
                            items(state.installedThirdPartyPlugins, key = { "u_tp_${it.slug}" }) { item ->
                                PhonePluginCard(item, { onSelectPlugin(item.slug) }, { onTogglePluginEnabled(item.slug, it) }, { onPersonalizeAiPlugin(item.slug, "Polish mobile defaults") }, { onUninstallPlugin(item.slug) })
                            }
                        }
                    }

                    PluginStoreTab.AUDIO_EXTENSIONS -> {
                        item {
                            AssistChip(
                                onClick = onRefreshAudioExtensions,
                                colors = pluginGlassChipColors(),
                                border = pluginGlassChipBorder(),
                                label = { Text(stringResource(R.string.plugin_store_sync_audio)) },
                            )
                        }
                        if (state.liveAudioExtensions.isEmpty() && state.audioCatalog.isEmpty()) {
                            item {
                                FaserfEmptyStateCard(
                                    title = stringResource(R.string.plugin_store_tab_audio),
                                    icon = Icons.Default.Extension,
                                    accentColor = M3ExpressiveTokens.AccentPrimary,
                                    actionLabel = stringResource(R.string.plugin_store_sync_audio),
                                    onAction = onRefreshAudioExtensions,
                                    compact = true,
                                )
                            }
                        }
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
                                OutlinedTextField(
                                    value = repoUrlDraft,
                                    onValueChange = { repoUrlDraft = it },
                                    label = { Text(stringResource(R.string.plugin_store_github_url_label)) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = pluginGlassFieldColors(),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Button(onClick = { onAddGitHubRepo(repoUrlDraft) }, colors = pluginPrimaryButtonColors()) { Text(stringResource(R.string.plugin_store_add_repo)) }
                            }
                        }
                        if (state.availableRemotePackages.isEmpty() && state.installedThirdPartyPlugins.isEmpty()) {
                            item {
                                FaserfEmptyStateCard(
                                    title = stringResource(R.string.plugin_store_tab_github),
                                    icon = Icons.Default.Extension,
                                    accentColor = M3ExpressiveTokens.AccentPrimary,
                                    compact = true,
                                )
                            }
                        }
                        items(state.availableRemotePackages, key = { "remote_${it.manifest.slug}" }) { pkg ->
                            PhoneRemotePackageCard(pkg, pkg.repo.htmlUrl, onRequestInstallRemote)
                        }
                        items(state.installedThirdPartyPlugins, key = { "tp_${it.slug}" }) { item ->
                            PhonePluginCard(item, { onSelectPlugin(item.slug) }, { onTogglePluginEnabled(item.slug, it) }, { onPersonalizeAiPlugin(item.slug, "Polish mobile defaults") }, { onUninstallPlugin(item.slug) })
                        }
                    }

                    PluginStoreTab.AI_STUDIO -> {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = aiPromptDraft,
                                    onValueChange = { aiPromptDraft = it },
                                    label = { Text(stringResource(R.string.plugin_store_ai_prompt_label)) },
                                    shape = RoundedCornerShape(14.dp),
                                    colors = pluginGlassFieldColors(),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Button(onClick = { onGenerateAiPlugin(aiPromptDraft) }, colors = pluginPrimaryButtonColors()) {
                                    Text(stringResource(if (state.aiStudio.isGenerating) R.string.plugin_store_ai_generating else R.string.plugin_store_ai_generate))
                                }
                            }
                        }
                        state.aiStudio.previewDocument?.let { doc ->
                            item {
                                Surface(color = M3ExpressiveTokens.SurfaceContainer, shape = RoundedCornerShape(M3ExpressiveTokens.RadiusMd), modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        PluginDslRenderer(document = doc)
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(onClick = onInstallGeneratedAiBundle, colors = pluginPrimaryButtonColors()) { Text(stringResource(R.string.plugin_store_install)) }
                                            OutlinedButton(onClick = onExportGeneratedAiZip, colors = pluginOutlinedButtonColors(), border = pluginGlassChipBorder()) { Text(stringResource(R.string.plugin_store_ai_export_zip)) }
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
private fun pluginGlassFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Color.White,
    unfocusedTextColor = Color.White,
    focusedContainerColor = Color.White.copy(alpha = 0.08f),
    unfocusedContainerColor = Color.White.copy(alpha = 0.05f),
    focusedBorderColor = M3ExpressiveTokens.AccentPrimary,
    unfocusedBorderColor = Color.White.copy(alpha = 0.22f),
    focusedLabelColor = M3ExpressiveTokens.AccentPrimary,
    unfocusedLabelColor = M3ExpressiveTokens.OnSurfaceSubtle,
    cursorColor = M3ExpressiveTokens.AccentPrimary,
)

@Composable
private fun pluginGlassChipColors() = AssistChipDefaults.assistChipColors(
    containerColor = Color.White.copy(alpha = 0.08f),
    labelColor = Color.White,
    leadingIconContentColor = M3ExpressiveTokens.AccentPrimary,
    disabledContainerColor = Color.White.copy(alpha = 0.04f),
    disabledLabelColor = Color.White.copy(alpha = 0.45f),
)

private fun pluginGlassChipBorder() = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f))

@Composable
private fun pluginPrimaryButtonColors() = ButtonDefaults.buttonColors(
    containerColor = M3ExpressiveTokens.AccentPrimary,
    contentColor = M3ExpressiveTokens.SurfaceBase,
    disabledContainerColor = Color.White.copy(alpha = 0.12f),
    disabledContentColor = Color.White.copy(alpha = 0.45f),
)

@Composable
private fun pluginOutlinedButtonColors() = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)

@Composable
private fun PhoneRemotePackageCard(
    pkg: RemotePluginPackage,
    repoUrl: String,
    onRequestInstallRemote: (String, RemotePluginPackage) -> Unit,
) {
    Surface(color = M3ExpressiveTokens.SurfaceContainer, shape = RoundedCornerShape(M3ExpressiveTokens.RadiusMd), modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("${pkg.manifest.name} v${pkg.manifest.version}", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(pkg.manifest.description, color = M3ExpressiveTokens.OnSurfaceMuted, style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = { onRequestInstallRemote(repoUrl, pkg) }, colors = pluginPrimaryButtonColors()) { Text(stringResource(R.string.plugin_store_install)) }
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
                        Icon(Icons.Default.Lock, stringResource(R.string.plugin_store_builtin_protected), tint = M3ExpressiveTokens.AccentSecondary, modifier = Modifier.size(14.dp))
                    }
                }
                Switch(checked = item.isEnabled, onCheckedChange = onToggle)
            }
            Text(item.manifest.description, color = M3ExpressiveTokens.OnSurfaceMuted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(onClick = onConfigure, colors = pluginGlassChipColors(), border = pluginGlassChipBorder(), label = { Text(stringResource(R.string.plugin_store_configure)) })
                AssistChip(onClick = onAiCustomize, colors = pluginGlassChipColors(), border = pluginGlassChipBorder(), label = { Text(stringResource(R.string.plugin_store_ai_customize)) })
                if (onUninstall != null && !item.isProtected) {
                    AssistChip(onClick = onUninstall, colors = pluginGlassChipColors(), border = pluginGlassChipBorder(), label = { Text(stringResource(R.string.plugin_store_uninstall)) })
                }
            }
        }
    }
}
