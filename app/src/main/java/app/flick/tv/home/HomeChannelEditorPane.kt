// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.flick.tv.apps.AppEntry
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.TvChannelAspectRatio
import de.faserf.common.TvChannelCardSize
import de.faserf.common.TvChannelKind
import de.faserf.common.TvChannelLayoutMode
import de.faserf.common.TvHomeChannelConfig
import de.faserf.common.TvHomeChannelsCodec

/** Right detail pane for personalizing a single TV Home channel or editing custom category apps. */
@Composable
internal fun HomeChannelEditorPane(
    channel: TvHomeChannelConfig,
    allApps: List<AppEntry>,
    onUpdate: ((TvHomeChannelConfig) -> TvHomeChannelConfig) -> Unit,
    onMoveDelta: (Int) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var titleDraft by remember(channel.id, channel.customTitle) { mutableStateOf(channel.customTitle) }
    var showAppPicker by remember(channel.id) { mutableStateOf(false) }

    val defaultTitle = TvHomeChannelsCodec.builtinDefaultTitle(channel.id)
    val supportsLayoutMode = channel.id == "your_apps" || channel.kind == TvChannelKind.CUSTOM_APPS
    val supportsMaxItems = channel.id != "hero_carousel" && channel.id != "smart_feed"

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = channel.customTitle.ifBlank { defaultTitle },
            color = Color.White,
            fontSize = 19.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = when (channel.kind) {
                TvChannelKind.BUILTIN -> "Built-in Home Row · ${channel.id}"
                TvChannelKind.PREVIEW_CHANNEL -> "Android TV Preview Channel · ${channel.previewPackageName}"
                TvChannelKind.CUSTOM_APPS -> "Custom App Category · ${channel.appPackages.size} apps"
            },
            color = M3ExpressiveTokens.OnSurfaceMuted,
            fontSize = 11.5.sp,
        )

        // Visibility + Move Up / Down
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EditorPillButton(
                label = if (channel.visible) "Visible" else "Hidden",
                icon = if (channel.visible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                selected = channel.visible,
                onClick = { onUpdate { it.copy(visible = !it.visible) } },
            )
            EditorPillButton(
                label = "Move Up",
                icon = Icons.Rounded.ArrowUpward,
                onClick = { onMoveDelta(-1) },
            )
            EditorPillButton(
                label = "Move Down",
                icon = Icons.Rounded.ArrowDownward,
                onClick = { onMoveDelta(1) },
            )
        }

        // Rename + showTitle toggle
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Title", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = titleDraft,
                    onValueChange = { titleDraft = it },
                    placeholder = { Text(defaultTitle, color = Color.White.copy(alpha = 0.4f), fontSize = 12.sp) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = M3ExpressiveTokens.AccentPrimary,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.22f),
                        cursorColor = M3ExpressiveTokens.AccentPrimary,
                    ),
                    modifier = Modifier.weight(1f),
                )
                EditorPillButton(
                    label = "Save",
                    icon = Icons.Rounded.Check,
                    selected = true,
                    onClick = { onUpdate { it.copy(customTitle = titleDraft.trim()) } },
                )
            }
            EditorPillButton(
                label = if (channel.showTitle) "Show Row Header: ON" else "Show Row Header: OFF",
                selected = channel.showTitle,
                onClick = { onUpdate { it.copy(showTitle = !it.showTitle) } },
            )
        }

        // Card Size selector
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Card Size", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvChannelCardSize.entries.forEach { size ->
                    EditorPillButton(
                        label = size.label,
                        selected = channel.cardSize == size,
                        onClick = { onUpdate { it.copy(cardSize = size) } },
                    )
                }
            }
        }

        // Aspect Ratio & Overlay Controls (Projectivity-grade)
        if (channel.kind == TvChannelKind.PREVIEW_CHANNEL || channel.id == "continue_watching") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Cover Aspect Ratio", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvChannelAspectRatio.entries.forEach { ar ->
                        EditorPillButton(
                            label = ar.label,
                            selected = channel.aspectRatio == ar,
                            onClick = { onUpdate { it.copy(aspectRatio = ar) } },
                        )
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Card Overlays", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EditorPillButton(
                        label = if (channel.showSourceBadge) "App Badge: Auto" else "App Badge: OFF",
                        selected = channel.showSourceBadge,
                        onClick = { onUpdate { it.copy(showSourceBadge = !it.showSourceBadge) } },
                    )
                    EditorPillButton(
                        label = if (channel.showItemTitle) "Titles: ON" else "Titles: OFF",
                        selected = channel.showItemTitle,
                        onClick = { onUpdate { it.copy(showItemTitle = !it.showItemTitle) } },
                    )
                    EditorPillButton(
                        label = if (channel.showProgress) "Progress: ON" else "Progress: OFF",
                        selected = channel.showProgress,
                        onClick = { onUpdate { it.copy(showProgress = !it.showProgress) } },
                    )
                }
                EditorPillButton(
                    label = if (channel.hideWhenEmpty) "Auto-Hide Empty: ON" else "Auto-Hide Empty: OFF",
                    selected = channel.hideWhenEmpty,
                    onClick = { onUpdate { it.copy(hideWhenEmpty = !it.hideWhenEmpty) } },
                )
            }
        }

        // Layout Mode (Row vs Grid) for app categories
        if (supportsLayoutMode) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Layout Mode", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvChannelLayoutMode.entries.forEach { mode ->
                        EditorPillButton(
                            label = if (mode == TvChannelLayoutMode.ROW) "Horizontal Row" else "Grid",
                            selected = channel.layoutMode == mode,
                            onClick = { onUpdate { it.copy(layoutMode = mode) } },
                        )
                    }
                }
            }
        }

        // Max Items
        if (supportsMaxItems) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Max Items", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(6, 10, 14, 20).forEach { count ->
                        EditorPillButton(
                            label = "$count",
                            selected = channel.maxItems == count,
                            onClick = { onUpdate { it.copy(maxItems = count) } },
                        )
                    }
                }
            }
        }

        // Manage Apps for custom categories
        if (channel.kind == TvChannelKind.CUSTOM_APPS) {
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                EditorPillButton(
                    label = if (showAppPicker) "Hide App Picker" else "Manage Apps (${channel.appPackages.size})",
                    icon = Icons.Rounded.Add,
                    selected = showAppPicker,
                    onClick = { showAppPicker = !showAppPicker },
                )
                EditorPillButton(
                    label = "Delete Category",
                    icon = Icons.Rounded.Delete,
                    danger = true,
                    onClick = onDelete,
                )
            }
            if (showAppPicker) {
                val sorted = remember(allApps) { allApps.sortedBy { it.name.lowercase() } }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.40f))
                        .border(1.dp, M3Theme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(sorted, key = { it.packageName }) { app ->
                        val checked = app.packageName in channel.appPackages
                        Surface(
                            onClick = {
                                onUpdate { ch ->
                                    val next = if (checked) ch.appPackages - app.packageName else (ch.appPackages + app.packageName).distinct()
                                    ch.copy(appPackages = next)
                                }
                            },
                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = if (checked) M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.22f) else Color.Transparent,
                                focusedContainerColor = M3Theme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f),
                                contentColor = M3Theme.colorScheme.onSurface,
                                focusedContentColor = M3Theme.colorScheme.onSurface,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(app.name, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (checked) M3ExpressiveTokens.AccentPrimary else Color.White.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (checked) Icon(Icons.Rounded.Check, null, tint = M3Theme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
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
internal fun EditorPillButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    selected: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = when {
        danger -> M3Theme.colorScheme.error.copy(alpha = 0.20f)
        selected -> M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.26f)
        else -> M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.27f)
    }
    val border = when {
        danger -> M3Theme.colorScheme.error.copy(alpha = 0.53f)
        selected -> M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.72f)
        else -> M3Theme.colorScheme.outlineVariant
    }
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = bg,
            contentColor = if (danger) M3Theme.colorScheme.error else M3Theme.colorScheme.onSurface,
            focusedContainerColor = if (danger) M3Theme.colorScheme.error else M3Theme.colorScheme.inverseSurface,
            focusedContentColor = if (danger) M3Theme.colorScheme.onError else M3Theme.colorScheme.inverseOnSurface,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, border), shape = RoundedCornerShape(999.dp)),
            focusedBorder = Border(BorderStroke(1.5.dp, Color.White), shape = RoundedCornerShape(999.dp)),
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) Icon(icon, null, modifier = Modifier.size(14.dp))
            Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
