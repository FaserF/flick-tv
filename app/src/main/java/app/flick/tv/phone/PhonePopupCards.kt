// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dock
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Shop
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import de.faserf.hamqtt.PhoneNotificationBadge

/**
 * Top card in the Android 17/18 split 2-card long-press popup:
 * App info, Pause app, Widgets, Remove/Pin, Bubble, and expandable More drawer.
 */
@Composable
internal fun PopupActionListCard(
    app: AppEntry,
    isExcludedSystem: Boolean,
    isVirtual: Boolean,
    isPinnedHome: Boolean,
    isPinnedDock: Boolean,
    isRunning: Boolean,
    showBubbleAction: Boolean,
    showDiagnostics: Boolean,
    versionLabel: String?,
    showMoreActions: Boolean,
    onToggleMore: () -> Unit,
    onAppInfo: () -> Unit,
    onPauseApp: () -> Unit,
    onWidgets: () -> Unit,
    onToggleHome: () -> Unit,
    onBubble: () -> Unit,
    onToggleDock: () -> Unit,
    onMoveToPage: (() -> Unit)?,
    onHideApp: () -> Unit,
    onLockApp: (() -> Unit)?,
    onUninstall: () -> Unit,
    onOpenStore: (() -> Unit)?,
    onForceStop: (() -> Unit)?,
) {
    val scheme = MaterialTheme.colorScheme
    ExpressivePopupCard {
        Column(modifier = Modifier.padding(vertical = 6.dp)) {
            if (!isExcludedSystem) {
                PopupActionRow(
                    icon = Icons.Rounded.Info,
                    label = stringResource(R.string.app_action_app_info),
                    onClick = onAppInfo,
                )
            }
            if (!isExcludedSystem && !isVirtual) {
                PopupActionRow(
                    icon = Icons.Rounded.HourglassEmpty,
                    label = "Pause app",
                    onClick = onPauseApp,
                )
            }
            PopupActionRow(
                icon = Icons.Rounded.Widgets,
                label = "Widgets",
                onClick = onWidgets,
            )
            PopupActionRow(
                icon = if (isPinnedHome) Icons.Rounded.Close else Icons.Rounded.PushPin,
                label = if (isPinnedHome) "Remove" else "Pin to Home",
                onClick = onToggleHome,
            )
            if (showBubbleAction && !isExcludedSystem && !isVirtual) {
                PopupActionRow(
                    icon = Icons.Rounded.ChatBubbleOutline,
                    label = "Bubble",
                    onClick = onBubble,
                )
            }
            PopupActionRow(
                icon = if (showMoreActions) Icons.Rounded.ExpandLess else Icons.Rounded.MoreHoriz,
                label = if (showMoreActions) "Less" else "More",
                onClick = onToggleMore,
            )
            AnimatedVisibility(
                visible = showMoreActions,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column {
                    HorizontalDivider(
                        color = scheme.outlineVariant.copy(alpha = 0.35f),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                    )
                    PopupActionRow(
                        icon = Icons.Rounded.Dock,
                        label = if (isPinnedDock) "Unpin from Dock" else "Pin to Dock",
                        onClick = onToggleDock,
                    )
                    if (isPinnedHome && onMoveToPage != null) {
                        PopupActionRow(
                            icon = Icons.Rounded.DriveFileMove,
                            label = stringResource(R.string.phone_pages_move_to_action),
                            onClick = onMoveToPage,
                        )
                    }
                    PopupActionRow(
                        icon = Icons.Rounded.VisibilityOff,
                        label = "Hide app",
                        onClick = onHideApp,
                    )
                    if (onLockApp != null) {
                        PopupActionRow(
                            icon = Icons.Rounded.Lock,
                            label = "Lock app",
                            onClick = onLockApp,
                        )
                    }
                    if (!isExcludedSystem && onOpenStore != null) {
                        PopupActionRow(
                            icon = Icons.Rounded.Shop,
                            label = stringResource(R.string.app_action_open_store),
                            onClick = onOpenStore,
                        )
                    }
                    if (!isExcludedSystem && isRunning && onForceStop != null) {
                        PopupActionRow(
                            icon = Icons.Rounded.StopCircle,
                            label = stringResource(R.string.app_action_force_stop),
                            tint = scheme.error,
                            onClick = onForceStop,
                        )
                    }
                    if (app.canUninstall || isVirtual) {
                        PopupActionRow(
                            icon = Icons.Rounded.DeleteOutline,
                            label = "Uninstall",
                            tint = scheme.error,
                            onClick = onUninstall,
                        )
                    }
                    if (showDiagnostics || !versionLabel.isNullOrBlank()) {
                        val diagText = buildString {
                            if (!versionLabel.isNullOrBlank()) append(versionLabel)
                            if (showDiagnostics) {
                                if (isNotEmpty()) append(" · ")
                                append(app.packageName)
                            }
                        }
                        Text(
                            text = diagText,
                            color = scheme.onSurfaceVariant.copy(alpha = 0.72f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Bottom card in the split 2-card popup listing native app shortcuts with circular `+` pin buttons.
 */
@Composable
internal fun PopupShortcutsCard(
    shortcuts: List<PhoneShortcutInfo>,
    onLaunchShortcut: (PhoneShortcutInfo) -> Unit,
    onPinShortcut: (PhoneShortcutInfo) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    ExpressivePopupCard {
        Column(modifier = Modifier.padding(vertical = 6.dp)) {
            shortcuts.forEachIndexed { idx, sc ->
                val scBmp = remember(sc.id) {
                    sc.icon?.let { runCatching { it.toBitmap(64, 64).asImageBitmap() }.getOrNull() }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { onLaunchShortcut(sc) }
                        .padding(start = 14.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (scBmp != null) {
                        Image(
                            bitmap = scBmp,
                            contentDescription = null,
                            modifier = Modifier.size(28.dp).clip(CircleShape),
                        )
                    } else {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(scheme.secondaryContainer),
                        ) {
                            Icon(
                                Icons.Rounded.Bolt,
                                contentDescription = null,
                                tint = scheme.onSecondaryContainer,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Text(
                        text = sc.shortLabel,
                        color = scheme.onSurface,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable { onPinShortcut(sc) },
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(scheme.primaryContainer),
                        ) {
                            Icon(
                                Icons.Rounded.Add,
                                contentDescription = "Pin shortcut",
                                tint = scheme.onPrimaryContainer,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                if (idx < shortcuts.lastIndex) {
                    HorizontalDivider(
                        color = scheme.outlineVariant.copy(alpha = 0.30f),
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun ExpressivePopupCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        shadowElevation = 10.dp,
        content = content,
    )
}

@Composable
private fun PopupActionRow(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            color = tint,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

internal fun openPauseOrWellbeing(
    context: Context,
    app: AppEntry,
    badge: PhoneNotificationBadge?,
) {
    PhoneSmartPopupSuggestions.muteAppNotifications(context, app, badge)
    val wellbeingIntent = Intent("com.google.android.apps.wellbeing.VIEW_APP_USAGE")
        .setPackage("com.google.android.apps.wellbeing")
        .putExtra(Intent.EXTRA_PACKAGE_NAME, app.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val launched = runCatching {
        context.startActivity(wellbeingIntent)
        true
    }.getOrDefault(false)
    if (!launched) {
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.fromParts("package", app.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(details) }
    }
    Toast.makeText(context, "Notifications muted for ${app.name}", Toast.LENGTH_SHORT).show()
}

internal fun openAppBubbleSettings(context: Context, packageName: String) {
    val primary = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Intent(Settings.ACTION_APP_NOTIFICATION_BUBBLE_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    } else {
        null
    }
    val launched = primary != null && runCatching {
        context.startActivity(primary)
        true
    }.getOrDefault(false)
    if (!launched) {
        val fallback = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(fallback) }
    }
}
