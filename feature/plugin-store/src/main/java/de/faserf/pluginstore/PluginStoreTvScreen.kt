package de.faserf.pluginstore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.plugin.RemotePluginPackage

/**
 * 10-ft `TV_TONAL_GLASS` D-Pad surface for the SmartHome Launcher Store (`faserf-app://store`).
 */
@Composable
fun PluginStoreTvScreen(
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
    topContentInset: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    var repoUrlDraft by remember { mutableStateOf("") }
    var aiPromptDraft by remember { mutableStateOf(state.aiStudio.prompt) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF060E1F), PluginStoreDesign.SurfaceBase, Color(0xFF0A1429)),
                ),
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topContentInset + 22.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FaserfTvTokens.ShelfStartDp.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TvPillButton("Back", Icons.AutoMirrored.Filled.ArrowBack, false, onBackHome)
                Icon(Icons.Default.Storefront, null, tint = PluginStoreDesign.AccentPrimary, modifier = Modifier.size(28.dp))
                Column {
                    Text("Store", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text("Plugins, Audio Extensions & AI Studio", color = PluginStoreDesign.AccentSecondary, fontSize = 11.sp)
                }
            }

            LazyRow(
                contentPadding = PaddingValues(horizontal = FaserfTvTokens.ShelfStartDp.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(PluginStoreTab.entries) { tab ->
                    val icon = when (tab) {
                        PluginStoreTab.OFFICIAL -> Icons.Default.Extension
                        PluginStoreTab.AUDIO_EXTENSIONS -> Icons.Default.MusicNote
                        PluginStoreTab.GITHUB_PLUGINS -> Icons.Default.Code
                        PluginStoreTab.AI_STUDIO -> Icons.Default.AutoAwesome
                    }
                    TvPillButton(tab.label, icon, state.activeTab == tab) { onSelectTab(tab) }
                }
            }

            state.errorMessage?.let { msg ->
                Text(msg, color = PluginStoreDesign.AccentDanger, fontSize = 12.sp, modifier = Modifier.padding(horizontal = FaserfTvTokens.ShelfStartDp.dp))
            }
            state.statusMessage?.let { msg ->
                Text(msg, color = PluginStoreDesign.AccentPositive, fontSize = 12.sp, modifier = Modifier.padding(horizontal = FaserfTvTokens.ShelfStartDp.dp))
            }

            state.pendingApproval?.let { pending ->
                GlassSurface(
                    tier = FaserfGlassTier.TV_TONAL_GLASS,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = FaserfTvTokens.ShelfStartDp.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Permission Escalation: ${pending.pkg.manifest.name}", color = PluginStoreDesign.AccentWarning, fontWeight = FontWeight.Bold)
                        Text(
                            "New permissions: ${pending.diff.addedPermissions.joinToString { it.wireName }.ifEmpty { "none" }} · " +
                                "Domains: ${pending.diff.addedDomains.joinToString().ifEmpty { "none" }}",
                            color = Color.White,
                            fontSize = 12.sp,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TvPillButton("Approve & Install", Icons.Default.Extension, true, onConfirmPendingInstall)
                            TvPillButton("Cancel", Icons.Default.Delete, false, onDismissPendingInstall)
                        }
                    }
                }
            }

            val selected = state.selectedPlugin
            if (selected != null) {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = FaserfTvTokens.ShelfStartDp.dp, vertical = 4.dp),
                    modifier = Modifier.weight(1f),
                ) {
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
                    contentPadding = PaddingValues(horizontal = FaserfTvTokens.ShelfStartDp.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    when (state.activeTab) {
                        PluginStoreTab.OFFICIAL -> {
                            items(state.officialPlugins, key = { it.slug }) { item ->
                                TvPluginCard(
                                    item = item,
                                    onConfigure = { onSelectPlugin(item.slug) },
                                    onToggle = { onTogglePluginEnabled(item.slug, !item.isEnabled) },
                                    onAiCustomize = { onPersonalizeAiPlugin(item.slug, "Optimize defaults for TV") },
                                    onUninstall = null,
                                )
                            }
                        }

                        PluginStoreTab.AUDIO_EXTENSIONS -> {
                            item { TvPillButton("Sync Media Hub Extensions", Icons.Default.MusicNote, false, onRefreshAudioExtensions) }
                            items(state.liveAudioExtensions, key = { "live_${it.id}" }) { ext ->
                                GlassSurface(tier = FaserfGlassTier.TV_TONAL_GLASS, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${ext.name} ${ext.version}", color = Color.White, fontWeight = FontWeight.SemiBold)
                                            Text(ext.description, color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        TvPillButton(if (ext.enabled) "Disable" else "Enable", Icons.Default.Settings, ext.enabled) {
                                            onToggleAudioExtension(ext.id, !ext.enabled)
                                        }
                                    }
                                }
                            }
                            items(state.audioCatalog, key = { "cat_${it.id}" }) { cat ->
                                GlassSurface(tier = FaserfGlassTier.TV_TONAL_GLASS, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text("${cat.name} v${cat.version}", color = Color.White, fontWeight = FontWeight.SemiBold)
                                        Text(cat.description, color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp)
                                    }
                                }
                            }
                        }

                        PluginStoreTab.GITHUB_PLUGINS -> {
                            item {
                                TvInputRow(
                                    value = repoUrlDraft,
                                    placeholder = "https://github.com/owner/repo",
                                    buttonLabel = "Add Repo",
                                    onValueChange = { repoUrlDraft = it },
                                    onSubmit = { onAddGitHubRepo(repoUrlDraft) },
                                )
                            }
                            items(state.availableRemotePackages, key = { "remote_${it.manifest.slug}" }) { pkg ->
                                GlassSurface(tier = FaserfGlassTier.TV_TONAL_GLASS, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${pkg.manifest.name} v${pkg.manifest.version}", color = Color.White, fontWeight = FontWeight.SemiBold)
                                            Text(pkg.manifest.description, color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp)
                                        }
                                        TvPillButton("Install", Icons.Default.Extension, true) {
                                            onRequestInstallRemote(state.githubRepoUrls.lastOrNull().orEmpty(), pkg)
                                        }
                                    }
                                }
                            }
                            items(state.installedThirdPartyPlugins, key = { "tp_${it.slug}" }) { item ->
                                TvPluginCard(
                                    item = item,
                                    onConfigure = { onSelectPlugin(item.slug) },
                                    onToggle = { onTogglePluginEnabled(item.slug, !item.isEnabled) },
                                    onAiCustomize = { onPersonalizeAiPlugin(item.slug, "Refine labels for TV") },
                                    onUninstall = { onUninstallPlugin(item.slug) },
                                )
                            }
                        }

                        PluginStoreTab.AI_STUDIO -> {
                            item {
                                TvInputRow(
                                    value = aiPromptDraft,
                                    placeholder = "Describe a plugin to generate...",
                                    buttonLabel = if (state.aiStudio.isGenerating) "Working..." else "Generate",
                                    onValueChange = { aiPromptDraft = it },
                                    onSubmit = { onGenerateAiPlugin(aiPromptDraft) },
                                )
                            }
                            state.aiStudio.previewDocument?.let { doc ->
                                item {
                                    GlassSurface(tier = FaserfGlassTier.TV_TONAL_GLASS, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            PluginDslRenderer(document = doc)
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                TvPillButton("Install Locally", Icons.Default.Extension, true, onInstallGeneratedAiBundle)
                                                TvPillButton("Export ZIP", Icons.Default.Code, false, onExportGeneratedAiZip)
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
private fun TvPluginCard(
    item: PluginCardItem,
    onConfigure: () -> Unit,
    onToggle: () -> Unit,
    onAiCustomize: () -> Unit,
    onUninstall: (() -> Unit)?,
) {
    GlassSurface(
        tier = FaserfGlassTier.TV_TONAL_GLASS,
        shape = RoundedCornerShape(PluginStoreDesign.CardRadius),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.displayTitle, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    if (item.isProtected) {
                        Icon(Icons.Default.Lock, contentDescription = "Built-in protected", tint = PluginStoreDesign.AccentSecondary, modifier = Modifier.size(14.dp))
                    }
                }
                Text(item.manifest.description, color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(modifier = Modifier.size(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvPillButton("Configure", Icons.Default.Settings, false, onConfigure)
                TvPillButton(if (item.isEnabled) "On" else "Off", Icons.Default.Extension, item.isEnabled, onToggle)
                TvPillButton("AI", Icons.Default.AutoAwesome, false, onAiCustomize)
                if (onUninstall != null && !item.isProtected) {
                    TvPillButton("Remove", Icons.Default.Delete, false, onUninstall)
                }
            }
        }
    }
}

@Composable
private fun TvInputRow(
    value: String,
    placeholder: String,
    buttonLabel: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        GlassSurface(tier = FaserfGlassTier.TV_TONAL_GLASS, shape = RoundedCornerShape(PluginStoreDesign.PillRadius), modifier = Modifier.weight(1f)) {
            Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (value.isEmpty()) Text(placeholder, color = Color.White.copy(alpha = 0.48f), fontSize = 13.sp)
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                    cursorBrush = SolidColor(PluginStoreDesign.AccentPrimary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        TvPillButton(buttonLabel, Icons.Default.AutoAwesome, true, onSubmit)
    }
}

@Composable
private fun TvPillButton(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(PluginStoreDesign.PillRadius)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) PluginStoreDesign.AccentPrimary.copy(alpha = 0.28f) else PluginStoreDesign.PillFill,
            focusedContainerColor = FaserfTvTokens.FocusFill,
            contentColor = Color.White,
            focusedContentColor = FaserfTvTokens.FocusInverseText,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, if (selected) PluginStoreDesign.AccentPrimary else PluginStoreDesign.CardBorder)),
            focusedBorder = Border(BorderStroke(2.dp, Color.White)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = FaserfTvTokens.FocusScale),
    ) {
        Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp))
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}
