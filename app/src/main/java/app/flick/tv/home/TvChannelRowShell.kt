// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.flick.tv.apps.AppEntry
import app.flick.tv.ui.components.horizontalFadingEdges
import app.flick.tv.ui.theme.TvLayout
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.TvChannelLayoutMode
import de.faserf.common.TvHomeChannelConfig

internal val PROJECTIVY_GUTTER_WIDTH: Dp = 44.dp

internal fun computeChannelGutterAlphas(
    isReordering: Boolean,
    gutterFocused: Boolean,
    isRowActive: Boolean,
): Pair<Float, Float> {
    val expanded = gutterFocused || isReordering
    val controlsAlpha = if (expanded) 1.0f else 0.0f
    val whisperAlpha = when {
        expanded -> 0.0f
        isRowActive -> 0.14f
        else -> 0.03f
    }
    return controlsAlpha to whisperAlpha
}

/**
 * Projectivy-Launcher-style row shell providing subtle left-gutter controls that stay
 * nearly invisible until the user navigates left onto them (or while reordering):
 * - Move handle (`▲/▼` live row reorder with D-Pad Up/Down, OK/Back to save)
 * - Tune button (`⚙` opens channel editor for this row)
 * - Quick-hide button (`👁` hides row immediately)
 */
@Composable
internal fun TvChannelRowShell(
    channel: TvHomeChannelConfig,
    isReordering: Boolean,
    showGutter: Boolean,
    enabled: Boolean,
    isRowActive: Boolean = false,
    reorderFocusRequester: FocusRequester? = null,
    onStartReorder: () -> Unit,
    onMoveDelta: (Int) -> Unit,
    onFinishReorder: () -> Unit,
    onEditChannel: () -> Unit,
    onHideChannel: () -> Unit,
    onRowFocused: () -> Unit = {},
    modifier: Modifier = Modifier,
    content: @Composable (contentStartPad: Dp) -> Unit,
) {
    var gutterFocused by remember { mutableStateOf(false) }
    val (targetControlsAlpha, targetWhisperAlpha) = computeChannelGutterAlphas(
        isReordering = isReordering,
        gutterFocused = gutterFocused,
        isRowActive = isRowActive,
    )
    val controlsVisible = gutterFocused || isReordering
    val controlsAlpha by animateFloatAsState(
        targetValue = targetControlsAlpha,
        animationSpec = tween(160),
        label = "gutterControlsAlpha_${channel.id}",
    )
    val controlsScale by animateFloatAsState(
        targetValue = if (controlsVisible) 1.0f else 0.84f,
        animationSpec = tween(160),
        label = "gutterControlsScale_${channel.id}",
    )
    val whisperAlpha by animateFloatAsState(
        targetValue = targetWhisperAlpha,
        animationSpec = tween(180),
        label = "gutterWhisper_${channel.id}",
    )
    val borderColor by animateColorAsState(
        targetValue = if (isReordering) M3ExpressiveTokens.AccentPrimary else Color.Transparent,
        animationSpec = tween(160),
        label = "reorderBorder_${channel.id}",
    )

    val rowShape = RoundedCornerShape(18.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (isReordering) {
                    Modifier
                        .padding(horizontal = 8.dp)
                        .clip(rowShape)
                        .background(M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.08f))
                        .border(1.5.dp, borderColor, rowShape)
                        .onPreviewKeyEvent { ev ->
                            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (ev.key) {
                                Key.DirectionUp -> { onMoveDelta(-1); true }
                                Key.DirectionDown -> { onMoveDelta(1); true }
                                Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Back -> {
                                    onFinishReorder(); true
                                }
                                else -> true
                            }
                        }
                } else Modifier,
            )
            .onFocusChanged { if (it.hasFocus) onRowFocused() },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showGutter) {
                Box(
                    modifier = Modifier
                        .width(PROJECTIVY_GUTTER_WIDTH)
                        .padding(start = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (whisperAlpha > 0.005f) {
                        Box(
                            modifier = Modifier
                                .width(2.5.dp)
                                .height(18.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White.copy(alpha = whisperAlpha)),
                        )
                    }
                    Column(
                        modifier = Modifier
                            .onFocusChanged { gutterFocused = it.hasFocus }
                            .graphicsLayer {
                                alpha = controlsAlpha
                                scaleX = controlsScale
                                scaleY = controlsScale
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        GutterIconButton(
                            icon = if (isReordering) Icons.Rounded.Check else Icons.Rounded.SwapVert,
                            contentDescription = if (isReordering) "Done moving" else "Reorder row",
                            active = isReordering,
                            enabled = enabled,
                            idleAlpha = 1f,
                            modifier = if (reorderFocusRequester != null) Modifier.focusRequester(reorderFocusRequester) else Modifier,
                            onClick = { if (isReordering) onFinishReorder() else onStartReorder() },
                        )
                        GutterIconButton(
                            icon = Icons.Rounded.Tune,
                            contentDescription = "Customize channel",
                            enabled = enabled && !isReordering,
                            idleAlpha = 1f,
                            onClick = onEditChannel,
                        )
                        if (channel.id != "your_apps") {
                            GutterIconButton(
                                icon = Icons.Rounded.VisibilityOff,
                                contentDescription = "Hide channel",
                                enabled = enabled && !isReordering,
                                idleAlpha = 1f,
                                onClick = onHideChannel,
                            )
                        }
                    }
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                if (isReordering) {
                    Text(
                        text = "▲ ▼ Reorder \"${channel.customTitle.ifBlank { de.faserf.common.TvHomeChannelsCodec.builtinDefaultTitle(channel.id) }}\" · OK to save",
                        color = M3ExpressiveTokens.AccentPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 10.dp, top = 6.dp, bottom = 2.dp),
                    )
                }
                content(if (showGutter) 10.dp else TvLayout.SafeHorizontal + TvLayout.HomeRowPadding)
            }
        }
    }
}

@Composable
private fun GutterIconButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    active: Boolean = false,
    idleAlpha: Float = 1f,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (active) M3ExpressiveTokens.AccentPrimary else M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.40f * idleAlpha),
            contentColor = if (active) M3Theme.colorScheme.onPrimary else M3Theme.colorScheme.onSurface.copy(alpha = idleAlpha),
            focusedContainerColor = M3Theme.colorScheme.inverseSurface,
            focusedContentColor = M3Theme.colorScheme.inverseOnSurface,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(0.8.dp, Color.White.copy(alpha = 0.22f * idleAlpha)), shape = CircleShape),
            focusedBorder = Border(BorderStroke(1.5.dp, M3ExpressiveTokens.AccentPrimary), shape = CircleShape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.12f),
        modifier = modifier.size(28.dp),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(15.dp))
        }
    }
}

/** Renders a user-created custom app category either as a horizontal LazyRow or a multi-row TV Grid. */
@Composable
internal fun CustomAppCategoryContent(
    channel: TvHomeChannelConfig,
    apps: List<AppEntry>,
    scrollState: LazyListState,
    startPad: Dp,
    enabled: Boolean,
    tileWidth: Dp,
    focusedScale: Float,
    showFocusedLabel: Boolean,
    compact: Boolean,
    itemModifier: (Int, AppEntry) -> Modifier,
    onLaunchApp: (AppEntry) -> Unit,
    onLongClickApp: (AppEntry) -> Unit,
) {
    if (apps.isEmpty()) {
        Text(
            text = "No apps assigned yet — press ⚙ on the left to add apps",
            color = Color.White.copy(alpha = 0.55f),
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = startPad, vertical = 10.dp),
        )
        return
    }
    if (channel.layoutMode == TvChannelLayoutMode.GRID) {
        val cols = when {
            tileWidth >= 165.dp -> 5
            tileWidth <= 125.dp -> 7
            else -> 6
        }
        val rows = remember(apps, cols) { apps.chunked(cols) }
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = startPad, end = TvLayout.SafeHorizontal, top = 6.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            rows.forEachIndexed { rIdx, rowApps ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    rowApps.forEachIndexed { cIdx, app ->
                        val flatIdx = rIdx * cols + cIdx
                        AppCard(
                            app = app,
                            enabled = enabled,
                            tileWidth = tileWidth,
                            focusedScale = focusedScale,
                            showFocusedLabel = showFocusedLabel,
                            compact = compact,
                            modifier = itemModifier(flatIdx, app),
                            onClick = { onLaunchApp(app) },
                            onLongClick = { onLongClickApp(app) },
                        )
                    }
                    repeat((cols - rowApps.size).coerceAtLeast(0)) {
                        Spacer(Modifier.width(tileWidth))
                    }
                }
            }
        }
    } else {
        LazyRow(
            state = scrollState,
            modifier = Modifier.fillMaxWidth().horizontalFadingEdges(scrollState, startFade = 42.dp, endFade = 36.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(start = startPad, end = TvLayout.SafeHorizontal, top = 8.dp, bottom = 10.dp),
        ) {
            itemsIndexed(apps, key = { _, app -> "${channel.id}:${app.packageName}" }, contentType = { _, _ -> "custom_app_card" }) { idx, app ->
                AppCard(
                    app = app,
                    enabled = enabled,
                    tileWidth = tileWidth,
                    focusedScale = focusedScale,
                    showFocusedLabel = showFocusedLabel,
                    compact = compact,
                    modifier = itemModifier(idx, app),
                    onClick = { onLaunchApp(app) },
                    onLongClick = { onLongClickApp(app) },
                )
            }
        }
    }
}
