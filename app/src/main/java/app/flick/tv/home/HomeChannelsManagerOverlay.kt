// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.flick.tv.apps.AndroidCatalogue
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.PreviewChannel
import coil.compose.AsyncImage
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.TvChannelKind
import de.faserf.common.TvHomeChannelConfig
import de.faserf.common.TvHomeChannelsCodec

private val CATEGORY_PRESETS = listOf("Streaming", "Gaming", "Smart Home", "Music", "Tools")

/**
 * Full Projectivy-style two-pane TV Home Channels & Categories manager:
 * reorder, hide/show, rename, resize cards, switch Row/Grid, and create custom app categories.
 */
@Composable
fun HomeChannelsManagerOverlay(
    configStore: EcosystemConfigStore,
    allApps: List<AppEntry>,
    previewChannels: List<PreviewChannel>,
    initialChannelId: String? = null,
    onDismiss: () -> Unit,
) {
    val cfg = configStore.current
    val previewMeta = remember(previewChannels) {
        previewChannels.map { Triple(it.id, it.displayName, it.packageName) }
    }
    val previewInternalIds = remember(previewChannels) {
        previewChannels.associate { it.id to it.internalProviderId }
    }
    val initialChannels = remember(cfg.tvHomeChannelsJson, cfg.homeRowOrder, cfg.hiddenHomeRows, previewMeta, previewInternalIds) {
        TvHomeChannelsCodec.resolveEffectiveChannels(
            savedJson = cfg.tvHomeChannelsJson,
            legacyRowOrder = cfg.homeRowOrder.split(','),
            legacyHiddenRows = cfg.hiddenHomeRows.split(',').map { it.trim() }.filter { it.isNotBlank() }.toSet(),
            previewChannels = previewMeta,
            internalProviderIdsByChannelId = previewInternalIds,
        )
    }
    var channels by remember { mutableStateOf(initialChannels) }
    var selectedId by remember { mutableStateOf(initialChannelId?.takeIf { id -> initialChannels.any { it.id == id } } ?: initialChannels.firstOrNull()?.id) }
    var showCreatePresets by remember { mutableStateOf(false) }
    var groupByApp by remember { mutableStateOf(false) }
    val ctx = androidx.compose.ui.platform.LocalContext.current

    fun persist(next: List<TvHomeChannelConfig>) {
        channels = next
        configStore.update { cur ->
            cur.copy(
                tvHomeChannelsJson = TvHomeChannelsCodec.encode(next),
                homeRowOrder = TvHomeChannelsCodec.toLegacyRowOrder(next),
                hiddenHomeRows = TvHomeChannelsCodec.toLegacyHiddenRows(next),
            )
        }
    }

    BackHandler {
        if (showCreatePresets) showCreatePresets = false else onDismiss()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(M3Theme.colorScheme.scrim.copy(alpha = 0.85f))
            .padding(horizontal = 40.dp, vertical = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(24.dp))
                .background(M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.94f))
                .border(1.dp, M3Theme.colorScheme.outlineVariant, RoundedCornerShape(24.dp)),
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.40f))
                    .padding(horizontal = 22.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Tv, null, tint = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.size(22.dp))
                    Column {
                        Text("Home Channels & Categories", color = M3Theme.colorScheme.onSurface, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text("Reorder, hide, resize or add custom categories — Projectivy style", color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 11.sp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    EditorPillButton(
                        label = "Reset Defaults",
                        icon = Icons.Rounded.RestartAlt,
                        onClick = {
                            val reset = TvHomeChannelsCodec.resetDefaults(previewMeta)
                            persist(reset)
                            selectedId = reset.firstOrNull()?.id
                        },
                    )
                    EditorPillButton(
                        label = "Done",
                        icon = Icons.Rounded.Close,
                        selected = true,
                        onClick = onDismiss,
                    )
                }
            }

            // Two-pane body
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                // Left Pane: Ordered Channel List + Add New Category
                Column(
                    modifier = Modifier
                        .width(340.dp)
                        .fillMaxHeight()
                        .background(M3Theme.colorScheme.surfaceContainerLow.copy(alpha = 0.27f))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    EditorPillButton(
                        label = if (showCreatePresets) "Cancel New Category" else "New Category / Channel",
                        icon = Icons.Rounded.Add,
                        selected = !showCreatePresets,
                        onClick = { showCreatePresets = !showCreatePresets },
                    )
                    if (showCreatePresets) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.53f))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("Choose a preset:", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                CATEGORY_PRESETS.take(3).forEach { name ->
                                    EditorPillButton(name) {
                                        val (next, created) = TvHomeChannelsCodec.addCustomAppCategory(channels, name, emptyList())
                                        persist(next)
                                        selectedId = created.id
                                        showCreatePresets = false
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                CATEGORY_PRESETS.drop(3).forEach { name ->
                                    EditorPillButton(name) {
                                        val (next, created) = TvHomeChannelsCodec.addCustomAppCategory(channels, name, emptyList())
                                        persist(next)
                                        selectedId = created.id
                                        showCreatePresets = false
                                    }
                                }
                                EditorPillButton("Custom") {
                                    val (next, created) = TvHomeChannelsCodec.addCustomAppCategory(channels, "My Apps", emptyList())
                                    persist(next)
                                    selectedId = created.id
                                    showCreatePresets = false
                                }
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        EditorPillButton(label = "Order", selected = !groupByApp, onClick = { groupByApp = false })
                        EditorPillButton(label = "By App (${previewChannels.map { it.packageName }.distinct().size})", selected = groupByApp, onClick = { groupByApp = true })
                    }
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (groupByApp) {
                            val grouped = channels.filter { it.kind == TvChannelKind.PREVIEW_CHANNEL }
                                .groupBy { it.previewPackageName.ifBlank { "other" } }
                            grouped.entries.sortedBy { AndroidCatalogue.resolveAppLabel(ctx, it.key).lowercase() }.forEach { (pkg, pkgChannels) ->
                                item(key = "app_hdr:$pkg") {
                                    val appLabel = if (pkg == ctx.packageName) "Smart Home Launcher (Native)" else AndroidCatalogue.resolveAppLabel(ctx, pkg)
                                    val appIcon = remember(pkg, ctx) { runCatching { ctx.packageManager.getApplicationIcon(pkg) }.getOrNull() }
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp, start = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        if (appIcon != null) {
                                            AsyncImage(model = appIcon, contentDescription = null, modifier = Modifier.size(18.dp).clip(RoundedCornerShape(4.dp)))
                                        }
                                        Text("$appLabel · ${pkgChannels.size}", color = M3ExpressiveTokens.AccentPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    }
                                }
                                items(pkgChannels, key = { "grp:${it.id}" }) { ch ->
                                    val isSelected = ch.id == selectedId
                                    val shadowed = TvHomeChannelsCodec.isShadowedByVisibleBuiltin(ch, channels)
                                    Surface(
                                        onClick = { persist(TvHomeChannelsCodec.setChannelVisible(channels, ch.id, !ch.visible)); selectedId = ch.id },
                                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
                                        colors = ClickableSurfaceDefaults.colors(
                                            containerColor = if (isSelected) M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.22f) else M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.24f),
                                            contentColor = M3Theme.colorScheme.onSurface,
                                            focusedContainerColor = M3Theme.colorScheme.primary.copy(alpha = 0.40f),
                                            focusedContentColor = M3Theme.colorScheme.onSurface,
                                        ),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(ch.customTitle.ifBlank { ch.id }, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                if (shadowed) Text("Unified via built-in row", color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 9.sp)
                                            }
                                            Icon(
                                                imageVector = if (ch.visible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                                                contentDescription = null,
                                                tint = if (ch.visible) M3ExpressiveTokens.AccentPositive else M3Theme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        } else items(channels, key = { it.id }) { ch ->
                            val isSelected = ch.id == selectedId
                            Surface(
                                onClick = { selectedId = ch.id },
                                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                                colors = ClickableSurfaceDefaults.colors(
                                    containerColor = if (isSelected) M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.22f) else M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.27f),
                                    contentColor = M3Theme.colorScheme.onSurface,
                                    focusedContainerColor = M3Theme.colorScheme.primary.copy(alpha = 0.40f),
                                    focusedContentColor = M3Theme.colorScheme.onSurface,
                                ),
                                border = ClickableSurfaceDefaults.border(
                                    border = Border(
                                        BorderStroke(
                                            if (isSelected) 1.5.dp else 0.8.dp,
                                            if (isSelected) M3ExpressiveTokens.AccentPrimary else Color.White.copy(alpha = 0.12f),
                                        ),
                                        shape = RoundedCornerShape(12.dp),
                                    ),
                                    focusedBorder = Border(BorderStroke(1.8.dp, Color.White), shape = RoundedCornerShape(12.dp)),
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = ch.customTitle.ifBlank { TvHomeChannelsCodec.builtinDefaultTitle(ch.id) },
                                            fontSize = 13.sp,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = when (ch.kind) {
                                                TvChannelKind.BUILTIN -> "Built-in"
                                                TvChannelKind.PREVIEW_CHANNEL -> "TV Channel"
                                                TvChannelKind.CUSTOM_APPS -> "Custom · ${ch.appPackages.size} apps"
                                            },
                                            color = M3ExpressiveTokens.OnSurfaceMuted,
                                            fontSize = 9.5.sp,
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .background(if (ch.visible) M3ExpressiveTokens.AccentPositive.copy(alpha = 0.20f) else M3Theme.colorScheme.onSurfaceVariant.copy(alpha = 0.20f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = if (ch.visible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                                            contentDescription = if (ch.visible) "Visible" else "Hidden",
                                            tint = if (ch.visible) M3ExpressiveTokens.AccentPositive else M3Theme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Right Pane: Personalization Controls
                val selected = channels.firstOrNull { it.id == selectedId }
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    if (selected != null) {
                        HomeChannelEditorPane(
                            channel = selected,
                            allApps = allApps,
                            onUpdate = { transform ->
                                persist(TvHomeChannelsCodec.updateChannel(channels, selected.id, transform))
                            },
                            onMoveDelta = { delta ->
                                persist(TvHomeChannelsCodec.moveChannel(channels, selected.id, delta))
                            },
                            onDelete = {
                                val next = TvHomeChannelsCodec.deleteCustomChannel(channels, selected.id)
                                persist(next)
                                selectedId = next.firstOrNull()?.id
                            },
                        )
                    } else {
                        Text(
                            "Select a channel on the left to customize it.",
                            color = M3ExpressiveTokens.OnSurfaceMuted,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                }
            }
        }
    }
}
