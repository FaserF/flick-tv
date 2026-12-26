// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import de.faserf.designsystem.components.FaserfGlassSearchBar
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.phone.DiscoverAndSmartSpaceStore
import app.flick.tv.phone.DiscoverModuleId
import app.flick.tv.phone.LauncherShapeTokens
import de.faserf.common.news.NewsTopic

enum class DiscoverHubTab {
    FOR_YOU,
    HOME_AI,
    TOOLS,
}

private val FOR_YOU_MODULES = setOf(
    DiscoverModuleId.LIVE_UPDATES,
    DiscoverModuleId.WEATHER_BENTO,
    DiscoverModuleId.CALENDAR_ALARM,
    DiscoverModuleId.GOOGLE_NEWS,
)
private val HOME_AI_MODULES = setOf(
    DiscoverModuleId.SMART_HOME_PRO,
    DiscoverModuleId.AI_FLEET_HUB,
    DiscoverModuleId.MEDIA_CONTINUITY,
)
private val TOOLS_MODULES = setOf(
    DiscoverModuleId.DEVICE_MONITOR,
    DiscoverModuleId.FINANCE_TRANSIT_PACKAGES,
    DiscoverModuleId.PLUGINS_CUSTOM_API,
)

internal fun modulesForDiscoverTab(
    tab: DiscoverHubTab,
    enabledOrdered: List<DiscoverModuleId>,
): List<DiscoverModuleId> {
    val allowed = when (tab) {
        DiscoverHubTab.FOR_YOU -> FOR_YOU_MODULES
        DiscoverHubTab.HOME_AI -> HOME_AI_MODULES
        DiscoverHubTab.TOOLS -> TOOLS_MODULES
    }
    return enabledOrdered.filter { it in allowed }
}

@Composable
internal fun DiscoverHubTabBar(
    selected: DiscoverHubTab,
    german: Boolean,
    onSelect: (DiscoverHubTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(999.dp),
        color = cs.surfaceContainerHigh.copy(alpha = 0.86f),
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.28f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HubTabPill(
                label = if (german) "Für dich" else "For You",
                icon = Icons.Rounded.AutoAwesome,
                selected = selected == DiscoverHubTab.FOR_YOU,
                onClick = { onSelect(DiscoverHubTab.FOR_YOU) },
                modifier = Modifier.weight(1f),
            )
            HubTabPill(
                label = if (german) "Home & KI" else "Home & AI",
                icon = Icons.Rounded.Home,
                selected = selected == DiscoverHubTab.HOME_AI,
                onClick = { onSelect(DiscoverHubTab.HOME_AI) },
                modifier = Modifier.weight(1f),
            )
            HubTabPill(
                label = "Tools",
                icon = Icons.Rounded.Widgets,
                selected = selected == DiscoverHubTab.TOOLS,
                onClick = { onSelect(DiscoverHubTab.TOOLS) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun HubTabPill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val bg = if (selected) cs.primaryContainer else cs.surfaceContainerHigh.copy(alpha = 0f)
    val fg = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(999.dp),
        color = bg,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                color = fg,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun DiscoverQuickInterestsSheet(
    store: DiscoverAndSmartSpaceStore,
    german: Boolean,
    onDismiss: () -> Unit,
) {
    val cfg by store.discover.collectAsStateWithLifecycle()
    var queryDraft by remember { mutableStateOf("") }
    val cs = MaterialTheme.colorScheme

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = LauncherShapeTokens.SheetTop,
        containerColor = cs.surfaceContainerLow,
    ) {
        androidx.compose.foundation.layout.Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = if (german) "News-Interessen anpassen" else "Tune news interests",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = if (german) "Themen aktivieren oder eigene Stichwörter hinzufügen." else "Toggle topics or add custom keywords for your For You feed.",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                NewsTopic.entries.forEach { topic ->
                    val selected = topic in cfg.newsTopics
                    FilterChip(
                        selected = selected,
                        onClick = {
                            store.updateDiscover { cur ->
                                val next = if (selected) cur.newsTopics - topic else cur.newsTopics + topic
                                cur.copy(newsTopics = next)
                            }
                        },
                        label = { Text(topic.displayLabel(german)) },
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FaserfGlassSearchBar(
                    query = queryDraft,
                    onQueryChange = { queryDraft = it },
                    onSubmit = {
                        val cleaned = queryDraft.trim()
                        if (cleaned.isNotBlank() && cfg.newsCustomQueries.none { it.equals(cleaned, ignoreCase = true) }) {
                            store.updateDiscover { it.copy(newsCustomQueries = it.newsCustomQueries + cleaned) }
                            queryDraft = ""
                        }
                    },
                    placeholder = if (german) "Stichwort hinzufügen…" else "Add keyword…",
                    accentColor = cs.primary,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = {
                        val cleaned = queryDraft.trim()
                        if (cleaned.isNotBlank() && cfg.newsCustomQueries.none { it.equals(cleaned, ignoreCase = true) }) {
                            store.updateDiscover { it.copy(newsCustomQueries = it.newsCustomQueries + cleaned) }
                            queryDraft = ""
                        }
                    },
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = if (german) "Hinzufügen" else "Add", tint = cs.primary)
                }
            }
            if (cfg.newsCustomQueries.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    cfg.newsCustomQueries.forEach { kw ->
                        FilterChip(
                            selected = true,
                            onClick = { store.updateDiscover { it.copy(newsCustomQueries = it.newsCustomQueries - kw) } },
                            label = { Text(kw) },
                            trailingIcon = { Icon(Icons.Rounded.Close, null, modifier = Modifier.size(14.dp)) },
                        )
                    }
                }
            }
        }
    }
}
