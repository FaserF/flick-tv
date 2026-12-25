// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.agy.model.AgyAlertEvent
import de.faserf.agy.model.AgySnapshot
import de.faserf.antigravity.R

/**
 * Subtle alert pill rendered ONLY when agents are running, waiting for approval, or degraded.
 */
@Composable
fun AgyHomeAlertPill(
    snapshot: AgySnapshot,
    pendingAlert: AgyAlertEvent?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!snapshot.hasAnyActivityOrIssue && pendingAlert == null) return

    val cs = MaterialTheme.colorScheme
    val attention = pendingAlert != null || snapshot.attentionCount > 0
    val accent = if (attention) cs.error else Color(0xFF8B5CF6)
    val label = when {
        pendingAlert != null -> stringResource(R.string.agy_pill_approval_needed, pendingAlert.nodeName)
        snapshot.attentionCount > 0 -> stringResource(R.string.agy_pill_alerts, snapshot.attentionCount)
        else -> stringResource(R.string.agy_pill_running, snapshot.runningCount)
    }

    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(999.dp),
        color = cs.surfaceContainerHigh.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = if (attention) Icons.Rounded.Warning else Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(14.dp),
            )
            Text(label, color = cs.onSurface, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/**
 * Compact M3 Expressive status card for Pixel's Minus-One Dashboard linking to Antigravity.
 */
@Composable
fun AgyMinusOneCard(
    snapshot: AgySnapshot,
    pendingAlert: AgyAlertEvent?,
    onOpenAgents: () -> Unit,
    modifier: Modifier = Modifier,
    haConfigured: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val onlineCount = snapshot.instances.count { it.online || it.sleepingIdle }
    val statusText = when {
        pendingAlert != null -> stringResource(R.string.agy_card_waiting_approval, pendingAlert.nodeName)
        snapshot.runningCount > 0 -> stringResource(R.string.agy_card_running_ready, snapshot.runningCount, onlineCount, snapshot.instances.size)
        snapshot.instances.isEmpty() && haConfigured -> stringResource(R.string.agy_card_ha_connected_tap)
        snapshot.instances.isEmpty() -> stringResource(R.string.agy_card_connect_fleet)
        else -> stringResource(R.string.agy_card_nodes_idle, onlineCount, snapshot.instances.size)
    }
    val accent = if (pendingAlert != null) cs.error else Color(0xFF8B5CF6)

    Surface(
        onClick = onOpenAgents,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = cs.surfaceContainerHigh.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.25f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(40.dp).clip(CircleShape).background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (pendingAlert != null) Icons.Rounded.Warning else Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.agy_card_title),
                    color = cs.onSurface,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = statusText,
                    color = cs.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(shape = RoundedCornerShape(999.dp), color = accent.copy(alpha = 0.18f)) {
                Text(
                    text = stringResource(R.string.agy_card_open),
                    color = cs.onSurface,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}
