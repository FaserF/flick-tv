// SPDX-License-Identifier: MIT
package app.flick.tv.notifications

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.phone.LauncherShapeTokens
import de.faserf.hamqtt.digest.NotificationDigestCoordinator

/**
 * Compact At-a-Glance pill summarizing active silenced/grouped notification digests (e.g. Snapchat).
 * Renders nothing when the 24h encrypted buffer is empty.
 */
@Composable
fun AiDigestSummaryPill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val coordinator = remember(context) { NotificationDigestCoordinator.get(context) }
    val clusters by coordinator.clusters.collectAsState()
    val config by coordinator.config.collectAsState()
    if (!config.masterEnabled || clusters.isEmpty()) return

    val top = remember(clusters) {
        clusters.firstOrNull { it.clusterKey == "snapchat:direct" } ?: clusters.first()
    }
    val total = remember(clusters) { clusters.sumOf { it.itemCount } }
    val label = if (clusters.size == 1) {
        "${top.headline}: ${top.summaryText}"
    } else {
        "${top.headline} · +${total - top.itemCount} weitere"
    }

    Row(
        modifier = modifier
            .padding(horizontal = 4.dp)
            .clip(LauncherShapeTokens.Pill)
            .background(Color(0x880B1221))
            .border(1.dp, Color(0x5538BDF8), LauncherShapeTokens.Pill)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.AutoAwesome,
            contentDescription = null,
            tint = Color(0xFF7DD3FC),
            modifier = Modifier.size(13.dp),
        )
        Text(
            text = label,
            color = Color(0xFFE0F2FE),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
