// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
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
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SmartFeedCard
import de.faserf.notify.NotificationEnvelope
import java.util.Locale

internal fun formatRelativeTimestamp(timestampMs: Long, nowMs: Long, german: Boolean = false): String {
    if (timestampMs <= 0L) return ""
    val diffMs = (nowMs - timestampMs).coerceAtLeast(0L)
    val mins = diffMs / 60_000L
    val hours = mins / 60L
    val days = hours / 24L
    return when {
        mins < 1L -> if (german) "Gerade eben" else "Just now"
        mins < 60L -> if (german) "vor ${mins}m" else "${mins}m ago"
        hours < 24L -> if (german) "vor ${hours}h" else "${hours}h ago"
        days < 7L -> if (german) "vor ${days}d" else "${days}d ago"
        else -> if (german) "vor >1W" else ">1w ago"
    }
}

private fun envelopeCategoryIcon(envelope: NotificationEnvelope): ImageVector = when {
    envelope.cameraEntityId.isNotBlank() -> Icons.Rounded.Videocam
    envelope.isUrgentOrCritical -> Icons.Rounded.WarningAmber
    envelope.liveCard != null -> Icons.Rounded.Timer
    envelope.topic.equals("calendar", true) -> Icons.Rounded.CalendarMonth
    envelope.isMessagingTopic -> Icons.Rounded.ChatBubbleOutline
    envelope.topic.equals("smarthome", true) -> Icons.Rounded.Home
    else -> Icons.Rounded.NotificationsActive
}

@Composable
internal fun UnifiedEnvelopeCard(
    envelope: NotificationEnvelope,
    nowMs: Long,
    german: Boolean,
    onOpenCamera: (title: String, entityId: String) -> Unit,
    onOpenHa: () -> Unit,
    onSnooze: () -> Unit,
    onDismiss: () -> Unit,
) {
    val accent = remember(envelope.resolvedAccentHex) {
        runCatching { Color(android.graphics.Color.parseColor(envelope.resolvedAccentHex)) }
            .getOrDefault(M3ExpressiveTokens.AccentPrimary)
    }
    val isUrgent = envelope.isUrgentOrCritical || envelope.cameraEntityId.isNotBlank()
    val timestampLabel = remember(envelope.timestampMs, nowMs, german) {
        formatRelativeTimestamp(envelope.timestampMs, nowMs, german)
    }
    val badgeText = buildString {
        append(envelope.badge.ifBlank { envelope.topic.ifBlank { "NOTICE" } }.uppercase(Locale.ROOT))
        envelope.liveCard?.etaText?.takeIf(String::isNotBlank)?.let { append(" · ").append(it) }
    }

    ExpressiveNoticeShell(
        accent = accent,
        isUrgent = isUrgent,
        icon = envelopeCategoryIcon(envelope),
        badge = badgeText,
        repeatCount = envelope.occurrenceCount,
        timestampLabel = timestampLabel,
        title = envelope.title,
        body = envelope.message,
        progress = envelope.liveCard?.progress?.let { (it / 100f).coerceIn(0f, 1f) },
    ) {
        if (envelope.cameraEntityId.isNotBlank()) {
            DrawerActionChip(
                label = if (german) "Kamera" else "Live Camera",
                icon = Icons.Rounded.Videocam,
                accent = accent,
                primary = true,
                onClick = { onOpenCamera(envelope.title, envelope.cameraEntityId) },
            )
        } else {
            DrawerActionChip(
                label = if (german) "Öffnen" else "Open",
                icon = Icons.Rounded.OpenInNew,
                accent = accent,
                primary = isUrgent,
                onClick = onOpenHa,
            )
        }
        if (envelope.allowSnooze) {
            DrawerActionChip(
                label = if (german) "2h Pause" else "Snooze 2h",
                icon = Icons.Rounded.Schedule,
                onClick = onSnooze,
            )
        }
        DrawerActionChip(
            label = if (german) "Fertig" else "Dismiss",
            icon = Icons.Rounded.Close,
            onClick = onDismiss,
        )
    }
}

@Composable
internal fun SmartFeedNoticeCard(
    card: SmartFeedCard,
    isCalendar: Boolean,
    german: Boolean,
    onOpen: () -> Unit,
    onSnooze: (() -> Unit)? = null,
) {
    val accent = if (isCalendar) M3Theme.colorScheme.tertiary else M3Theme.colorScheme.error
    val icon = if (isCalendar) Icons.Rounded.CalendarMonth else Icons.Rounded.WarningAmber
    ExpressiveNoticeShell(
        accent = accent,
        isUrgent = !isCalendar,
        icon = icon,
        badge = card.badge.ifBlank { if (isCalendar) "CALENDAR" else "HOME ALERT" }.uppercase(Locale.ROOT),
        repeatCount = 1,
        timestampLabel = if (isCalendar) (if (german) "Anstehend" else "Upcoming") else (if (german) "Aktiv" else "Active"),
        title = card.title,
        body = card.subtitle,
        progress = null,
    ) {
        DrawerActionChip(
            label = if (isCalendar) (if (german) "Öffnen" else "Open") else "Open HA",
            icon = Icons.Rounded.OpenInNew,
            accent = accent,
            primary = !isCalendar,
            onClick = onOpen,
        )
        if (onSnooze != null) {
            DrawerActionChip(
                label = if (german) "2h Pause" else "Snooze 2h",
                icon = Icons.Rounded.Schedule,
                onClick = onSnooze,
            )
        }
    }
}

@Composable
private fun ExpressiveNoticeShell(
    accent: Color,
    isUrgent: Boolean,
    icon: ImageVector,
    badge: String,
    repeatCount: Int,
    timestampLabel: String,
    title: String,
    body: String,
    progress: Float?,
    actions: @Composable () -> Unit,
) {
    var hasFocusWithin by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (hasFocusWithin) 1.015f else 1.0f,
        animationSpec = tween(150),
        label = "noticeCardScale",
    )
    val shape = RoundedCornerShape(20.dp)
    val fillBrush = Brush.verticalGradient(
        colors = if (isUrgent) {
            listOf(M3Theme.colorScheme.error.copy(alpha = 0.32f), M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.22f))
        } else {
            listOf(M3Theme.colorScheme.surfaceContainerHighest.copy(alpha = 0.32f), M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.14f))
        },
    )
    val borderColor = when {
        hasFocusWithin -> M3Theme.colorScheme.onSurface.copy(alpha = 0.88f)
        isUrgent -> accent.copy(alpha = 0.56f)
        else -> M3Theme.colorScheme.outlineVariant
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(fillBrush)
            .border(if (hasFocusWithin) 1.6.dp else 1.dp, borderColor, shape)
            .onFocusChanged { hasFocusWithin = it.hasFocus }
            .padding(horizontal = 15.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.22f))
                    .border(1.dp, accent.copy(alpha = 0.42f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        badge,
                        color = accent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (repeatCount > 1) {
                        Text(
                            "×$repeatCount",
                            color = Color.White,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.36f))
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                    if (isUrgent) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(accent),
                        )
                    }
                }
                if (timestampLabel.isNotBlank()) {
                    Text(
                        timestampLabel,
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
        if (title.isNotBlank()) {
            Text(
                title,
                color = Color.White,
                fontSize = 15.5.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (body.isNotBlank()) {
            Text(
                body,
                color = M3Theme.colorScheme.onSurface.copy(alpha = 0.84f),
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (progress != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(accent),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            actions()
        }
    }
}

@Composable
internal fun DrawerActionChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accent: Color = M3ExpressiveTokens.AccentPrimary,
    primary: Boolean = false,
) {
    val shape = RoundedCornerShape(999.dp)
    Surface(
        onClick = onClick,
        modifier = modifier.height(34.dp),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (primary) accent.copy(alpha = 0.28f) else M3Theme.colorScheme.onSurface.copy(alpha = 0.11f),
            contentColor = M3Theme.colorScheme.onSurface,
            focusedContainerColor = M3Theme.colorScheme.inverseSurface,
            focusedContentColor = M3Theme.colorScheme.inverseOnSurface,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                BorderStroke(1.dp, if (primary) accent.copy(alpha = 0.62f) else Color.White.copy(alpha = 0.16f)),
                shape = shape,
            ),
            focusedBorder = Border(BorderStroke(1.5.dp, Color.White), shape = shape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp))
            }
            Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
internal fun DrawerFilterChip(
    label: String,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(999.dp)
    val bg = if (selected) M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.08f)
    val border = if (selected) M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.14f)
    Surface(
        onClick = onClick,
        modifier = modifier.height(34.dp),
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = bg,
            contentColor = M3Theme.colorScheme.onSurface,
            focusedContainerColor = M3Theme.colorScheme.inverseSurface,
            focusedContentColor = M3Theme.colorScheme.inverseOnSurface,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, border), shape = shape),
            focusedBorder = Border(BorderStroke(1.5.dp, Color.White), shape = shape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(label, fontSize = 11.5.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
            if (count > 0) {
                Text(
                    count.toString(),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (selected) M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.38f) else Color.White.copy(alpha = 0.14f))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
    }
}

@Composable
internal fun DrawerSectionHeader(label: String, count: Int, accent: Color) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            label.uppercase(Locale.ROOT),
            color = accent.copy(alpha = 0.92f),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.9.sp,
        )
        Text(
            count.toString(),
            color = Color.White.copy(alpha = 0.78f),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.12f))
                .padding(horizontal = 6.dp, vertical = 1.dp),
        )
        Spacer(Modifier.weight(1f))
        Box(
            modifier = Modifier
                .width(48.dp)
                .height(1.dp)
                .background(accent.copy(alpha = 0.25f)),
        )
    }
}

@Composable
internal fun DrawerIconCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.size(38.dp),
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = M3Theme.colorScheme.onSurface.copy(alpha = 0.12f),
            contentColor = M3Theme.colorScheme.onSurface,
            focusedContainerColor = M3Theme.colorScheme.inverseSurface,
            focusedContentColor = M3Theme.colorScheme.inverseOnSurface,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)), shape = CircleShape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.07f),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(18.dp))
        }
    }
}
