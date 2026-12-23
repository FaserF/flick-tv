package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.state.DesktopAppController
import kotlinx.coroutines.launch

private val StoreTabs = listOf(
    "official" to "Official Plugins",
    "audio" to "Audio Extensions",
    "github" to "GitHub Plugins",
    "studio" to "AI Plugin Studio",
)

/**
 * SmartHome Launcher Store & Plugins section mounted inside Desktop Settings.
 *
 * Covers Official Built-In Plugins (uninstall locked), Audio Extensions, GitHub Plugins,
 * and AI Plugin Studio with live Server-Driven UI preview and `.zip` export.
 */
@Composable
fun PluginStoreView(controller: DesktopAppController) {
    val host = controller.pluginHost
    val store by host.state.collectAsState()
    val scope = rememberCoroutineScope()
    var repoUrl by remember { mutableStateOf("") }
    var aiEndpoint by remember { mutableStateOf("http://localhost:20128/v1") }
    var aiKey by remember { mutableStateOf("") }
    var aiModel by remember { mutableStateOf("auto/coding") }
    var aiPrompt by remember { mutableStateOf("") }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Store & Plugins", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary) // i18n-ignore
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((id, label) in StoreTabs) {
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${plugin.name} (${plugin.version})", color = DesktopColors.TextPrimary, fontWeight = FontWeight.Medium)
                                Text(plugin.description, color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                                Text("Built-in • Uninstall locked", color = DesktopColors.Accent, style = MaterialTheme.typography.labelSmall) // i18n-ignore
                            }
                            Switch(
                                checked = cfg?.enabled ?: true,
                                onCheckedChange = { enabled -> host.setPluginEnabled(plugin.slug, enabled, controller::updatePreferences) },
                            )
                        }
                    }
                    if (store.officialPlugins.isEmpty()) {
                        Text("No bundled official plugins loaded.", color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall) // i18n-ignore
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
                            AssistChip(onClick = {}, label = { Text(if (ext.verified) "Verified" else "Catalog") })
                        }
                    }
                }
                "github" -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = repoUrl,
                            onValueChange = { repoUrl = it },
                            label = { Text("GitHub Repository URL") }, // i18n-ignore
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = {
                            if (repoUrl.isNotBlank()) {
                                scope.launch { host.fetchRemoteRepo(repoUrl) }
                            }
                        }) { Text("Fetch") } // i18n-ignore
                    }
                    for (plugin in store.installedPlugins) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("${plugin.name} (${plugin.version})", color = DesktopColors.TextPrimary)
                            OutlinedButton(onClick = { host.uninstallPlugin(plugin.slug) }) { Text("Uninstall") } // i18n-ignore
                        }
                    }
                }
                "studio" -> {
                    OutlinedTextField(value = aiEndpoint, onValueChange = { aiEndpoint = it }, label = { Text("OpenAI-compatible Endpoint") }, singleLine = true, modifier = Modifier.fillMaxWidth()) // i18n-ignore
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = aiModel, onValueChange = { aiModel = it }, label = { Text("Model") }, singleLine = true, modifier = Modifier.weight(0.5f)) // i18n-ignore
                        OutlinedTextField(value = aiKey, onValueChange = { aiKey = it }, label = { Text("API Key") }, singleLine = true, modifier = Modifier.weight(0.5f)) // i18n-ignore
                    }
                    OutlinedTextField(value = aiPrompt, onValueChange = { aiPrompt = it }, label = { Text("Describe plugin or customization") }, modifier = Modifier.fillMaxWidth(), maxLines = 3) // i18n-ignore
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            if (aiPrompt.isNotBlank()) {
                                scope.launch { host.generateWithAi(aiEndpoint, aiKey, aiModel, aiPrompt) }
                            }
                        }) { Text("Generate Plugin") } // i18n-ignore
                        if (store.generatedBundle != null) {
                            OutlinedButton(onClick = {
                                val out = DesktopCache.dataDirectory().resolve("exports").resolve("${store.generatedBundle!!.slug}.zip").toFile()
                                host.exportGeneratedBundle(out)
                            }) { Text("Export .zip") } // i18n-ignore
                        }
                    }
                    store.previewDoc?.let { doc ->
                        DesktopPluginDslRenderer(document = doc, onAction = { _, link -> if (link != null) controller.handleDeepLink(link) })
                    }
                }
            }
        }
    }
}
