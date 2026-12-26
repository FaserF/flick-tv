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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Sync
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import de.faserf.common.ui.TvTextFieldKeyPolicy
import androidx.compose.ui.res.stringResource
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
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.designsystem.components.LocalBottomBarInsetDp
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.shell.FaserfVirtualAppShell
import de.faserf.designsystem.shell.FaserfVirtualTab
import de.faserf.designsystem.stage.FaserfGlassAmbientStage
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.plugin.RemotePluginPackage
import org.json.JSONObject

/**
 * 10-ft `TV_TONAL_GLASS` D-Pad surface for the SmartHome Launcher Unified Store Hub (`faserf-app://store`).
 */
@Composable
fun PluginStoreTvScreen(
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
    topContentInset: Dp = 0.dp,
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
        accentPrimary = PluginStoreDesign.AccentPrimary,
    ) {
        FaserfVirtualAppShell(
            title = stringResource(R.string.plugin_store_title),
            accentColor = PluginStoreDesign.AccentPrimary,
            isTv = true,
            isSyncing = state.isSyncing,
            onBack = onBackHome,
            tabs = shellTabs,
            selectedTabId = state.activeTab.name,
            onSelectTab = { id ->
                PluginStoreTab.entries.firstOrNull { it.name == id }?.let(onSelectTab)
            },
            transparentBackground = true,
            actions = {
                TvPillButton("Handoff", Icons.Default.Cast, false) {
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
                }
                TvPillButton(
                    label = stringResource(if (state.isSyncing) R.string.plugin_store_syncing else R.string.plugin_store_sync_now),
                    icon = Icons.Default.Sync,
                    selected = state.isSyncing,
                    onClick = onSyncNow,
                )
            },
        ) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {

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
                        Text(stringResource(R.string.plugin_store_permission_escalation, pending.pkg.manifest.name), color = PluginStoreDesign.AccentWarning, fontWeight = FontWeight.Bold)
                        val noneLabel = stringResource(R.string.plugin_store_none)
                        val perms = pending.diff.addedPermissions.joinToString { it.wireName }.ifEmpty { noneLabel }
                        val domains = pending.diff.addedDomains.joinToString().ifEmpty { noneLabel }
                        Text(stringResource(R.string.plugin_store_permissions_and_domains, perms, domains), color = Color.White, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TvPillButton(stringResource(R.string.plugin_store_approve_install), Icons.Default.Extension, true, onConfirmPendingInstall)
                            TvPillButton(stringResource(R.string.plugin_store_cancel), Icons.Default.Delete, false, onDismissPendingInstall)
                        }
                    }
                }
            }

            val selected = state.selectedPlugin
            if (selected != null) {
                LazyColumn(
                    contentPadding = PaddingValues(
                        start = FaserfTvTokens.ShelfStartDp.dp,
                        top = 4.dp,
                        end = FaserfTvTokens.ShelfStartDp.dp,
                        bottom = LocalBottomBarInsetDp.current + 20.dp,
                    ),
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
            } else if (state.activeTab == PluginStoreTab.APPS && appsTabContent != null) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = FaserfTvTokens.ShelfStartDp.dp)) {
                    appsTabContent()
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(
                        start = FaserfTvTokens.ShelfStartDp.dp,
                        top = 4.dp,
                        end = FaserfTvTokens.ShelfStartDp.dp,
                        bottom = LocalBottomBarInsetDp.current + 20.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    when (state.activeTab) {
                        PluginStoreTab.APPS -> Unit

                        PluginStoreTab.OFFICIAL -> {
                            item {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(PluginStoreCategoryFilter.entries, key = { it.id }) { cat ->
                                        val label = when (cat) {
                                            PluginStoreCategoryFilter.ALL -> stringResource(R.string.plugin_store_cat_all)
                                            PluginStoreCategoryFilter.VIRTUAL_APPS -> stringResource(R.string.plugin_store_cat_virtual_apps)
                                            PluginStoreCategoryFilter.INTERFACES -> stringResource(R.string.plugin_store_cat_interfaces)
                                            PluginStoreCategoryFilter.SYSTEM -> stringResource(R.string.plugin_store_cat_system)
                                            PluginStoreCategoryFilter.MEDIA_AUDIO -> stringResource(R.string.plugin_store_cat_media_audio)
                                            PluginStoreCategoryFilter.COMMUNITY_AI -> stringResource(R.string.plugin_store_cat_community_ai)
                                        }
                                        TvPillButton(label, Icons.Default.Extension, state.selectedCategory == cat) { onSelectCategory(cat) }
                                    }
                                }
                            }
                            item { Text(stringResource(R.string.plugin_store_section_official), color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp) }
                            items(state.filteredOfficialPlugins, key = { it.slug }) { item ->
                                TvPluginCard(
                                    item = item,
                                    onConfigure = { onSelectPlugin(item.slug) },
                                    onToggle = { onTogglePluginEnabled(item.slug, !item.isEnabled) },
                                    onAiCustomize = { onPersonalizeAiPlugin(item.slug, "Optimize defaults for TV") },
                                    onUninstall = if (PluginStoreCardHelpers.showsUninstallReinstallButton(item)) {
                                        { onUninstallPlugin(item.slug) }
                                    } else null,
                                    onReinstall = { onReinstallPlugin(item.slug) },
                                )
                            }
                            if (unifiedMode) {
                                item { Text(stringResource(R.string.plugin_store_section_third_party), color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
                                item {
                                    TvInputRow(repoUrlDraft, "https://github.com/owner/repo", stringResource(R.string.plugin_store_add_repo), { repoUrlDraft = it }) {
                                        onAddGitHubRepo(repoUrlDraft)
                                    }
                                }
                                items(state.availableRemotePackages, key = { "u_remote_${it.manifest.slug}" }) { pkg ->
                                    TvRemotePackageCard(pkg, pkg.repo.htmlUrl, onRequestInstallRemote)
                                }
                                items(state.installedThirdPartyPlugins, key = { "u_tp_${it.slug}" }) { item ->
                                    TvPluginCard(item, { onSelectPlugin(item.slug) }, { onTogglePluginEnabled(item.slug, !item.isEnabled) }, { onPersonalizeAiPlugin(item.slug, "Refine labels for TV") }, { onUninstallPlugin(item.slug) }, { onReinstallPlugin(item.slug) })
                                }
                            }
                        }

                        PluginStoreTab.AUDIO_EXTENSIONS -> {
                            item { TvPillButton(stringResource(R.string.plugin_store_sync_audio), Icons.Default.MusicNote, false, onRefreshAudioExtensions) }
                            items(state.liveAudioExtensions, key = { "live_${it.id}" }) { ext ->
                                GlassSurface(tier = FaserfGlassTier.TV_TONAL_GLASS, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${ext.name} ${ext.version}", color = Color.White, fontWeight = FontWeight.SemiBold)
                                            Text(ext.description, color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        TvPillButton(stringResource(if (ext.enabled) R.string.plugin_store_disable else R.string.plugin_store_enable), Icons.Default.Settings, ext.enabled) {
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
                                TvInputRow(repoUrlDraft, "https://github.com/owner/repo", stringResource(R.string.plugin_store_add_repo), { repoUrlDraft = it }) {
                                    onAddGitHubRepo(repoUrlDraft)
                                }
                            }
                            items(state.availableRemotePackages, key = { "remote_${it.manifest.slug}" }) { pkg ->
                                TvRemotePackageCard(pkg, pkg.repo.htmlUrl, onRequestInstallRemote)
                            }
                            items(state.installedThirdPartyPlugins, key = { "tp_${it.slug}" }) { item ->
                                TvPluginCard(item, { onSelectPlugin(item.slug) }, { onTogglePluginEnabled(item.slug, !item.isEnabled) }, { onPersonalizeAiPlugin(item.slug, "Refine labels for TV") }, { onUninstallPlugin(item.slug) })
                            }
                        }

                        PluginStoreTab.AI_STUDIO -> {
                            item {
                                TvInputRow(
                                    value = aiPromptDraft,
                                    placeholder = stringResource(R.string.plugin_store_ai_prompt_placeholder),
                                    buttonLabel = stringResource(if (state.aiStudio.isGenerating) R.string.plugin_store_ai_generating else R.string.plugin_store_ai_generate),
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
                                                TvPillButton(stringResource(R.string.plugin_store_ai_install_local), Icons.Default.Extension, true, onInstallGeneratedAiBundle)
                                                TvPillButton(stringResource(R.string.plugin_store_ai_export_zip), Icons.Default.Code, false, onExportGeneratedAiZip)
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
private fun TvRemotePackageCard(
    pkg: RemotePluginPackage,
    repoUrl: String,
    onRequestInstallRemote: (String, RemotePluginPackage) -> Unit,
) {
    GlassSurface(tier = FaserfGlassTier.TV_TONAL_GLASS, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("${pkg.manifest.name} v${pkg.manifest.version}", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(pkg.manifest.description, color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp)
            }
            TvPillButton(stringResource(R.string.plugin_store_install), Icons.Default.Extension, true) {
                onRequestInstallRemote(repoUrl, pkg)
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
    onReinstall: (() -> Unit)? = null,
) {
    val cardAlpha = if (item.isSupportedOnCurrentPlatform && item.installed) 1f else 0.58f
    GlassSurface(tier = FaserfGlassTier.TV_TONAL_GLASS, shape = RoundedCornerShape(PluginStoreDesign.CardRadius), modifier = Modifier.fillMaxWidth().alpha(cardAlpha)) {
        Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(item.displayTitle, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(item.manifest.description, color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (item.isRemoteRelay && item.companionRequirements.isNotEmpty()) {
                    Text(
                        stringResource(R.string.plugin_store_requires_companion, item.companionRequirements.joinToString(", ")),
                        color = PluginStoreDesign.AccentPrimary,
                        fontSize = 11.sp,
                    )
                }
                PluginMetaBadgesRow(item = item)
            }
            Spacer(modifier = Modifier.size(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!item.installed && onReinstall != null) {
                    TvPillButton(stringResource(R.string.plugin_store_reinstall), Icons.Default.Extension, true, onReinstall)
                } else {
                    TvPillButton(stringResource(R.string.plugin_store_configure), Icons.Default.Settings, false, onConfigure)
                    if (!item.coreProtected) {
                        TvPillButton(stringResource(if (item.isEnabled) R.string.plugin_store_on else R.string.plugin_store_off), Icons.Default.Extension, item.isEnabled, onToggle)
                    }
                    TvPillButton("AI", Icons.Default.AutoAwesome, false, onAiCustomize)
                    if (onUninstall != null && !item.coreProtected) {
                        TvPillButton(stringResource(R.string.plugin_store_uninstall), Icons.Default.Delete, false, onUninstall)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TvInputRow(value: String, placeholder: String, buttonLabel: String, onValueChange: (String) -> Unit, onSubmit: () -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    val browseFocus = remember { FocusRequester() }
    val editorFocus = remember { FocusRequester() }
    var isEditing by remember { mutableStateOf(false) }

    androidx.compose.runtime.LaunchedEffect(isEditing) {
        if (isEditing) {
            runCatching { editorFocus.requestFocus() }
            keyboard?.show()
        } else {
            keyboard?.hide()
        }
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!isEditing) {
            Surface(
                onClick = { isEditing = true },
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(PluginStoreDesign.PillRadius)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = PluginStoreDesign.PillFill,
                    focusedContainerColor = Color(0xFF17223B),
                    contentColor = Color.White,
                    focusedContentColor = Color.White,
                ),
                border = ClickableSurfaceDefaults.border(
                    border = Border(BorderStroke(1.dp, PluginStoreDesign.CardBorder)),
                    focusedBorder = Border(BorderStroke(2.dp, Color.White)),
                ),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(browseFocus)
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (TvTextFieldKeyPolicy.resolveKeyDown(false, ev.nativeKeyEvent.keyCode, ev.nativeKeyEvent.unicodeChar, singleLine = true, repeatCount = ev.nativeKeyEvent.repeatCount)) {
                            TvTextFieldKeyPolicy.KeyAction.ENTER_EDIT -> { isEditing = true; true }
                            TvTextFieldKeyPolicy.KeyAction.ENTER_EDIT_AND_TYPE -> { onValueChange(value + ev.nativeKeyEvent.unicodeChar.toChar()); isEditing = true; true }
                            else -> false
                        }
                    },
            ) {
                Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(
                        text = value.ifEmpty { placeholder },
                        color = if (value.isEmpty()) Color.White.copy(alpha = 0.48f) else Color.White,
                        fontSize = 13.sp,
                        maxLines = 1,
                    )
                }
            }
        } else {
            GlassSurface(tier = FaserfGlassTier.TV_TONAL_GLASS, shape = RoundedCornerShape(PluginStoreDesign.PillRadius), modifier = Modifier.weight(1f)) {
                Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    if (value.isEmpty()) Text(placeholder, color = Color.White.copy(alpha = 0.48f), fontSize = 13.sp)
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                        cursorBrush = SolidColor(PluginStoreDesign.AccentPrimary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(editorFocus)
                            .onPreInterceptKeyBeforeSoftKeyboard { ev ->
                                if (ev.type == KeyEventType.KeyDown && TvTextFieldKeyPolicy.resolveKeyDown(true, ev.nativeKeyEvent.keyCode) == TvTextFieldKeyPolicy.KeyAction.EXIT_EDIT) {
                                    isEditing = false
                                    runCatching { browseFocus.requestFocus() }
                                    true
                                } else false
                            }
                            .onPreviewKeyEvent { ev ->
                                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when (TvTextFieldKeyPolicy.resolveKeyDown(true, ev.nativeKeyEvent.keyCode)) {
                                    TvTextFieldKeyPolicy.KeyAction.EXIT_EDIT -> { isEditing = false; runCatching { browseFocus.requestFocus() }; true }
                                    TvTextFieldKeyPolicy.KeyAction.SUBMIT_AND_EXIT -> { isEditing = false; onSubmit(); runCatching { browseFocus.requestFocus() }; true }
                                    else -> false
                                }
                            },
                    )
                }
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
