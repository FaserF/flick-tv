// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dock
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FlickApplication
import app.flick.tv.R
import app.flick.tv.apps.AppActionUtils
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.AppRunningState
import app.flick.tv.apps.RunningDetectionSource
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.PhoneNotificationBadge
import de.faserf.pwaengine.PwaRegistryStore
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * Android 17 QPR3 / 18 Beta inspired split 2-card long-press popup:
 * Top card = App info, Pause app, Widgets, Remove/Pin, Bubble, expandable More.
 * Bottom card = Native shortcuts with circular `+` pin buttons.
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
    onLockApp: (() -> Unit)? = null,
    onAppInfo: () -> Unit,
    onUninstall: () -> Unit,
    onDismiss: () -> Unit,
    onMoveToPage: (() -> Unit)? = null,
    onForceStop: (() -> Unit)? = null,
    onOpenStore: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val scope = rememberCoroutineScope()
    val phoneCfg by remember(context) { PhoneLauncherPrefsStore.get(context) }.state.collectAsState()
    val ecosystem = remember(context) { (context.applicationContext as? FlickApplication)?.ecosystem }
    val isExcludedSystem = remember(app.packageName, context.packageName) {
        AppActionUtils.isExcludedFromSystemActions(app.packageName, context.packageName)
    }
    val shortcuts = remember(app.packageName) { PhoneShortcuts.loadForPackage(context, app.packageName, limit = 4) }
    val suggestions = remember(app.packageName, app.name, badge?.count, isPinnedHome, isPinnedDock) {
        PhoneSmartPopupSuggestions.buildFor(context, app, badge, isPinnedHome, isPinnedDock, limit = 3)
    }
    var pwaBadge by remember(app.packageName) {
        mutableStateOf(PhoneSmartPopupSuggestions.resolvePwaVersionBadge(context, app.packageName))
    }
    val metadata = remember(app.packageName) { AppActionUtils.readAppMetadata(context, app.packageName) }
    val versionLabel = remember(metadata.versionName) { AppActionUtils.formatVersionLabel(metadata.versionName) }
    var runningState by remember(app.packageName) {
        mutableStateOf(AppRunningState(isRunning = false, source = RunningDetectionSource.NONE))
    }
    var showMoreActions by remember { mutableStateOf(false) }

    LaunchedEffect(app.packageName, badge?.count, isExcludedSystem) {
        if (!isExcludedSystem) {
            runningState = AppActionUtils.detectBackgroundState(
                context = context,
                packageName = app.packageName,
                hasActiveNotification = (badge?.count ?: 0) > 0,
            )
        }
    }

    val popupScale = remember { Animatable(0.86f) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var popupSize by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(popupSize.height > 0) {
        if (popupSize.height > 0) popupScale.animateTo(1f, spring(0.68f, Spring.StiffnessMedium))
    }

    val containerWPx = if (containerSize.width > 0) containerSize.width.toFloat() else with(density) { config.screenWidthDp.dp.toPx() }
    val containerHPx = if (containerSize.height > 0) containerSize.height.toFloat() else with(density) { config.screenHeightDp.dp.toPx() }
    val popupW = 286.dp
    val popupWPx = if (popupSize.width > 0) popupSize.width.toFloat() else with(density) { popupW.toPx() }
    val isVirtual = app.packageName.startsWith("virtual.") || app.packageName.startsWith("de.faserf.virtual.")
    val showHeaderPill = app.isWorkProfile || pwaBadge != null || phoneCfg.popupShowDiagnostics
    val estHeightDp = 240 + (if (showHeaderPill) 56 else 0) + (if (badge != null) 70 else 0) +
        (if (shortcuts.isNotEmpty()) 16 + shortcuts.size * 50 else 0)
    val popupHPx = if (popupSize.height > 0) popupSize.height.toFloat() else with(density) { estHeightDp.dp.toPx() }

    val gapPx = with(density) { 10.dp.toPx() }
    val edgeMarginPx = with(density) { 14.dp.toPx() }
    val topSafePx = WindowInsets.statusBars.getTop(density).toFloat() + with(density) { 12.dp.toPx() }
    val bottomSafePx = WindowInsets.navigationBars.getBottom(density).toFloat() + with(density) { 12.dp.toPx() }

    val anchorX = anchorBounds?.center?.x ?: (containerWPx / 2f)
    val anchorTop = anchorBounds?.top ?: (containerHPx * 0.45f)
    val anchorBottom = anchorBounds?.bottom ?: (containerHPx * 0.52f)
    val spaceAbove = anchorTop - gapPx - topSafePx
    val spaceBelow = (containerHPx - bottomSafePx) - (anchorBottom + gapPx)
    val placeAbove = spaceAbove >= popupHPx || (spaceAbove >= spaceBelow && spaceBelow < popupHPx)

    val maxLeftPx = (containerWPx - popupWPx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
    val leftPx = (anchorX - popupWPx / 2f).coerceIn(edgeMarginPx, maxLeftPx)
    val maxTopPx = (containerHPx - popupHPx - bottomSafePx).coerceAtLeast(topSafePx)
    val topPx = if (placeAbove) (anchorTop - popupHPx - gapPx).coerceIn(topSafePx, maxTopPx) else (anchorBottom + gapPx).coerceIn(topSafePx, maxTopPx)

    val handleSuggestion: (PopupSmartSuggestion) -> Unit = { suggestion ->
        PhoneHaptics.tick(view)
        val pwaId = PhoneSmartPopupSuggestions.pwaIdFromPackage(app.packageName)
        when (suggestion.kind) {
            PopupSuggestionActionKind.COMPANION_ACTION -> {
                val resolved = PhoneCompanionBridge.resolveForApp(context, app.packageName, app.name)
                val action = resolved?.spec?.quickActions?.firstOrNull { it.id == suggestion.companionActionId }
                if (resolved != null && action != null) PhoneCompanionBridge.executeAction(context, resolved, action)
                onDismiss()
            }
            PopupSuggestionActionKind.CHECK_PWA_UPDATE -> scope.launch {
                val updated = runCatching { PwaRegistryStore.checkForUpdate(context, pwaId) }.getOrNull()
                val msg = if (updated != null) {
                    pwaBadge = "PWA · v${updated.version}"
                    "${app.name} is on v${updated.version}"
                } else "Could not check updates for ${app.name}"
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                onDismiss()
            }
            PopupSuggestionActionKind.MANAGE_PWA -> { ecosystem?.openOverlay(EcosystemOverlay.PwaManager); onDismiss() }
            PopupSuggestionActionKind.CLEAR_PWA_CACHE -> {
                runCatching { PwaRegistryStore.getById(context, pwaId)?.let { PwaRegistryStore.clearPwaData(context, it) } }
                Toast.makeText(context, "Web cache cleared", Toast.LENGTH_SHORT).show()
                onDismiss()
            }
            PopupSuggestionActionKind.OPEN_MUSIC_HUB -> { ecosystem?.openOverlay(EcosystemOverlay.Music); onDismiss() }
            PopupSuggestionActionKind.OPEN_SMART_HOME -> { ecosystem?.openOverlay(EcosystemOverlay.LauncherThreeWay); onDismiss() }
            PopupSuggestionActionKind.OPEN_NOTIF_BLOCKER -> { ecosystem?.openOverlay(EcosystemOverlay.NotificationBlocker); onDismiss() }
            PopupSuggestionActionKind.MUTE_APP_NOTIFS -> {
                PhoneSmartPopupSuggestions.muteAppNotifications(context, app, badge)
                Toast.makeText(context, "Muted notifications from ${app.name}", Toast.LENGTH_SHORT).show()
                onDismiss()
            }
            PopupSuggestionActionKind.PIN_DOCK -> { onToggleDock(); onDismiss() }
            PopupSuggestionActionKind.PIN_HOME -> { onToggleHome(); onDismiss() }
        }
    }

    var notifDragX by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
            .clickable(onClick = onDismiss),
    ) {
        Column(
            modifier = Modifier
                .offset { IntOffset(leftPx.roundToInt(), topPx.roundToInt()) }
                .width(popupW)
                .onSizeChanged { popupSize = it }
                .graphicsLayer {
                    scaleX = popupScale.value
                    scaleY = popupScale.value
                    alpha = if (popupSize.height > 0) popupScale.value.coerceIn(0f, 1f) else 0f
                    transformOrigin = TransformOrigin(
                        ((anchorX - leftPx) / popupWPx).coerceIn(0.15f, 0.85f),
                        if (placeAbove) 1f else 0f,
                    )
                }
                .clickable(enabled = false) {},
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (showHeaderPill) {
                PopupHeaderPill(app.name, pwaBadge, app.isWorkProfile) {
                    PhoneHaptics.tick(view)
                    onDismiss()
                }
            }
            if (badge != null) {
                PopupNotificationCard(
                    appName = app.name,
                    badge = badge,
                    dragX = notifDragX,
                    onDrag = { notifDragX += it },
                    onDragEnd = {
                        if (abs(notifDragX) > 120f) {
                            LauncherNotificationListenerService.dismissBadgeNotification(badge.key)
                            PhoneHaptics.tick(view)
                            onDismiss()
                        } else notifDragX = 0f
                    },
                    onClick = { runCatching { badge.contentIntent?.send() }; onDismiss() },
                )
            }

            // Card 1: Clean vertical action list (App info, Pause, Widgets, Remove, Bubble, More)
            PopupActionListCard(
                app = app,
                isExcludedSystem = isExcludedSystem,
                isVirtual = isVirtual,
                isPinnedHome = isPinnedHome,
                isPinnedDock = isPinnedDock,
                isRunning = runningState.isRunning,
                showBubbleAction = phoneCfg.popupShowBubbleAction,
                showDiagnostics = phoneCfg.popupShowDiagnostics,
                versionLabel = versionLabel,
                showMoreActions = showMoreActions,
                onToggleMore = { PhoneHaptics.tick(view); showMoreActions = !showMoreActions },
                onAppInfo = { PhoneHaptics.tick(view); onAppInfo(); onDismiss() },
                onPauseApp = { PhoneHaptics.tick(view); openPauseOrWellbeing(context, app, badge); onDismiss() },
                onWidgets = { PhoneHaptics.tick(view); onOpenWidgetsForApp(); onDismiss() },
                onToggleHome = { PhoneHaptics.tick(view); onToggleHome(); onDismiss() },
                onBubble = { PhoneHaptics.tick(view); openAppBubbleSettings(context, app.packageName); onDismiss() },
                onToggleDock = { PhoneHaptics.tick(view); onToggleDock(); onDismiss() },
                onMoveToPage = if (isPinnedHome && onMoveToPage != null) {
                    { PhoneHaptics.tick(view); onDismiss(); onMoveToPage() }
                } else null,
                onHideApp = { PhoneHaptics.tick(view); onHideApp(); onDismiss() },
                onLockApp = onLockApp?.let { lock -> { PhoneHaptics.tick(view); lock(); onDismiss() } },
                onUninstall = { PhoneHaptics.tick(view); onUninstall(); onDismiss() },
                onOpenStore = onOpenStore?.let { open -> { PhoneHaptics.tick(view); open(); onDismiss() } },
                onForceStop = onForceStop?.let { stop -> { PhoneHaptics.confirm(view); onDismiss(); stop() } },
            )

            // Card 2: Separate native shortcuts card with circular `+` pin buttons
            if (shortcuts.isNotEmpty()) {
                PopupShortcutsCard(
                    shortcuts = shortcuts,
                    onLaunchShortcut = { sc -> onLaunchShortcut(sc); onDismiss() },
                    onPinShortcut = { sc -> PhoneHaptics.confirm(view); onPinShortcut(sc); onDismiss() },
                )
            }

            if (phoneCfg.popupShowDiagnostics && suggestions.isNotEmpty()) {
                ExpressivePopupCard {
                    Column(modifier = Modifier.padding(vertical = 6.dp)) {
                        Text(
                            stringResource(R.string.popup_suggested),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                        )
                        suggestions.forEach { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { handleSuggestion(item) }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.secondaryContainer),
                                ) {
                                    Icon(
                                        suggestionIcon(item),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.label, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(item.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
private fun PopupHeaderPill(title: String, pwaBadge: String?, isWorkProfile: Boolean, onClose: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    ExpressivePopupCard {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (isWorkProfile) {
                Text(
                    text = stringResource(R.string.phone_popup_work_badge),
                    color = scheme.onTertiaryContainer,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(scheme.tertiaryContainer)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            pwaBadge?.let {
                Text(
                    text = it,
                    color = scheme.onSecondaryContainer,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(scheme.secondaryContainer)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClose),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(28.dp).clip(CircleShape).background(scheme.surfaceContainerHighest),
                ) {
                    Icon(Icons.Rounded.Close, "Close menu", tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun PopupNotificationCard(
    appName: String,
    badge: PhoneNotificationBadge,
    dragX: Float,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    ExpressivePopupCard(
        modifier = Modifier
            .graphicsLayer { translationX = dragX }
            .pointerInput(badge.key) { detectHorizontalDragGestures(onDragEnd = onDragEnd, onHorizontalDrag = { _, dx -> onDrag(dx) }) }
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(30.dp).clip(CircleShape).background(scheme.primaryContainer)) {
                Icon(Icons.Rounded.Notifications, null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(16.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(badge.title.ifBlank { appName }, color = scheme.onSurface, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (badge.text.isNotBlank()) Text(badge.text, color = scheme.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (badge.count > 1) {
                Text(
                    badge.count.toString(),
                    color = scheme.onPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(CircleShape).background(scheme.primary).padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

private fun suggestionIcon(item: PopupSmartSuggestion): ImageVector = when (item.kind) {
    PopupSuggestionActionKind.COMPANION_ACTION -> PhoneCompanionBridge.iconForKey(item.iconKey)
    PopupSuggestionActionKind.CHECK_PWA_UPDATE -> Icons.Rounded.Update
    PopupSuggestionActionKind.MANAGE_PWA -> Icons.Rounded.Tune
    PopupSuggestionActionKind.CLEAR_PWA_CACHE -> Icons.Rounded.CleaningServices
    PopupSuggestionActionKind.OPEN_MUSIC_HUB -> Icons.Rounded.MusicNote
    PopupSuggestionActionKind.OPEN_SMART_HOME -> Icons.Rounded.Home
    PopupSuggestionActionKind.OPEN_NOTIF_BLOCKER -> Icons.Rounded.Notifications
    PopupSuggestionActionKind.MUTE_APP_NOTIFS -> Icons.Rounded.NotificationsOff
    PopupSuggestionActionKind.PIN_DOCK -> Icons.Rounded.Dock
    PopupSuggestionActionKind.PIN_HOME -> Icons.Rounded.PushPin
}
