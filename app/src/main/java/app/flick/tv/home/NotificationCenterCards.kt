// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.runtime.Composable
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
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.ambient.FaserfAmbientSpotlightSurface
import de.faserf.designsystem.ambient.FaserfLiveProgressTrack
import de.faserf.notify.NotificationEnvelope

@Composable
internal fun UnifiedEnvelopeCard(
    envelope: NotificationEnvelope,
    onOpenCamera: (title: String, entityId: String) -> Unit,
    onOpenHa: () -> Unit,
    onSnooze: () -> Unit,
    onDismiss: () -> Unit,
) {
    val accent = runCatching { Color(android.graphics.Color.parseColor(envelope.resolvedAccentHex)) }
        .getOrDefault(M3ExpressiveTokens.AccentPrimary)
    val isUrgent = envelope.isUrgentOrCritical || envelope.cameraEntityId.isNotBlank()

    FaserfAmbientSpotlightSurface(
        accentColor = accent,
        isUrgent = isUrgent,
        progressFraction = envelope.liveCard?.progress?.let { (it / 100f).coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(
                    imageVector = if (envelope.cameraEntityId.isNotBlank()) Icons.Default.Videocam else Icons.Default.NotificationsActive,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(16.dp),
                )
                val badgeText = buildString {
                    append(envelope.badge.ifBlank { envelope.topic.uppercase() })
                    if (envelope.occurrenceCount > 1) append(" ×${envelope.occurrenceCount}")
                    envelope.liveCard?.etaText?.takeIf(String::isNotBlank)?.let { append(" · ").append(it) }
                }
                Text(badgeText, color = accent, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (envelope.title.isNotBlank()) {
                Text(envelope.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (envelope.message.isNotBlank()) {
                Text(envelope.message, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 11.5.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            if (envelope.liveCard?.progress != null) {
                FaserfLiveProgressTrack(
                    progress = (envelope.liveCard!!.progress!! / 100f).coerceIn(0f, 1f),
                    accentColor = accent,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (envelope.cameraEntityId.isNotBlank()) {
                    DrawerActionChip("Live Camera", onClick = { onOpenCamera(envelope.title, envelope.cameraEntityId) })
                } else {
                    DrawerActionChip("Open HA", onOpenHa)
                }
                if (envelope.allowSnooze) {
                    DrawerActionChip("2h Snooze", onSnooze)
                }
                DrawerActionChip("Dismiss", onDismiss)
            }
        }
    }
}

@Composable
internal fun DrawerActionChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(34.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x33FFFFFF),
            contentColor = Color.White,
            focusedContainerColor = M3ExpressiveTokens.AccentPrimary,
            focusedContentColor = M3ExpressiveTokens.SurfaceBase,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(0.5.dp, Color(0x33FFFFFF)), shape = RoundedCornerShape(10.dp)),
        ),
    ) {
        Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
internal fun DrawerFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (selected) M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.28f) else Color(0x28FFFFFF)
    val border = if (selected) M3ExpressiveTokens.AccentPrimary else Color(0x2EFFFFFF)
    Surface(
        onClick = onClick,
        modifier = Modifier.height(28.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = bg,
            contentColor = Color.White,
            focusedContainerColor = M3ExpressiveTokens.AccentPrimary,
            focusedContentColor = M3ExpressiveTokens.SurfaceBase,
        ),
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(bg)
                .border(0.8.dp, border, RoundedCornerShape(999.dp))
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}
