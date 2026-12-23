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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.apps.AppEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun phoneShapeFor(shape: PhoneIconShape): Shape = when (shape) {
    PhoneIconShape.CIRCLE -> CircleShape
    PhoneIconShape.SQUIRCLE -> RoundedCornerShape(percent = 34)
    PhoneIconShape.ROUNDED_SQUARE -> RoundedCornerShape(percent = 24)
    PhoneIconShape.TEARDROP -> RoundedCornerShape(topStartPercent = 50, topEndPercent = 50, bottomEndPercent = 14, bottomStartPercent = 50)
}

@Composable
fun rememberCachedPhoneIcon(
    entry: AppEntry,
    shape: PhoneIconShape,
    themed: Boolean,
): ImageBitmap? {
    val context = LocalContext.current
    val bgTint = MaterialTheme.colorScheme.secondaryContainer.toArgb()
    val fgTint = MaterialTheme.colorScheme.onSecondaryContainer.toArgb()
    val key = remember(entry.packageName, shape, themed, bgTint, fgTint) {
        PhoneIconKey(entry.packageName, shape, themed, bgTint, fgTint)
    }
    var bitmap by remember(key) { mutableStateOf(PhoneIconCache.peek(key)) }
    LaunchedEffect(key) {
        if (bitmap == null) {
            bitmap = withContext(Dispatchers.Default) {
                PhoneIconCache.getOrRender(context, entry, shape, themed, bgTint, fgTint)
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
    iconSize: Dp = (56f * config.iconScale).dp,
    onClick: (Rect?) -> Unit,
    onLongClick: ((Rect?) -> Unit)? = null,
    onDragStart: ((Offset) -> Unit)? = null,
    onDragMove: ((Offset) -> Unit)? = null,
    onDragEnd: (() -> Unit)? = null,
    onSwipeUp: ((Rect?) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val bitmap = rememberCachedPhoneIcon(entry, config.iconShape, config.themedIcons)
    val shape = remember(config.iconShape) { phoneShapeFor(config.iconShape) }
    var pressed by remember { mutableStateOf(false) }
    var bounds by remember { mutableStateOf<Rect?>(null) }
    var swipeAccum by remember { mutableFloatStateOf(0f) }
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.90f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow),
        label = "iconPressScale",
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
        modifier = modifier
            .width(74.dp)
            .onGloballyPositioned { bounds = it.boundsInRoot() }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .pointerInput(entry.packageName, onLongClick != null) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    onTap = {
                        PhoneHaptics.tick(view)
                        onClick(bounds)
                    },
                    onLongPress = if (onLongClick != null) {
                        {
                            PhoneHaptics.longPress(view)
                            onLongClick(bounds)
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
                                    onSwipeUp(bounds)
                                }
                            },
                        )
                    }
                } else mod
            }
            .padding(vertical = 2.dp),
    ) {
        Box(modifier = Modifier.size(iconSize), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(shape)
                    .background(Color(0xFF1E293B))
                    .let { m ->
                        if (isAiSuggestion) m.border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.78f), shape)
                        else m
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = entry.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(
                        text = entry.name.take(1).uppercase(),
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (config.showNotificationDots && badgeCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(if (badgeCount > 1) 18.dp else 11.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .border(1.5.dp, Color(0xFF0F172A), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (badgeCount > 1) {
                        Text(
                            text = if (badgeCount > 9) "9+" else badgeCount.toString(),
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
        if (showLabel) {
            Text(
                text = entry.name,
                color = Color.White,
                fontSize = 11.5.sp,
                lineHeight = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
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
    iconSize: Dp = (56f * config.iconScale).dp,
    onClick: (Rect?) -> Unit,
    onSwipeUp: ((Rect?) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val shape = remember(config.iconShape) { phoneShapeFor(config.iconShape) }
    var bounds by remember { mutableStateOf<Rect?>(null) }
    var swipeAccum by remember { mutableFloatStateOf(0f) }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
        modifier = modifier
            .width(74.dp)
            .onGloballyPositioned { bounds = it.boundsInRoot() }
            .pointerInput(title) {
                detectTapGestures(onTap = { PhoneHaptics.tick(view); onClick(bounds) })
            }
            .let { mod ->
                if (config.swipeOnIconEnabled && onSwipeUp != null) {
                    mod.pointerInput(title, "folderSwipe") {
                        detectVerticalDragGestures(
                            onDragStart = { swipeAccum = 0f },
                            onDragEnd = { swipeAccum = 0f },
                            onVerticalDrag = { _, dy ->
                                swipeAccum += dy
                                if (swipeAccum < -72f) {
                                    swipeAccum = 0f
                                    PhoneHaptics.tick(view)
                                    onSwipeUp(bounds)
                                }
                            },
                        )
                    }
                } else mod
            }
            .padding(vertical = 2.dp),
    ) {
        Box(modifier = Modifier.size(iconSize)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(shape)
                    .background(Color(0x991E293B))
                    .border(1.dp, Color(0x44FFFFFF), shape)
                    .padding(7.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                val preview = entries.take(4)
                for (rowIdx in 0..1) {
                    Row(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        for (colIdx in 0..1) {
                            val app = preview.getOrNull(rowIdx * 2 + colIdx)
                            Box(modifier = Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
                                if (app != null) {
                                    val bmp = rememberCachedPhoneIcon(app, config.iconShape, config.themedIcons)
                                    if (bmp != null) {
                                        Image(bitmap = bmp, contentDescription = null, modifier = Modifier.fillMaxSize().clip(shape))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (config.showNotificationDots && badgeCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(11.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .border(1.5.dp, Color(0xFF0F172A), CircleShape),
                )
            }
        }
        if (showLabel) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
