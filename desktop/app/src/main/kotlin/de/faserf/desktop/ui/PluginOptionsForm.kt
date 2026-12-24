// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.LocalDesktopI18n
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginOptionType

/** Dynamic schema-driven options & DPAPI secret editor for Official and Installed plugins. */
@Composable
fun PluginOptionsForm(
    manifest: PluginManifest,
    currentOptions: Map<String, Any?>,
    controller: DesktopAppController,
) {
    val host = controller.pluginHost
    val drafts = remember(manifest.slug, currentOptions) {
        mutableStateMapOf<String, String>().apply {
            manifest.schema.forEach { (k, spec) ->
                if (!spec.isSecret) {
                    val v = currentOptions[k] ?: manifest.options[k] ?: spec.defaultValue
                    put(k, v?.toString().orEmpty())
                }
            }
        }
    }
    val secretDrafts = remember(manifest.slug) {
        mutableStateMapOf<String, String>().apply {
            manifest.allSecretKeys().forEach { k -> put(k, host.getPluginSecret(manifest.slug, k)) }
        }
    }
    val i18nBundle = LocalDesktopI18n.current
    var validationMsg by remember { mutableStateOf("") }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("desk_plugin_config_title", manifest.name), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
            for ((key, spec) in manifest.schema) {
                if (spec.isSecret) continue
                when (spec.type) {
                    PluginOptionType.BOOL -> {
                        val checked = (drafts[key] ?: "false").toBooleanStrictOrNull() ?: false
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(key, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodySmall)
                            Switch(checked = checked, onCheckedChange = { drafts[key] = it.toString() })
                        }
                    }
                    else -> {
                        if (spec.choices.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(key, color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    spec.choices.forEach { choice ->
                                        ProviderPill(choice, selected = drafts[key] == choice) { drafts[key] = choice }
                                    }
                                }
                            }
                        } else {
                            OutlinedTextField(
                                value = drafts[key].orEmpty(),
                                onValueChange = { drafts[key] = it },
                                label = { Text("$key (${spec.type.wireName})") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
            for (secretKey in manifest.allSecretKeys()) {
                OutlinedTextField(
                    value = secretDrafts[secretKey].orEmpty(),
                    onValueChange = { secretDrafts[secretKey] = it },
                    label = { Text("$secretKey (DPAPI)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (validationMsg.isNotBlank()) {
                Text(validationMsg, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.labelSmall)
            }
            Button(onClick = {
                val typed = LinkedHashMap<String, Any?>()
                manifest.schema.forEach { (k, spec) ->
                    if (spec.isSecret) return@forEach
                    val raw = drafts[k].orEmpty()
                    typed[k] = when (spec.type) {
                        PluginOptionType.BOOL -> raw.toBooleanStrictOrNull() ?: false
                        PluginOptionType.INT -> raw.toIntOrNull() ?: spec.defaultValue ?: 0
                        PluginOptionType.FLOAT -> raw.toDoubleOrNull() ?: spec.defaultValue ?: 0.0
                        PluginOptionType.LIST -> raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                        else -> raw
                    }
                }
                val errs = host.updatePluginOptions(manifest.slug, typed, controller::updatePreferences)
                secretDrafts.forEach { (k, v) -> host.savePluginSecret(manifest.slug, k, v) }
                validationMsg = if (errs.isEmpty()) i18nBundle.get("desk_plugin_saved") else errs.joinToString("; ")
            }) { Text(tr("desk_save")) }
        }
    }
}
