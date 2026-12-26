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
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MusicNote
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
import androidx.compose.ui.draw.alpha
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
import de.faserf.designsystem.components.LocalBottomBarInsetDp
import de.faserf.designsystem.shell.FaserfVirtualAppShell
import de.faserf.designsystem.shell.FaserfVirtualTab
import de.faserf.designsystem.stage.FaserfGlassAmbientStage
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
    onSelectCategory: (PluginStoreCategoryFilter) -> Unit = {},
    onSelectPlugin: (String?) -> Unit,
    onTogglePluginEnabled: (String, Boolean) -> Unit,
    onSavePluginConfig: (String, Map<String, Any?>, Map<String, String?>) -> Unit,
    onResetPluginConfig: (String) -> Unit,
    onExportPluginConfig: (String) -> Unit,
    onUninstallPlugin: (String) -> Unit,
    onReinstallPlugin: (String) -> Unit = {},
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
    val shellTabs = visibleTabs.map { tab ->
        val (icon, label) = when (tab) {
            PluginStoreTab.APPS -> Icons.Default.Apps to stringResource(R.string.plugin_store_tab_apps)
            PluginStoreTab.OFFICIAL -> Icons.Default.Extension to stringResource(
                if (unifiedMode) R.string.plugin_store_tab_launcher_plugins else R.string.plugin_store_tab_official,
            )
            PluginStoreTab.AUDIO_EXTENSIONS -> Icons.Default.MusicNote to stringResource(R.string.plugin_store_tab_audio)
            PluginStoreTab.GITHUB_PLUGINS -> Icons.Default.Code to stringResource(R.string.plugin_store_tab_github)
            PluginStoreTab.AI_STUDIO -> Icons.Default.AutoAwesome to stringResource(R.string.plugin_store_tab_ai)
        }
        FaserfVirtualTab(tab.name, label, icon)
    }

    FaserfGlassAmbientStage(
        modifier = modifier.fillMaxSize(),
        accentPrimary = M3ExpressiveTokens.AccentPrimary,
    ) {
        FaserfVirtualAppShell(
            title = stringResource(R.string.plugin_store_title),
            accentColor = M3ExpressiveTokens.AccentPrimary,
            isTv = false,
            isSyncing = state.isSyncing,
            onBack = onBackHome,
            tabs = shellTabs,
            selectedTabId = state.activeTab.name,
            onSelectTab = { id ->
                PluginStoreTab.entries.firstOrNull { it.name == id }?.let(onSelectTab)
            },
            transparentBackground = true,
            actions = {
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
                IconButton(onClick = onSyncNow, enabled = !state.isSyncing) {
                    Icon(Icons.Default.Sync, contentDescription = stringResource(R.string.plugin_store_sync_now), tint = Color.White)
                }
            },
        ) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {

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
                contentPadding = PaddingValues(top = 4.dp, bottom = LocalBottomBarInsetDp.current + 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (state.activeTab) {
                    PluginStoreTab.APPS -> Unit

                    PluginStoreTab.OFFICIAL -> {
                        item {
                            FaserfGlassChipRow(modifier = Modifier.fillMaxWidth()) {
                                PluginStoreCategoryFilter.entries.forEach { cat ->
                                    val label = when (cat) {
                                        PluginStoreCategoryFilter.ALL -> stringResource(R.string.plugin_store_cat_all)
                                        PluginStoreCategoryFilter.VIRTUAL_APPS -> stringResource(R.string.plugin_store_cat_virtual_apps)
                                        PluginStoreCategoryFilter.INTERFACES -> stringResource(R.string.plugin_store_cat_interfaces)
                                        PluginStoreCategoryFilter.SYSTEM -> stringResource(R.string.plugin_store_cat_system)
                                        PluginStoreCategoryFilter.MEDIA_AUDIO -> stringResource(R.string.plugin_store_cat_media_audio)
                                        PluginStoreCategoryFilter.COMMUNITY_AI -> stringResource(R.string.plugin_store_cat_community_ai)
                                    }
                                    FaserfGlassChip(
                                        label = label,
                                        selected = state.selectedCategory == cat,
                                        accentColor = M3ExpressiveTokens.AccentPrimary,
                                        onClick = { onSelectCategory(cat) },
                                    )
                                }
                            }
                        }
                        item {
                            Text(stringResource(R.string.plugin_store_section_official), color = M3ExpressiveTokens.OnSurfaceMuted, style = MaterialTheme.typography.labelMedium)
                        }
                        if (state.filteredOfficialPlugins.isEmpty()) {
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
                        items(state.filteredOfficialPlugins, key = { it.slug }) { item ->
                            PhonePluginCard(
                                item = item,
                                onConfigure = { onSelectPlugin(item.slug) },
                                onToggle = { checked -> onTogglePluginEnabled(item.slug, checked) },
                                onAiCustomize = { onPersonalizeAiPlugin(item.slug, "Polish mobile defaults") },
                                onUninstall = if (PluginStoreCardHelpers.showsUninstallReinstallButton(item)) {
                                    { onUninstallPlugin(item.slug) }
                                } else null,
                                onReinstall = { onReinstallPlugin(item.slug) },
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
                                PhonePluginCard(item, { onSelectPlugin(item.slug) }, { onTogglePluginEnabled(item.slug, it) }, { onPersonalizeAiPlugin(item.slug, "Polish mobile defaults") }, { onUninstallPlugin(item.slug) }, { onReinstallPlugin(item.slug) })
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
    onReinstall: (() -> Unit)? = null,
) {
    val cardAlpha = if (item.isSupportedOnCurrentPlatform && item.installed) 1f else 0.58f
    Surface(color = M3ExpressiveTokens.SurfaceContainer, shape = RoundedCornerShape(M3ExpressiveTokens.RadiusMd), modifier = Modifier.fillMaxWidth().alpha(cardAlpha)) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(item.displayTitle, color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (item.installed && item.isSupportedOnCurrentPlatform) {
                    Switch(checked = item.isEnabled, onCheckedChange = onToggle, enabled = !item.coreProtected)
                }
            }
            Text(item.manifest.description, color = M3ExpressiveTokens.OnSurfaceMuted, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (item.isRemoteRelay && item.companionRequirements.isNotEmpty()) {
                Text(
                    stringResource(R.string.plugin_store_requires_companion, item.companionRequirements.joinToString(", ")),
                    color = M3ExpressiveTokens.AccentPrimary,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            PluginMetaBadgesRow(item = item)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!item.installed && onReinstall != null) {
                    Button(onClick = onReinstall, colors = pluginPrimaryButtonColors()) { Text(stringResource(R.string.plugin_store_reinstall)) }
                } else {
                    AssistChip(onClick = onConfigure, colors = pluginGlassChipColors(), border = pluginGlassChipBorder(), label = { Text(stringResource(R.string.plugin_store_configure)) })
                    AssistChip(onClick = onAiCustomize, colors = pluginGlassChipColors(), border = pluginGlassChipBorder(), label = { Text(stringResource(R.string.plugin_store_ai_customize)) })
                    if (onUninstall != null && !item.coreProtected) {
                        AssistChip(onClick = onUninstall, colors = pluginGlassChipColors(), border = pluginGlassChipBorder(), label = { Text(stringResource(R.string.plugin_store_uninstall)) })
                    }
                }
            }
        }
    }
}
