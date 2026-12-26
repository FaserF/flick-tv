// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.ContinueItem
import app.flick.tv.ui.components.TvAction
import app.flick.tv.ui.components.TvFocusSurface
import app.flick.tv.ui.components.horizontalFadingEdges
import app.flick.tv.ui.icons.FlickIcons
import app.flick.tv.ui.theme.TvLayout
import de.faserf.common.TvChannelLayoutMode
import de.faserf.common.TvHomeChannelConfig
import de.faserf.designsystem.glass.SkeletonAppRow

@Composable
internal fun YourAppsChannelBody(
    channel: TvHomeChannelConfig,
    ctx: FlickHomeRowContext,
    startPad: Dp,
    appWidth: Dp,
    rowStyle: RowVisualStyle,
    isRowActive: Boolean,
    showGutter: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = rowStyle.verticalPaddingDp.dp)) {
        if (channel.showTitle) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = startPad, end = TvLayout.SafeHorizontal),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    channel.customTitle.ifBlank { stringResource(R.string.tv_row_your_apps) },
                    fontSize = rowStyle.headerSizeSp.sp,
                    fontWeight = if (isRowActive && !ctx.isIdle) FontWeight.SemiBold else FontWeight.Medium,
                    color = Color.White.copy(alpha = rowStyle.headerAlpha),
                )
                if (!ctx.child && ctx.state.settings.showHomeAssistant && ctx.state.haConfiguration.configured) {
                    TvAction(
                        label = "Home Assistant",
                        icon = FlickIcons.HomeAssistant,
                        enabled = ctx.backgroundEnabled,
                        modifier = ctx.homeFocus("home-assistant", false, ctx.lastTopAction == "home-assistant", "your_apps", 0),
                        onClick = { ctx.onOpenPanel(HomePanel.HomeAssistantControls) },
                    )
                }
            }
        }
        val visibleApps = ctx.displayedApps.take(if (channel.maxItems > 0) channel.maxItems else ctx.displayedApps.size)
        if (channel.layoutMode == TvChannelLayoutMode.GRID) {
            CustomAppCategoryContent(
                channel = channel,
                apps = visibleApps,
                scrollState = ctx.appsScroll,
                startPad = startPad,
                enabled = ctx.backgroundEnabled,
                tileWidth = appWidth,
                focusedScale = rowStyle.cardFocusedScale,
                showFocusedLabel = isRowActive && !ctx.isIdle,
                compact = ctx.state.settings.compactTiles,
                itemModifier = { idx, app ->
                    ctx.homeFocus("app:${app.packageName}", idx == 0 && !showGutter, ctx.child && idx == visibleApps.lastIndex, "your_apps", idx)
                },
                onLaunchApp = { app -> if (ctx.moving != null) ctx.onSaveMove() else ctx.actions.launchApp(app) },
                onLongClickApp = { app -> ctx.onOpenPanel(HomePanel.AppOptions(app)) },
            )
        } else {
            LazyRow(
                state = ctx.appsScroll,
                modifier = Modifier.fillMaxWidth().horizontalFadingEdges(ctx.appsScroll, startFade = 42.dp, endFade = 36.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(start = startPad, end = TvLayout.SafeHorizontal, top = 8.dp, bottom = 10.dp),
            ) {
                itemsIndexed(visibleApps, key = { _, app -> app.packageName }, contentType = { _, _ -> "app_card" }) { index, app ->
                    AppCard(
                        app,
                        enabled = ctx.backgroundEnabled,
                        tileWidth = appWidth,
                        focusedScale = rowStyle.cardFocusedScale,
                        showFocusedLabel = isRowActive && !ctx.isIdle,
                        modifier = ctx.homeFocus("app:${app.packageName}", index == 0 && !showGutter, ctx.child && index == visibleApps.lastIndex, "your_apps", index),
                        compact = ctx.state.settings.compactTiles,
                        moving = ctx.moving == app.packageName,
                        onClick = { if (ctx.moving != null) ctx.onSaveMove() else ctx.actions.launchApp(app) },
                        onLongClick = { ctx.onOpenPanel(HomePanel.AppOptions(app)) },
                    )
                }
                if (!ctx.child) item(key = "all-apps") {
                    TvFocusSurface(
                        onClick = { ctx.onOpenPanel(HomePanel.AllApps) },
                        enabled = ctx.backgroundEnabled,
                        focusedScale = rowStyle.cardFocusedScale,
                        focusedBorderColor = Color.White,
                        focusedBorderWidth = 2.5.dp,
                        focusedGlowColor = M3Theme.colorScheme.primary.copy(alpha = 0.40f),
                        focusedGlowElevation = 14.dp,
                        modifier = ctx.homeFocus("all-apps", visibleApps.isEmpty() && !showGutter, true, "your_apps", visibleApps.size).width(appWidth).aspectRatio(16f / 9f),
                    ) {
                        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Default.Apps, "All apps", Modifier.size(28.dp))
                            Text(stringResource(R.string.ui_all_apps), fontSize = 11.sp)
                        }
                    }
                }
            }
        }
        if (shouldShowColdStartSkeleton(ctx.state.loading, !ctx.appsEmpty)) SkeletonAppRow(count = 7, tileWidth = appWidth, horizontalPadding = startPad)
        if (!ctx.state.loading && ctx.child && ctx.displayedApps.isEmpty()) {
            Text(stringResource(R.string.ui_no_allowed_apps), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = startPad))
        }
    }
}

@Composable
internal fun MediaContinueChannelBody(
    title: String,
    showTitle: Boolean,
    items: List<ContinueItem>,
    keyPrefix: String,
    rowKey: String,
    scrollState: LazyListState,
    startPad: Dp,
    rowVPad: Dp,
    headerSizeSp: Float,
    headerWeight: FontWeight,
    headerAlpha: Float,
    mediaWidth: Dp,
    focusedScale: Float,
    showGutter: Boolean,
    ctx: FlickHomeRowContext,
    isChannel: Boolean = false,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = rowVPad)) {
        if (showTitle) {
            Text(title, fontSize = headerSizeSp.sp, fontWeight = headerWeight, color = Color.White.copy(alpha = headerAlpha), modifier = Modifier.padding(horizontal = startPad))
        }
        LazyRow(
            state = scrollState,
            modifier = Modifier.fillMaxWidth().horizontalFadingEdges(scrollState, startFade = 42.dp, endFade = 36.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            contentPadding = PaddingValues(start = startPad, end = TvLayout.SafeHorizontal, top = 10.dp, bottom = 12.dp),
        ) {
            itemsIndexed(
                items,
                key = { _, item -> if (isChannel) "${keyPrefix}${item.id}" else item.id },
                contentType = { _, _ -> if (isChannel) "channel_card" else "continue_card" },
            ) { idx, item ->
                ContinueCard(
                    item, enabled = ctx.backgroundEnabled, cardWidth = mediaWidth, focusedScale = focusedScale,
                    modifier = ctx.homeFocus("$keyPrefix${item.id}", idx == 0 && !showGutter, idx == items.lastIndex, rowKey, idx),
                    onFocused = if (isChannel) ({}) else ctx.onContinueFocus,
                    onClick = { ctx.actions.openContinue(item) },
                    onLongClick = { ctx.onOpenPanel(HomePanel.ContinueOptions(item)) },
                )
            }
        }
    }
}

@Composable
internal fun CustomizeChannelsFooterButton(
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 18.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        TvAction(
            label = "Customize Channels",
            icon = Icons.Rounded.Tune,
            enabled = enabled,
            modifier = modifier,
            onClick = onClick,
        )
    }
}

@Composable
internal fun rememberChannelScrollState(): LazyListState = rememberLazyListState()

internal fun computeEffectiveRowAlpha(rowKey: String, isRowActive: Boolean, isIdle: Boolean, compactTiles: Boolean, fontScale: Float): RowVisualStyle =
    resolveRowVisualStyle(isRowActive, isIdle, compactTiles, fontScale)

@Composable
internal fun animatedRowAlpha(target: Float, label: String): Float {
    val v by animateFloatAsState(target, tween(180, easing = de.faserf.designsystem.motion.FaserfMotion.EaseEmphasized), label = label)
    return v
}
