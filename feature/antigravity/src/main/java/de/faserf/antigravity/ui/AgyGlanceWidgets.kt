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
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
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
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Subtle alert pill rendered ONLY when agents are running, waiting for approval, or degraded.
 * Renders nothing (`Unit`) when the fleet is idle and healthy.
 */
@Composable
fun AgyHomeAlertPill(
    snapshot: AgySnapshot,
    pendingAlert: AgyAlertEvent?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!snapshot.hasAnyActivityOrIssue && pendingAlert == null) return

    val attention = pendingAlert != null || snapshot.attentionCount > 0
    val accent = if (attention) FaserfDarkColors.Warn else Color(0xFF56B6C2)
    val label = when {
        pendingAlert != null -> stringResource(R.string.agy_pill_approval_needed, pendingAlert.nodeName)
        snapshot.attentionCount > 0 -> stringResource(R.string.agy_pill_alerts, snapshot.attentionCount)
        else -> stringResource(R.string.agy_pill_running, snapshot.runningCount)
    }

    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = Color(0xCC0E1422),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.72f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = if (attention) Icons.Default.Warning else Icons.Default.Bolt,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(14.dp),
            )
            Text(label, color = Color(0xFFEEF2F9), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/**
 * Compact live status card placed on Pixel's `-1` Minus-One Dashboard when `antigravity` is enabled.
 */
@Composable
fun AgyMinusOneCard(
    snapshot: AgySnapshot,
    pendingAlert: AgyAlertEvent?,
    onOpenAgents: () -> Unit,
    modifier: Modifier = Modifier,
    haConfigured: Boolean = false,
) {
    val onlineCount = snapshot.instances.count { it.online || it.sleepingIdle }
    val statusText = when {
        pendingAlert != null -> stringResource(R.string.agy_card_waiting_approval, pendingAlert.nodeName)
        snapshot.runningCount > 0 -> stringResource(
            R.string.agy_card_running_ready,
            snapshot.runningCount,
            onlineCount,
            snapshot.instances.size,
        )
        snapshot.instances.isEmpty() && haConfigured -> stringResource(R.string.agy_card_ha_connected_tap)
        snapshot.instances.isEmpty() -> stringResource(R.string.agy_card_connect_fleet)
        else -> stringResource(R.string.agy_card_nodes_idle, onlineCount, snapshot.instances.size)
    }
    val accent = if (pendingAlert != null) FaserfDarkColors.Warn else Color(0xFF56B6C2)
    Surface(
        onClick = onOpenAgents,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = Color(0xC20F172A),
        border = BorderStroke(1.dp, Color(0x386D8DFF)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (pendingAlert != null) Icons.Default.Warning else Icons.Default.Bolt,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = stringResource(R.string.agy_card_title),
                    color = Color(0xFFEEF2F9),
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = statusText,
                    color = M3ExpressiveTokens.OnSurfaceSubtle,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0x2E6D8DFF))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.agy_card_open),
                    color = Color(0xFF93B4FF),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}
