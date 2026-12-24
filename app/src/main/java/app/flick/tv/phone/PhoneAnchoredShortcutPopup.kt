// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Dock
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import app.flick.tv.apps.AppEntry
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.PhoneNotificationBadge
import kotlin.math.roundToInt
import de.faserf.common.M3ExpressiveTokens

/**
 * Pixel-authentic spring popup anchored directly to the long-pressed app icon bounds:
 * - Native `LauncherApps` static/dynamic shortcuts (+ virtual SmartHome shortcuts)
 * - 1-tap Pin Shortcut to Home
 * - Live Notification Preview card with tap-to-open & swipe-to-dismiss
 * - Compact system icon bar (App Info, Widgets, Pin/Unpin Home & Dock, Hide, Uninstall)
 */
@Composable
fun PhoneAnchoredShortcutPopup(
    app: AppEntry,
    anchorBounds: Rect?,
    badge: PhoneNotificationBadge?,
    isPinnedHome: Boolean,
    isPinnedDock: Boolean,
    onLaunchShortcut: (PhoneShortcutInfo) -> Unit,
    onPinShortcut: (PhoneShortcutInfo) -> Unit,
    onToggleHome: () -> Unit,
    onToggleDock: () -> Unit,
    onOpenWidgetsForApp: () -> Unit,
    onHideApp: () -> Unit,
    onAppInfo: () -> Unit,
    onUninstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val shortcuts = remember(app.packageName) { PhoneShortcuts.loadForPackage(context, app.packageName, limit = 4) }

    val popupScale = remember { Animatable(0.82f) }
    LaunchedEffect(Unit) {
        popupScale.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium))
    }

    val screenWPx = with(density) { config.screenWidthDp.dp.toPx() }
    val screenHPx = with(density) { config.screenHeightDp.dp.toPx() }
    val popupW = 248.dp
    val popupWPx = with(density) { popupW.toPx() }
    val estHeightPx = with(density) { (110 + shortcuts.size * 48 + if (badge != null) 66 else 0).dp.toPx() }
    val anchorX = anchorBounds?.center?.x ?: (screenWPx / 2f)
    val anchorTop = anchorBounds?.top ?: (screenHPx * 0.45f)
    val anchorBottom = anchorBounds?.bottom ?: (screenHPx * 0.52f)
    val placeAbove = anchorTop > estHeightPx + with(density) { 64.dp.toPx() }
    val leftPx = (anchorX - popupWPx / 2f).coerceIn(with(density) { 14.dp.toPx() }, (screenWPx - popupWPx - with(density) { 14.dp.toPx() }).coerceAtLeast(14f))
    val topPx = if (placeAbove) anchorTop - estHeightPx - with(density) { 8.dp.toPx() }
    else (anchorBottom + with(density) { 8.dp.toPx() }).coerceAtMost((screenHPx - estHeightPx - 32f).coerceAtLeast(48f))

    var notifDragX by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x4D020617))
            .clickable(onClick = onDismiss),
    ) {
        Column(
            modifier = Modifier
                .offset { IntOffset(leftPx.roundToInt(), topPx.roundToInt()) }
                .width(popupW)
                .graphicsLayer {
                    scaleX = popupScale.value
                    scaleY = popupScale.value
                    alpha = popupScale.value.coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(
                        pivotFractionX = ((anchorX - leftPx) / popupWPx).coerceIn(0.15f, 0.85f),
                        pivotFractionY = if (placeAbove) 1f else 0f,
                    )
                }
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xF0111827))
                .border(1.dp, Color(0x38FFFFFF), RoundedCornerShape(24.dp))
                .clickable(enabled = false) {}
                .padding(vertical = 8.dp),
        ) {
            if (badge != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .graphicsLayer { translationX = notifDragX }
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f))
                        .pointerInput(badge.key) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    if (kotlin.math.abs(notifDragX) > 120f) {
                                        LauncherNotificationListenerService.dismissBadgeNotification(badge.key)
                                        PhoneHaptics.tick(view)
                                        onDismiss()
                                    } else notifDragX = 0f
                                },
                                onHorizontalDrag = { _, dx -> notifDragX += dx },
                            )
                        }
                        .clickable {
                            runCatching { badge.contentIntent?.send() }
                            onDismiss()
                        }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Notifications, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(badge.title.ifBlank { app.name }, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (badge.text.isNotBlank()) {
                            Text(badge.text, color = Color(0xCCFFFFFF), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                HorizontalDivider(color = Color(0x1FFFFFFF), modifier = Modifier.padding(vertical = 4.dp))
            }

            shortcuts.forEach { sc ->
                val scBmp = remember(sc.id) { sc.icon?.let { runCatching { it.toBitmap(64, 64).asImageBitmap() }.getOrNull() } }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onLaunchShortcut(sc); onDismiss() }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (scBmp != null) {
                        Image(bitmap = scBmp, contentDescription = null, modifier = Modifier.size(22.dp).clip(CircleShape))
                    } else {
                        Icon(Icons.Rounded.Bolt, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    }
                    Text(
                        text = sc.shortLabel,
                        color = Color.White,
                        fontSize = 13.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Pin shortcut",
                        tint = Color(0xB3CBD5E1),
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .clickable {
                                PhoneHaptics.confirm(view)
                                onPinShortcut(sc)
                                onDismiss()
                            },
                    )
                }
            }

            if (shortcuts.isNotEmpty()) {
                HorizontalDivider(color = Color(0x1FFFFFFF), modifier = Modifier.padding(vertical = 4.dp))
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                PopupActionChip(Icons.Rounded.PushPin, if (isPinnedHome) "Unpin" else "Home") { onToggleHome(); onDismiss() }
                PopupActionChip(Icons.Rounded.Dock, if (isPinnedDock) "Undock" else "Dock") { onToggleDock(); onDismiss() }
                PopupActionChip(Icons.Rounded.Widgets, "Widgets") { onOpenWidgetsForApp(); onDismiss() }
                PopupActionChip(Icons.Rounded.VisibilityOff, "Hide") { onHideApp(); onDismiss() }
                if (!app.packageName.startsWith("virtual.")) {
                    PopupActionChip(Icons.Rounded.Info, "Info") { onAppInfo(); onDismiss() }
                }
                if (app.canUninstall && !app.packageName.startsWith("virtual.")) {
                    PopupActionChip(Icons.Rounded.Delete, "Remove", tint = M3ExpressiveTokens.AccentDanger) { onUninstall(); onDismiss() }
                }
            }
        }
    }
}

@Composable
private fun PopupActionChip(
    icon: ImageVector,
    label: String,
    tint: Color = Color.White,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(18.dp))
    }
}
