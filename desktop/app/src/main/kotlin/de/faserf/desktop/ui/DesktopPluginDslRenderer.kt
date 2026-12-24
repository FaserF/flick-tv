// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.plugin.PluginUiDocument
import de.faserf.plugin.PluginUiNode

/** Renders server-driven [PluginUiDocument] trees produced by third-party plugins or AI Plugin Studio. */
@Composable
fun DesktopPluginDslRenderer(
    document: PluginUiDocument,
    onAction: (actionId: String, deepLink: String?) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (node in document.nodes) {
            RenderNode(node, onAction)
        }
    }
}

@Composable
private fun RenderNode(node: PluginUiNode, onAction: (String, String?) -> Unit) {
    when (node) {
        is PluginUiNode.Shelf -> GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(node.title, fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (card in node.items.take(4)) {
                        AssistChip(onClick = { onAction(card.id, card.deepLink) }, label = { Text(card.title) })
                    }
                }
            }
        }
        is PluginUiNode.CardGrid -> GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                node.title?.let { Text(it, fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary) }
                for (card in node.items.take(6)) {
                    Text("• ${card.title}${card.subtitle?.let { " — $it" }.orEmpty()}", color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        is PluginUiNode.StatRow -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (stat in node.stats) {
                GlassCard {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(stat.value, fontWeight = FontWeight.Bold, color = DesktopColors.Accent)
                        Text(stat.label, style = MaterialTheme.typography.labelSmall, color = DesktopColors.TextMuted)
                    }
                }
            }
        }
        is PluginUiNode.ActionRow -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (action in node.actions) {
                Button(onClick = { onAction(action.id, action.deepLink) }) { Text(action.label) }
            }
        }
        is PluginUiNode.FormSection -> GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(node.title, fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                for (field in node.fields) {
                    Text("${field.label} (${field.key})", color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        is PluginUiNode.Badge -> AssistChip(
            onClick = { onAction("badge:${node.text}", null) },
            label = { Text(node.text) },
        )
        is PluginUiNode.MarkdownBlock -> Text(node.markdown, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodySmall)
        is PluginUiNode.ThemeOverride -> Text("Theme accent: ${node.theme.accentHex ?: "default"}", color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
    }
}
