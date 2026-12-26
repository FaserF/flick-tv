// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.apps.AppEntry
import de.faserf.designsystem.adaptive.CellLayoutMetrics
import de.faserf.designsystem.launcher.AdaptiveAppIconRenderer
import de.faserf.designsystem.launcher.CountBadgePill
import de.faserf.designsystem.launcher.ExpressiveFolderTile
import de.faserf.designsystem.launcher.TileBoundsHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val PhoneWallpaperTextShadow = Shadow(
    color = Color(0xCC000000),
    offset = Offset(0f, 1.5f),
    blurRadius = 5f,
)

fun phoneShapeFor(shape: PhoneIconShape): Shape =
    AdaptiveAppIconRenderer.toComposeShape(PhoneIconCache.toLauncherShape(shape))

@Composable
fun rememberCachedPhoneIcon(
    entry: AppEntry,
    shape: PhoneIconShape,
    themed: Boolean,
    iconPackPackage: String = "",
): ImageBitmap? {
    val context = LocalContext.current
    val bgTint = MaterialTheme.colorScheme.secondaryContainer.toArgb()
    val fgTint = MaterialTheme.colorScheme.onSecondaryContainer.toArgb()
    val key = remember(
        entry.packageName,
        entry.componentName,
        entry.userSerial,
        entry.icon != null,
        entry.artwork != null,
        shape,
        themed,
        bgTint,
        fgTint,
        iconPackPackage,
    ) {
        PhoneIconCache.cacheKeyFor(entry, shape, themed, bgTint, fgTint)
    }
    var bitmap by remember(key, iconPackPackage) { mutableStateOf(if (iconPackPackage.isBlank()) PhoneIconCache.peek(key) else null) }
    LaunchedEffect(key, iconPackPackage) {
        if (bitmap == null) {
            bitmap = withContext(Dispatchers.Default) {
                PhoneIconCache.getOrRender(context, entry, shape, themed, bgTint, fgTint, iconPackPackage = iconPackPackage)
            }
        }
    }
    return bitmap
}

@Composable
fun PhoneAdaptiveIconTile(
    entry: AppEntry,
    config: PhoneLauncherConfig,
    showLabel: Boolean,
    badgeCount: Int = 0,
    isAiSuggestion: Boolean = false,
    iconSize: Dp = (62f * config.iconScale).dp,
    cellMetrics: CellLayoutMetrics? = null,
    onClick: (Rect?) -> Unit,
    onLongClick: ((Rect?) -> Unit)? = null,
    onDragStart: ((Offset) -> Unit)? = null,
    onDragMove: ((Offset) -> Unit)? = null,
    onDragEnd: (() -> Unit)? = null,
    onSwipeUp: ((Rect?) -> Unit)? = null,
    fillCellWidth: Boolean = false,
    labelColor: Color? = null,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val bitmap = rememberCachedPhoneIcon(entry, config.iconShape, config.themedIcons, config.iconPackPackage)
    val shape = remember(config.iconShape) { phoneShapeFor(config.iconShape) }
    val boundsHolder = remember { TileBoundsHolder() }
    var pressed by remember { mutableStateOf(false) }
    var swipeAccum by remember { mutableFloatStateOf(0f) }
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.91f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium),
        label = "iconPressScale",
    )
    val resolvedIconSize = cellMetrics?.iconSizeDp?.dp ?: iconSize
    val resolvedTileWidth = cellMetrics?.tileWidthDp?.dp ?: if (showLabel) 76.dp else (resolvedIconSize + 4.dp)
    val resolvedLabelSp = cellMetrics?.labelSp ?: 11.5f

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = modifier
            .then(if (fillCellWidth) Modifier.fillMaxWidth() else Modifier.width(resolvedTileWidth))
            .onPlaced { coords -> if (coords.isAttached) boundsHolder.rect = coords.boundsInRoot() }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .pointerInput(entry.packageName, entry.userSerial, onLongClick != null) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    onTap = {
                        PhoneHaptics.tick(view)
                        onClick(boundsHolder.rect)
                    },
                    onLongPress = if (onLongClick != null) {
                        {
                            PhoneHaptics.longPress(view)
                            onLongClick(boundsHolder.rect)
                        }
                    } else null,
                )
            }
            .let { mod ->
                if (onDragStart != null && onDragMove != null && onDragEnd != null) {
                    mod.pointerInput(entry.packageName, "drag") {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { off -> onDragStart(off) },
                            onDrag = { change, amount -> change.consume(); onDragMove(amount) },
                            onDragEnd = { onDragEnd() },
                            onDragCancel = { onDragEnd() },
                        )
                    }
                } else mod
            }
            .let { mod ->
                if (config.swipeOnIconEnabled && onSwipeUp != null) {
                    mod.pointerInput(entry.packageName, "swipeUp") {
                        detectVerticalDragGestures(
                            onDragStart = { swipeAccum = 0f },
                            onDragEnd = { swipeAccum = 0f },
                            onDragCancel = { swipeAccum = 0f },
                            onVerticalDrag = { _, dy ->
                                swipeAccum += dy
                                if (swipeAccum < -72f) {
                                    swipeAccum = 0f
                                    PhoneHaptics.tick(view)
                                    onSwipeUp(boundsHolder.rect)
                                }
                            },
                        )
                    }
                } else mod
            }
            .padding(vertical = 1.dp),
    ) {
        Box(modifier = Modifier.size(resolvedIconSize), contentAlignment = Alignment.Center) {
            val useLiveClock = config.liveClockIconEnabled &&
                config.iconPackPackage.isBlank() &&
                isDynamicClockApp(entry)
            if (useLiveClock) {
                DynamicClockIcon(
                    shape = shape,
                    themed = config.themedIcons,
                    size = resolvedIconSize,
                    contentDesc = entry.name,
                    modifier = if (isAiSuggestion) {
                        Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.85f), shape)
                    } else Modifier,
                )
            } else Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(shape)
                    .let { m ->
                        // No dark backing plate behind rendered adaptive icons!
                        if (bitmap == null) m.background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f))
                        else m
                    }
                    .let { m ->
                        if (isAiSuggestion) m.border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.85f), shape)
                        else m
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = entry.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = if (entry.isArchived) 0.72f else 1f },
                    )
                } else {
                    Text(
                        text = entry.name.take(1).uppercase(),
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (entry.isWorkProfile) {
                de.faserf.designsystem.launcher.WorkProfileBadge(
                    ringColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.align(Alignment.BottomEnd),
                )
            }
            if (entry.isArchived) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(Color(0xDD0F172A))
                        .border(1.dp, Color(0x66FFFFFF), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CloudDownload,
                        contentDescription = "Archived",
                        tint = Color(0xFFBAE6FD),
                        modifier = Modifier.size(11.dp),
                    )
                }
            }
            if (config.showNotificationDots && config.badgeStyle != PhoneBadgeStyle.OFF && badgeCount > 0) {
                if (config.badgeStyle == PhoneBadgeStyle.DOT) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .border(1.dp, MaterialTheme.colorScheme.surface, CircleShape),
                    )
                } else {
                    CountBadgePill(
                        count = badgeCount,
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.align(Alignment.TopEnd),
                    )
                }
            }
        }
        if (showLabel) {
            Text(
                text = entry.name,
                style = TextStyle(
                    color = labelColor ?: Color.White,
                    fontSize = resolvedLabelSp.sp,
                    lineHeight = (resolvedLabelSp + 2.5f).sp,
                    letterSpacing = (-0.1).sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    shadow = if (labelColor == null) PhoneWallpaperTextShadow else null,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
fun PhoneFolderPreviewTile(
    title: String,
    entries: List<AppEntry>,
    config: PhoneLauncherConfig,
    showLabel: Boolean,
    badgeCount: Int = 0,
    iconSize: Dp = (62f * config.iconScale).dp,
    cellMetrics: CellLayoutMetrics? = null,
    onClick: (Rect?) -> Unit,
    onSwipeUp: ((Rect?) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val shape = remember(config.iconShape) { phoneShapeFor(config.iconShape) }
    val boundsHolder = remember { TileBoundsHolder() }
    var swipeAccum by remember { mutableFloatStateOf(0f) }

    val resolvedMetrics = cellMetrics ?: CellLayoutMetrics(
        columns = config.gridColumns,
        rows = config.gridRows,
        dockSlots = config.dockSlots,
        cellWidthDp = 76f,
        cellHeightDp = iconSize.value + 20f,
        tileWidthDp = 76f,
        iconSizeDp = iconSize.value,
        badgeSizeDp = 18f,
        labelSp = 11.5f,
        showLabelFits = showLabel,
        horizontalEdgePaddingDp = 8f,
        targetIconBitmapPx = 192,
    )

    val swipeModifier = if (config.swipeOnIconEnabled && onSwipeUp != null) {
        Modifier.pointerInput(title, "folderSwipe") {
            detectVerticalDragGestures(
                onDragStart = { swipeAccum = 0f },
                onDragEnd = { swipeAccum = 0f },
                onVerticalDrag = { _, dy ->
                    swipeAccum += dy
                    if (swipeAccum < -72f) {
                        swipeAccum = 0f
                        PhoneHaptics.tick(view)
                        onSwipeUp(boundsHolder.rect)
                    }
                },
            )
        }
    } else Modifier

    ExpressiveFolderTile(
        label = title,
        metrics = resolvedMetrics,
        badgeCount = if (config.showNotificationDots) badgeCount else 0,
        showLabel = showLabel,
        iconShape = PhoneIconCache.toLauncherShape(config.iconShape),
        boundsHolder = boundsHolder,
        onClick = {
            PhoneHaptics.tick(view)
            onClick(boundsHolder.rect)
        },
        modifier = modifier.then(swipeModifier),
    ) { _ ->
        val preview = entries.take(4)
        if (preview.size in 1..2) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                preview.forEach { app ->
                    Box(modifier = Modifier.weight(1f).fillMaxSize().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        val bmp = rememberCachedPhoneIcon(app, config.iconShape, config.themedIcons)
                        if (bmp != null) {
                            Image(
                                bitmap = bmp,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize().clip(shape),
                            )
                        }
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                for (rowIdx in 0..1) {
                    Row(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        for (colIdx in 0..1) {
                            val app = preview.getOrNull(rowIdx * 2 + colIdx)
                            Box(modifier = Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
                                if (app != null) {
                                    val bmp = rememberCachedPhoneIcon(app, config.iconShape, config.themedIcons)
                                    if (bmp != null) {
                                        Image(
                                            bitmap = bmp,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize().clip(shape),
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
}
