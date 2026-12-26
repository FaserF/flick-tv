// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.os.Bundle
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.flick.tv.apps.AppEntry
import de.faserf.designsystem.adaptive.AdaptiveViewportMetrics
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.hamqtt.PhoneNotificationBadge
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import de.faserf.common.M3ExpressiveTokens

/**
 * Interactive 2D cell-grid workspace page supporting:
 * - Configurable `columns x rows` cell layout (4x4..8x10)
 * - Live drag-and-drop cell repositioning with spring settle + folder creation ring on icon hover
 * - Double-tap empty space & Long-press empty space hooks
 * - Hosted native Android `AppWidgetHostView` widgets with resize handles
 */
@Composable
fun PhoneWorkspaceGrid(
    pageIndex: Int,
    items: List<PhoneGridItem>,
    appsByPkg: Map<String, AppEntry>,
    badges: Map<String, PhoneNotificationBadge>,
    config: PhoneLauncherConfig,
    widgetHost: AppWidgetHost,
    resizingWidgetId: String?,
    onSetResizingWidget: (String?) -> Unit,
    onResizeWidget: (String, Int, Int) -> Unit,
    onRemoveItem: (String) -> Unit,
    onMoveOrMerge: (String, Int, Int, Int) -> Unit,
    onLaunchApp: (AppEntry, Rect?) -> Unit,
    onLaunchShortcut: (PhoneGridItem.ShortcutTile, Rect?) -> Unit,
    onLongPressApp: (AppEntry, PhoneGridItem.AppTile, Rect?) -> Unit,
    onOpenFolder: (PhoneGridItem.FolderTile, Rect?) -> Unit,
    onEmptyLongPress: () -> Unit,
    onEmptyDoubleTap: () -> Unit,
    onDragStateChanged: (Boolean) -> Unit,
    viewportMetrics: AdaptiveViewportMetrics? = null,
    onDropToDock: ((String, Offset) -> Boolean)? = null,
    appsByRef: Map<PhoneAppRef, AppEntry> = emptyMap(),
    onRequestPageShift: ((delta: Int, itemId: String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val pageItems = remember(items, pageIndex) { items.filter { it.page == pageIndex } }

    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    var settlingId by remember { mutableStateOf<String?>(null) }
    val settleAnim = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    var hoverCell by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var edgeHoverDelta by remember { mutableStateOf(0) }
    val edgeZonePx = with(density) { 30.dp.toPx() }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(pageIndex) {
                detectTapGestures(
                    onDoubleTap = { onEmptyDoubleTap() },
                    onLongPress = {
                        PhoneHaptics.longPress(view)
                        onEmptyLongPress()
                    },
                )
            },
    ) {
        val cellW = maxWidth / config.gridColumns
        val cellH = maxHeight / config.gridRows
        val cellWPx = with(density) { cellW.toPx() }.coerceAtLeast(1f)
        val cellHPx = with(density) { cellH.toPx() }.coerceAtLeast(1f)
        val maxWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val activeDragId = draggingId
        LaunchedEffect(activeDragId, edgeHoverDelta) {
            if (activeDragId != null && edgeHoverDelta != 0 && onRequestPageShift != null) {
                kotlinx.coroutines.delay(450L)
                val idToMove = activeDragId
                val delta = edgeHoverDelta
                draggingId = null
                dragOffset = Offset.Zero
                hoverCell = null
                edgeHoverDelta = 0
                onDragStateChanged(false)
                onRequestPageShift(delta, idToMove)
            }
        }
        val fitScale = (minOf(cellW.value, cellH.value) / 78f).coerceIn(0.62f, 1.15f)
        val cellMetrics = viewportMetrics?.computeCellMetrics(
            availableWidthDp = maxWidth.value,
            availableHeightDp = maxHeight.value,
            overrideColumns = config.gridColumns,
            overrideRows = config.gridRows,
            overrideDockSlots = config.dockSlots,
            iconScale = config.iconScale,
            compactMargins = config.compactMargins,
            wantsLabels = config.showHomeLabels,
        )
        val spacingPad = when (config.iconSpacing) {
            PhoneIconSpacing.COMPACT -> 0.dp
            PhoneIconSpacing.PIXEL -> 1.dp
            PhoneIconSpacing.SPACIOUS -> 4.dp
        }
        val scaledTileCfg = remember(config, fitScale, cellMetrics) {
            config.copy(
                iconScale = if (cellMetrics != null) config.iconScale else (config.iconScale * fitScale).coerceIn(0.6f, 1.25f),
                showHomeLabels = config.showHomeLabels && cellH.value >= 56f,
            )
        }

        if (draggingId != null && edgeHoverDelta != 0) {
            Box(
                modifier = Modifier
                    .align(if (edgeHoverDelta < 0) Alignment.CenterStart else Alignment.CenterEnd)
                    .size(width = 24.dp, height = maxHeight)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
            )
        }

        // Subtle target indicator & folder-creation ring while dragging
        hoverCell?.let { (hx, hy) ->
            val occupiedByApp = pageItems.any {
                it.id != draggingId && it.cellX == hx && it.cellY == hy &&
                    (it is PhoneGridItem.AppTile || it is PhoneGridItem.FolderTile)
            }
            Box(
                modifier = Modifier
                    .offset(x = cellW * hx, y = cellH * hy)
                    .size(cellW, cellH)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(if (occupiedByApp) 999.dp else 20.dp))
                    .background(
                        if (occupiedByApp) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                        else M3ExpressiveTokens.GlassHairline,
                    )
                    .border(
                        width = if (occupiedByApp) 2.dp else 1.dp,
                        color = if (occupiedByApp) MaterialTheme.colorScheme.primary else Color(0x66FFFFFF),
                        shape = RoundedCornerShape(if (occupiedByApp) 999.dp else 20.dp),
                    ),
            )
        }

        pageItems.forEach { item ->
            key(item.id) {
            val isDragging = draggingId == item.id
            val isSettling = settlingId == item.id
            val baseX = cellW * item.cellX
            val baseY = cellH * item.cellY
            val tileW = cellW * item.spanX
            val tileH = cellH * item.spanY

            Box(
                modifier = Modifier
                    .offset(x = baseX, y = baseY)
                    .size(tileW, tileH)
                    .padding(spacingPad)
                    .graphicsLayer {
                        if (isDragging) {
                            translationX = dragOffset.x
                            translationY = dragOffset.y
                            scaleX = 1.08f
                            scaleY = 1.08f
                            alpha = 0.94f
                        } else if (isSettling) {
                            translationX = settleAnim.value.x
                            translationY = settleAnim.value.y
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                when (item) {
                    is PhoneGridItem.AppTile -> {
                        val entry = resolveProfileEntry(item.packageName, item.userSerial, appsByRef, appsByPkg)
                        if (entry != null) {
                            PhoneAdaptiveIconTile(
                                entry = entry,
                                config = scaledTileCfg,
                                showLabel = scaledTileCfg.showHomeLabels && (cellMetrics?.showLabelFits ?: true),
                                badgeCount = if (entry.isWorkProfile) 0 else badges[entry.packageName]?.count ?: 0,
                                cellMetrics = cellMetrics,
                                onClick = { rect ->
                                    if (resizingWidgetId != null) onSetResizingWidget(null)
                                    else onLaunchApp(entry, rect)
                                },
                                onLongClick = { rect -> onLongPressApp(entry, item, rect) },
                                onDragStart = if (config.lockLayout) null else {
                                    {
                                        draggingId = item.id
                                        dragOffset = Offset.Zero
                                        hoverCell = item.cellX to item.cellY
                                        onDragStateChanged(true)
                                    }
                                },
                                onDragMove = { delta ->
                                    dragOffset += delta
                                    val absX = (item.cellX + 0.5f) * cellWPx + dragOffset.x
                                    edgeHoverDelta = when {
                                        onRequestPageShift == null -> 0
                                        absX < edgeZonePx -> -1
                                        absX > maxWidthPx - edgeZonePx -> 1
                                        else -> 0
                                    }
                                    val cx = (item.cellX + (dragOffset.x / cellWPx).roundToInt()).coerceIn(0, config.gridColumns - 1)
                                    val cy = (item.cellY + (dragOffset.y / cellHPx).roundToInt()).coerceIn(0, config.gridRows - 1)
                                    if (hoverCell != cx to cy) {
                                        hoverCell = cx to cy
                                        PhoneHaptics.tick(view)
                                    }
                                },
                                onDragEnd = {
                                    edgeHoverDelta = 0
                                    val target = hoverCell
                                    val releaseOffset = dragOffset
                                    val droppedToDock = onDropToDock?.invoke(
                                        item.id,
                                        Offset(
                                            x = (item.cellX + 0.5f) * cellWPx + releaseOffset.x,
                                            y = (item.cellY + 0.5f) * cellHPx + releaseOffset.y,
                                        ),
                                    ) == true
                                    val moved = !droppedToDock && target != null && (target.first != item.cellX || target.second != item.cellY)
                                    val startSettle = if (moved && target != null) {
                                        Offset(
                                            x = releaseOffset.x - (target.first - item.cellX) * cellWPx,
                                            y = releaseOffset.y - (target.second - item.cellY) * cellHPx,
                                        )
                                    } else {
                                        releaseOffset
                                    }
                                    draggingId = null
                                    dragOffset = Offset.Zero
                                    hoverCell = null
                                    onDragStateChanged(false)
                                    if (!droppedToDock && moved && target != null) {
                                        onMoveOrMerge(item.id, pageIndex, target.first, target.second)
                                    }
                                    if (!droppedToDock) {
                                        settlingId = item.id
                                        scope.launch {
                                            settleAnim.snapTo(startSettle)
                                            settleAnim.animateTo(Offset.Zero, FaserfMotion.dragSettle())
                                            if (settlingId == item.id) settlingId = null
                                        }
                                    }
                                },
                                onSwipeUp = if (config.swipeOnIconEnabled && !item.swipeShortcutId.isNullOrBlank()) {
                                    { rect ->
                                        val sc = PhoneShortcuts.loadForPackage(context, entry.packageName)
                                            .firstOrNull { it.id == item.swipeShortcutId }
                                        if (sc != null) PhoneShortcuts.launch(context, sc, view, rect)
                                    }
                                } else null,
                            )
                        }
                    }

                    is PhoneGridItem.ShortcutTile -> {
                        val entry = resolveProfileEntry(item.packageName, item.userSerial, appsByRef, appsByPkg)
                        if (entry != null) {
                            PhoneAdaptiveIconTile(
                                entry = entry.copy(name = item.label.ifBlank { entry.name }),
                                config = config,
                                showLabel = config.showHomeLabels,
                                onClick = { rect -> onLaunchShortcut(item, rect) },
                                onLongClick = { if (!config.lockLayout) onRemoveItem(item.id) },
                            )
                        }
                    }

                    is PhoneGridItem.FolderTile -> {
                        val entries = item.packages.mapNotNull { resolveEncodedProfileEntry(it, appsByRef, appsByPkg) }
                        val count = entries.sumOf { if (it.isWorkProfile) 0 else badges[it.packageName]?.count ?: 0 }
                        PhoneFolderPreviewTile(
                            title = item.title,
                            entries = entries,
                            config = scaledTileCfg,
                            showLabel = scaledTileCfg.showHomeLabels && (cellMetrics?.showLabelFits ?: true),
                            badgeCount = count,
                            cellMetrics = cellMetrics,
                            onClick = { rect -> onOpenFolder(item, rect) },
                            onSwipeUp = if (item.swipeFirstApp && entries.isNotEmpty()) {
                                { rect -> onLaunchApp(entries.first(), rect) }
                            } else null,
                        )
                    }

                    is PhoneGridItem.SmartWidgetTile -> {
                        val isResizing = resizingWidgetId == item.id
                        Box(modifier = Modifier.fillMaxSize()) {
                            SmartWidgetGridCard(
                                tile = item,
                                isResizing = isResizing,
                                onClick = {
                                    if (isResizing) onSetResizingWidget(null)
                                    else onSetResizingWidget(item.id)
                                },
                            )
                            if (isResizing) {
                                WidgetResizeOverlay(
                                    spanX = item.spanX,
                                    spanY = item.spanY,
                                    onGrowX = { onResizeWidget(item.id, item.spanX + 1, item.spanY) },
                                    onShrinkX = { onResizeWidget(item.id, item.spanX - 1, item.spanY) },
                                    onGrowY = { onResizeWidget(item.id, item.spanX, item.spanY + 1) },
                                    onShrinkY = { onResizeWidget(item.id, item.spanX, item.spanY - 1) },
                                    onRemove = { onRemoveItem(item.id); onSetResizingWidget(null) },
                                    modifier = Modifier.align(Alignment.BottomCenter).padding(6.dp),
                                )
                            }
                        }
                    }

                    is PhoneGridItem.WidgetTile -> {
                        val isResizing = resizingWidgetId == item.id
                        val widgetInfo = remember(item.appWidgetId) {
                            runCatching { AppWidgetManager.getInstance(context).getAppWidgetInfo(item.appWidgetId) }.getOrNull()
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(6.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(Color(0x660F172A))
                                .border(
                                    width = if (isResizing) 2.dp else 1.dp,
                                    color = if (isResizing) MaterialTheme.colorScheme.primary else M3ExpressiveTokens.GlassHairline,
                                    shape = RoundedCornerShape(22.dp),
                                ),
                        ) {
                            if (widgetInfo != null) {
                                val wDp = (tileW.value - 12f).toInt().coerceAtLeast(40)
                                val hDp = (tileH.value - 12f).toInt().coerceAtLeast(40)
                                val lastSizeTag = remember(item.id) { mutableStateOf<Pair<Int, Int>?>(null) }
                                AndroidView(
                                    factory = { ctx ->
                                        widgetHost.createView(ctx, item.appWidgetId, widgetInfo).apply {
                                            setAppWidget(item.appWidgetId, widgetInfo)
                                            setOnLongClickListener {
                                                PhoneHaptics.longPress(view)
                                                onSetResizingWidget(item.id)
                                                true
                                            }
                                        }
                                    },
                                    update = { hv ->
                                        val targetSize = wDp to hDp
                                        if (lastSizeTag.value != targetSize) {
                                            lastSizeTag.value = targetSize
                                            val opts = Bundle().apply {
                                                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, wDp)
                                                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, wDp)
                                                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, hDp)
                                                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, hDp)
                                            }
                                            runCatching { hv.updateAppWidgetOptions(opts) }
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else if (item.provider.isNotBlank()) {
                                val autoBound = remember(item.id, item.provider) {
                                    if (item.appWidgetId < 0) trySilentBindOsWidget(context, widgetHost, item.provider) else null
                                }
                                if (autoBound != null) {
                                    LaunchedEffect(autoBound) {
                                        PhoneWorkspaceStore.get(context).update { st ->
                                            st.copy(items = st.items.map {
                                                if (it.id == item.id && it is PhoneGridItem.WidgetTile) it.copy(appWidgetId = autoBound) else it
                                            })
                                        }
                                    }
                                }
                                UnboundOsWidgetPlaceholder(
                                    provider = item.provider,
                                    onTapBind = { launchInteractiveWidgetBind(context, widgetHost, item.provider) },
                                    modifier = Modifier.align(Alignment.Center),
                                )
                            } else {
                                Text(
                                    text = "Widget unavailable",
                                    color = Color(0xB3FFFFFF),
                                    fontSize = 12.sp,
                                    modifier = Modifier.align(Alignment.Center),
                                )
                            }
                            if (isResizing) {
                                WidgetResizeOverlay(
                                    spanX = item.spanX,
                                    spanY = item.spanY,
                                    onGrowX = { onResizeWidget(item.id, item.spanX + 1, item.spanY) },
                                    onShrinkX = { onResizeWidget(item.id, item.spanX - 1, item.spanY) },
                                    onGrowY = { onResizeWidget(item.id, item.spanX, item.spanY + 1) },
                                    onShrinkY = { onResizeWidget(item.id, item.spanX, item.spanY - 1) },
                                    onRemove = { onRemoveItem(item.id); onSetResizingWidget(null) },
                                    modifier = Modifier.align(Alignment.BottomCenter).padding(6.dp),
                                )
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
private fun WidgetResizeOverlay(
    spanX: Int,
    spanY: Int,
    onGrowX: () -> Unit,
    onShrinkX: () -> Unit,
    onGrowY: () -> Unit,
    onShrinkY: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xE60F172A))
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ResizeChip(Icons.Rounded.Remove, onShrinkX)
        Text("W$spanX", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold) // i18n-ignore
        ResizeChip(Icons.Rounded.Add, onGrowX)
        ResizeChip(Icons.Rounded.Remove, onShrinkY)
        Text("H$spanY", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold) // i18n-ignore
        ResizeChip(Icons.Rounded.Add, onGrowY)
        ResizeChip(Icons.Rounded.Close, onRemove, tint = M3ExpressiveTokens.AccentDanger)
    }
}

@Composable
private fun ResizeChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    tint: Color = Color.White,
) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(Color(0x33FFFFFF))
            .pointerInput(Unit) { detectTapGestures { onClick() } },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
    }
}
