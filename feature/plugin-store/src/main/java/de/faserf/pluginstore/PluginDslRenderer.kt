package de.faserf.pluginstore

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.plugin.PluginUiAction
import de.faserf.plugin.PluginUiCard
import de.faserf.plugin.PluginUiDocument
import de.faserf.plugin.PluginUiNode

/**
 * Renders server-driven [PluginUiDocument] trees produced by third-party GitHub plugins
 * or AI Plugin Studio live previews without executing arbitrary UI code.
 */
@Composable
fun PluginDslRenderer(
    document: PluginUiDocument,
    onAction: (PluginUiAction) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = document.title,
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            fontWeight = FontWeight.Bold,
        )
        document.nodes.forEach { node ->
            RenderNode(node = node, onAction = onAction)
        }
    }
}

@Composable
private fun RenderNode(
    node: PluginUiNode,
    onAction: (PluginUiAction) -> Unit,
) {
    when (node) {
        is PluginUiNode.Shelf -> {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(node.title, color = Color.White, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(node.items, key = { it.id }) { card ->
                        DslCardTile(card = card, onAction = onAction)
                    }
                }
            }
        }

        is PluginUiNode.CardGrid -> {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!node.title.isNullOrBlank()) {
                    Text(node.title!!, color = Color.White, fontWeight = FontWeight.SemiBold)
                }
                node.items.chunked(node.columns.coerceIn(1, 3)).forEach { rowCards ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowCards.forEach { card ->
                            DslCardTile(card = card, onAction = onAction, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        is PluginUiNode.StatRow -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                node.stats.forEach { stat ->
                    Surface(
                        color = PluginStoreDesign.CardFill,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(stat.label, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.7f))
                            Text(stat.value, style = MaterialTheme.typography.titleMedium, color = PluginStoreDesign.AccentPrimary, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        is PluginUiNode.ActionRow -> {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                node.actions.forEach { action ->
                    AssistChip(onClick = { onAction(action) }, label = { Text(action.label) })
                }
            }
        }

        is PluginUiNode.FormSection -> {
            Surface(
                color = PluginStoreDesign.CardFill,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(node.title, color = Color.White, fontWeight = FontWeight.SemiBold)
                    node.fields.forEach { field ->
                        Text(
                            text = "${field.label} (${field.type.wireName})",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.75f),
                        )
                    }
                }
            }
        }

        is PluginUiNode.Badge -> {
            Text(
                text = node.text,
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier
                    .clip(RoundedCornerShape(PluginStoreDesign.PillRadius))
                    .background(PluginStoreDesign.AccentPurple.copy(alpha = 0.35f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }

        is PluginUiNode.MarkdownBlock -> {
            Text(
                text = node.markdown,
                color = Color.White.copy(alpha = 0.85f),
                style = MaterialTheme.typography.bodySmall,
            )
        }

        is PluginUiNode.ThemeOverride -> {
            val accent = node.theme.accentHex ?: "default"
            Text(
                text = "Theme override: accent $accent",
                color = PluginStoreDesign.AccentSecondary,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun DslCardTile(
    card: PluginUiCard,
    onAction: (PluginUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = PluginStoreDesign.CardFill,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.clickable {
            val actId = card.actionId
            if (!actId.isNullOrBlank() || !card.deepLink.isNullOrBlank()) {
                onAction(
                    PluginUiAction(
                        id = actId ?: card.id,
                        label = card.title,
                        deepLink = card.deepLink,
                    ),
                )
            }
        },
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(card.title, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!card.subtitle.isNullOrBlank()) {
                Text(card.subtitle!!, color = Color.White.copy(alpha = 0.72f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (!card.badge.isNullOrBlank()) {
                Text(card.badge!!, color = PluginStoreDesign.AccentPrimary, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
