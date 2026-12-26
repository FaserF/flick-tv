// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.FaserfContextMenuArea
import de.faserf.desktop.shell.FaserfTooltipBox
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopPluginFilter
import de.faserf.desktop.state.DesktopPluginV2Support
import de.faserf.plugin.AudioExtensionCatalogEntry
import de.faserf.plugin.PluginHook
import de.faserf.plugin.PluginPlatform
import de.faserf.plugin.PluginPlatformMode
import kotlinx.coroutines.launch

/**
 * SmartHome Launcher Store & Plugins section with Plugin Standard v2 category filters,
 * 4-platform badges, Core OS lock for `app-store`, soft-uninstall/reinstall for removable
 * official plugins, options/DPAPI secrets, Rhino JS hooks, GitHub & AI Studio, and Fleet Sync.
 */
@Composable
fun PluginStoreView(controller: DesktopAppController) {
    val host = controller.pluginHost
    val store by host.state.collectAsState()
    val state by controller.state.collectAsState()
    val scope = rememberCoroutineScope()
    var repoUrl by remember { mutableStateOf("") }
    var aiEndpoint by remember { mutableStateOf("http://localhost:20128/v1") }
    var aiKey by remember { mutableStateOf("") }
    var aiModel by remember { mutableStateOf("auto/coding") }
    var aiPrompt by remember { mutableStateOf("") }
    var expandedSlug by remember { mutableStateOf<String?>(null) }
    var selectedExt by remember { mutableStateOf<AudioExtensionCatalogEntry?>(null) }
    var activeFilter by remember { mutableStateOf(DesktopPluginFilter.ALL) }
    LaunchedEffect(store.selectedPluginSlug) {
        if (!store.selectedPluginSlug.isNullOrBlank()) expandedSlug = store.selectedPluginSlug
    }

    val tabs = listOf(
        "official" to tr("desk_plugin_tab_official"),
        "audio" to tr("desk_plugin_tab_audio"),
        "github" to tr("desk_plugin_tab_github"),
        "studio" to tr("desk_plugin_tab_studio"),
    )

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("desk_plugin_store_title"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        modifier = Modifier.faserfPointerHand(),
                        onClick = { openExternalBrowserUrl("https://faserf.github.io/smarthome-launcher/store/") },
                    ) { Text("Web Store") }
                    de.faserf.desktop.ui.handoff.HandoffActionButton(
                        onClick = {
                            controller.openHandoff(
                                de.faserf.cast.handoff.UniversalHandoffPayload(
                                    kind = de.faserf.cast.handoff.HandoffContentKind.VIRTUAL_APP,
                                    title = "Plugin Store",
                                    virtualAppId = "plugin_store",
                                    virtualAppRoute = "store",
                                ),
                            )
                        },
                    )
                    FaserfTooltipBox(text = "Sync plugin configs across connected fleet devices") {
                        OutlinedButton(
                            modifier = Modifier.faserfPointerHand(),
                            onClick = {
                                val baseUrl = state.preferences.launcherAccountBaseUrl.ifBlank { state.preferences.mediaHubBaseUrl }
                                val token = controller.getSecret("launcher_bearer_token")
                                if (baseUrl.isNotBlank() && token.isNotBlank()) {
                                    scope.launch { host.syncFleetPlugins(baseUrl, token) }
                                } else {
                                    host.selectTab("official")
                                }
                            },
                        ) { Text(tr("desk_plugin_sync_now")) }
                    }
                }
            }
            store.syncSummary?.let { summary ->
                Text(summary, color = DesktopColors.Accent, style = MaterialTheme.typography.labelSmall)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((id, label) in tabs) {
                    ProviderPill(label = label, selected = store.activeTab == id, onClick = { host.selectTab(id) })
                }
            }

            store.statusMessage?.let { msg ->
                FaserfContextMenuArea(
                    items = { desktopContextMenuItems(copyLabel = "Copy Status", copyText = msg) },
                ) {
                    Text(msg, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.bodySmall)
                }
            }

            when (store.activeTab) {
                "official" -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (f in DesktopPluginFilter.entries) {
                            ProviderPill(
                                label = tr(f.labelKey),
                                selected = activeFilter == f,
                                onClick = { activeFilter = f },
                            )
                        }
                    }
                    val filteredOfficial = store.officialPlugins.filter {
                        DesktopPluginV2Support.matchesFilter(it, activeFilter)
                    }
                    for (plugin in filteredOfficial) {
                        val cfg = store.configs[plugin.slug]
                        val winSupported = host.supportsWindows(plugin)
                        val isInstalled = cfg?.installed ?: true
                        val isProtected = plugin.isProtected
                        Column(
                            modifier = Modifier.fillMaxWidth().alpha(if (winSupported) 1f else 0.55f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    val meta = store.catalogMeta[plugin.slug]
                                    val updatedSuffix = meta?.updatedAt?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                                    Text("${plugin.name} (${plugin.version})$updatedSuffix", color = DesktopColors.TextPrimary, fontWeight = FontWeight.Medium)
                                    Text(plugin.description, color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        for (plat in PluginPlatform.entries) {
                                            val mode = plugin.platformModeFor(plat)
                                            val badgeColor = when (mode) {
                                                PluginPlatformMode.NATIVE -> DesktopColors.AccentSecondary
                                                PluginPlatformMode.REMOTE_RELAY -> DesktopColors.Accent
                                                PluginPlatformMode.UNSUPPORTED -> DesktopColors.TextMuted
                                            }
                                            Text(
                                                text = DesktopPluginV2Support.platformBadgeLabel(plat),
                                                color = badgeColor,
                                                style = MaterialTheme.typography.labelSmall,
                                            )
                                        }
                                        val winMode = host.platformModeOnWindows(plugin)
                                        Text(
                                            text = tr(DesktopPluginV2Support.platformModeLabelKey(winMode)),
                                            color = when (winMode) {
                                                PluginPlatformMode.NATIVE -> DesktopColors.AccentSecondary
                                                PluginPlatformMode.REMOTE_RELAY -> DesktopColors.Accent
                                                PluginPlatformMode.UNSUPPORTED -> DesktopColors.TextMuted
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                        DesktopPluginV2Support.availabilityBadgeKey(plugin.availability)?.let { optKey ->
                                            Text(tr(optKey), color = DesktopColors.Accent, style = MaterialTheme.typography.labelSmall)
                                        }
                                        if (plugin.companionRequirements.isNotEmpty()) {
                                            Text(
                                                tr("desk_plugin_requires_companion", plugin.companionRequirements.joinToString(", ")),
                                                color = DesktopColors.TextMuted,
                                                style = MaterialTheme.typography.labelSmall,
                                            )
                                        }
                                        if (isProtected) {
                                            Text(tr("desk_plugin_core_os_badge"), color = DesktopColors.Accent, style = MaterialTheme.typography.labelSmall)
                                        }
                                        if (!winSupported) {
                                            Text(tr("desk_plugin_not_windows"), color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(onClick = { expandedSlug = if (expandedSlug == plugin.slug) null else plugin.slug }) {
                                        Text(tr("desk_configure"))
                                    }
                                    if (!isProtected) {
                                        if (isInstalled) {
                                            OutlinedButton(onClick = { host.softUninstallPlugin(plugin.slug) }) {
                                                Text(tr("desk_plugin_uninstall"))
                                            }
                                        } else {
                                            Button(onClick = { host.reinstallPlugin(plugin.slug) }) {
                                                Text(tr("desk_plugin_reinstall"))
                                            }
                                        }
                                    }
                                    if (isInstalled) {
                                        Switch(
                                            checked = cfg?.enabled ?: true,
                                            enabled = !isProtected || !(cfg?.enabled ?: true),
                                            onCheckedChange = { enabled -> host.setPluginEnabled(plugin.slug, enabled, controller::updatePreferences) },
                                        )
                                    }
                                }
                            }
                            if (expandedSlug == plugin.slug) {
                                DesktopPluginMetaBar(plugin.slug, store.catalogMeta[plugin.slug])
                                if (plugin.schema.isNotEmpty() || plugin.allSecretKeys().isNotEmpty()) {
                                    PluginOptionsForm(plugin, cfg?.options.orEmpty(), controller)
                                }
                            }
                        }
                    }
                    if (filteredOfficial.isEmpty()) {
                        Text(tr("desk_plugin_none_loaded"), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                }
                "audio" -> {
                    for (ext in store.audioExtensions) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${ext.name} (${ext.version})", color = DesktopColors.TextPrimary, fontWeight = FontWeight.Medium)
                                Text(ext.description, color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                            }
                            AssistChip(
                                onClick = { selectedExt = ext },
                                label = { Text(if (ext.verified) tr("desk_plugin_verified") else tr("desk_plugin_catalog")) },
                            )
                        }
                    }
                }
                "github" -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = repoUrl,
                            onValueChange = { repoUrl = it },
                            label = { Text(tr("desk_plugin_repo_url")) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = {
                            if (repoUrl.isNotBlank()) scope.launch { host.fetchRemoteRepo(repoUrl) }
                        }) { Text(tr("desk_plugin_fetch")) }
                    }
                    if (store.fetchedRepoEntries.isNotEmpty()) {
                        Text(tr("desk_plugin_available_repo"), color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                        for (entry in store.fetchedRepoEntries) {
                            val alreadyInstalled = store.installedPlugins.any { it.slug == entry.slug }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${entry.name} (${entry.version})", color = DesktopColors.TextPrimary)
                                    if (entry.description.isNotBlank()) Text(entry.description, color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                                }
                                if (alreadyInstalled) {
                                    OutlinedButton(onClick = { host.uninstallPlugin(entry.slug) }) { Text(tr("desk_plugin_uninstall")) }
                                } else {
                                    Button(onClick = { scope.launch { host.installRemoteEntry(entry) } }) { Text(tr("desk_plugin_install")) }
                                }
                            }
                        }
                    }
                    for (plugin in store.installedPlugins) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("${plugin.name} (${plugin.version})", color = DesktopColors.TextPrimary)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(onClick = { scope.launch { host.runPluginHook(plugin.slug, PluginHook.ON_HOME_SHELVES) } }) {
                                        Text(tr("desk_plugin_run_hook"))
                                    }
                                    TextButton(onClick = { expandedSlug = if (expandedSlug == plugin.slug) null else plugin.slug }) {
                                        Text(tr("desk_configure"))
                                    }
                                    OutlinedButton(onClick = { host.uninstallPlugin(plugin.slug) }) { Text(tr("desk_plugin_uninstall")) }
                                }
                            }
                            if (expandedSlug == plugin.slug) {
                                PluginOptionsForm(plugin, store.configs[plugin.slug]?.options.orEmpty(), controller)
                            }
                        }
                    }
                    store.lastHookOutput?.let { out ->
                        GlassCard(modifier = Modifier.fillMaxWidth()) {
                            Text(out.take(800), modifier = Modifier.padding(10.dp), color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                "studio" -> {
                    OutlinedTextField(value = aiEndpoint, onValueChange = { aiEndpoint = it }, label = { Text(tr("desk_plugin_ai_endpoint")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = aiModel, onValueChange = { aiModel = it }, label = { Text(tr("desk_plugin_ai_model")) }, singleLine = true, modifier = Modifier.weight(0.5f))
                        OutlinedTextField(value = aiKey, onValueChange = { aiKey = it }, label = { Text(tr("desk_plugin_ai_key")) }, singleLine = true, modifier = Modifier.weight(0.5f))
                    }
                    val existing = store.officialPlugins + store.installedPlugins
                    if (existing.isNotEmpty()) {
                        Text(tr("desk_plugin_customize_existing"), color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            existing.take(6).forEach { p ->
                                OutlinedButton(onClick = {
                                    val src = host.sourceCodeFor(p.slug).orEmpty().take(600)
                                    aiPrompt = "Customize plugin '${p.slug}' (${p.name} v${p.version}): ${p.description}\n$src"
                                }) { Text(p.name) }
                            }
                        }
                    }
                    OutlinedTextField(value = aiPrompt, onValueChange = { aiPrompt = it }, label = { Text(tr("desk_plugin_ai_prompt")) }, modifier = Modifier.fillMaxWidth(), maxLines = 4)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            if (aiPrompt.isNotBlank()) scope.launch { host.generateWithAi(aiEndpoint, aiKey, aiModel, aiPrompt) }
                        }) { Text(tr("desk_plugin_generate")) }
                        if (store.generatedBundle != null) {
                            Button(onClick = { host.installGeneratedBundle() }) { Text(tr("desk_plugin_install_local")) }
                            OutlinedButton(onClick = {
                                val out = DesktopCache.dataDirectory().resolve("exports").resolve("${store.generatedBundle!!.slug}.zip").toFile()
                                host.exportGeneratedBundle(out)
                            }) { Text(tr("desk_plugin_export_zip")) }
                        }
                    }
                    store.previewDoc?.let { doc ->
                        DesktopPluginDslRenderer(document = doc, onAction = { _, link -> if (link != null) controller.handleDeepLink(link) })
                    }
                }
            }
        }
    }

    selectedExt?.let { ext ->
        AlertDialog(
            onDismissRequest = { selectedExt = null },
            title = { Text("${ext.name} (${ext.version})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(ext.description, color = DesktopColors.TextPrimary)
                    Text("${tr("desk_status")}: ${if (ext.verified) tr("desk_plugin_verified") else tr("desk_plugin_catalog")}", color = DesktopColors.AccentSecondary)
                    Text("ID: ${ext.id}", color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                    if (ext.repoUrl.isNotBlank()) Text("Repo: ${ext.repoUrl}", color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = { TextButton(onClick = { selectedExt = null }) { Text(tr("desk_close")) } },
        )
    }
}
