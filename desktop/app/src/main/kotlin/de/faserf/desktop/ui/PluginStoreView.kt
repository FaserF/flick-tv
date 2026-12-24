// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.plugin.AudioExtensionCatalogEntry
import de.faserf.plugin.PluginHook
import kotlinx.coroutines.launch

/**
 * SmartHome Launcher Store & Plugins section with dynamic options/DPAPI secrets,
 * Rhino JS hook execution, GitHub remote catalog install/uninstall, AI Studio 1-Click Local Install
 * & Customize Existing Plugin, Audio Extension verification details, and Fleet Account Sync.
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
                    OutlinedButton(onClick = {
                        val baseUrl = state.preferences.launcherAccountBaseUrl.ifBlank { state.preferences.mediaHubBaseUrl }
                        val token = controller.getSecret("launcher_bearer_token")
                        if (baseUrl.isNotBlank() && token.isNotBlank()) {
                            scope.launch { host.syncFleetPlugins(baseUrl, token) }
                        } else {
                            host.selectTab("official")
                        }
                    }) { Text(tr("desk_plugin_sync_now")) }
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
                Text(msg, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.bodySmall)
            }

            when (store.activeTab) {
                "official" -> {
                    for (plugin in store.officialPlugins) {
                        val cfg = store.configs[plugin.slug]
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${plugin.name} (${plugin.version})", color = DesktopColors.TextPrimary, fontWeight = FontWeight.Medium)
                                    Text(plugin.description, color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                                    Text(tr("desk_plugin_builtin_locked"), color = DesktopColors.Accent, style = MaterialTheme.typography.labelSmall)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (plugin.schema.isNotEmpty() || plugin.allSecretKeys().isNotEmpty()) {
                                        TextButton(onClick = { expandedSlug = if (expandedSlug == plugin.slug) null else plugin.slug }) {
                                            Text(tr("desk_configure"))
                                        }
                                    }
                                    Switch(
                                        checked = cfg?.enabled ?: true,
                                        onCheckedChange = { enabled -> host.setPluginEnabled(plugin.slug, enabled, controller::updatePreferences) },
                                    )
                                }
                            }
                            if (expandedSlug == plugin.slug) {
                                PluginOptionsForm(plugin, cfg?.options.orEmpty(), controller)
                            }
                        }
                    }
                    if (store.officialPlugins.isEmpty()) {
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
