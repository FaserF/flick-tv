// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FlickApplication
import de.faserf.hamqtt.digest.NotificationDigestCoordinator
import de.faserf.hermesjarvis.HermesInsight

/**
 * AI & Fleet Command Hub card inside Discover+:
 * - Optional Antigravity agents card
 * - Hermes / OmniRoute time-of-day briefing
 * - AI Notification Digest summary row
 * - Quick-Ask prompt pill
 */
@Composable
internal fun DiscoverAiFleetHubCard(
    briefings: List<HermesInsight>,
    german: Boolean,
    agentsCard: (@Composable () -> Unit)?,
    onOpenHermes: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val eco = remember(ctx) { (ctx.applicationContext as? FlickApplication)?.ecosystem }
    val digestCoord = remember(ctx) { NotificationDigestCoordinator.get(ctx) }
    val clusters by digestCoord.clusters.collectAsStateWithLifecycle()
    val digestCfg by digestCoord.config.collectAsStateWithLifecycle()
    val topDigest = if (digestCfg.masterEnabled) clusters.firstOrNull { it.clusterKey == "snapchat:direct" } ?: clusters.firstOrNull() else null

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (agentsCard != null) agentsCard()

        if (topDigest != null) {
            Surface(
                onClick = { eco?.openOverlay(EcosystemOverlay.AiNotificationHub()) },
                shape = RoundedCornerShape(20.dp),
                color = cs.surfaceContainerHigh.copy(alpha = 0.9f),
                border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.28f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Rounded.NotificationsActive, null, tint = cs.primary, modifier = Modifier.size(18.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(topDigest.headline, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(topDigest.summaryText, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            }
        }

        val lead = briefings.firstOrNull()
        Surface(
            onClick = onOpenHermes,
            shape = RoundedCornerShape(24.dp),
            color = cs.surfaceContainerHigh.copy(alpha = 0.9f),
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.25f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.AutoAwesome, null, tint = cs.primary, modifier = Modifier.size(16.dp))
                    Text(
                        text = lead?.badge?.ifBlank { if (german) "KI-BRIEFING" else "AI BRIEFING" } ?: if (german) "KI & ASSISTENT" else "AI ASSISTANT",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = cs.primary,
                    )
                }
                Text(
                    text = lead?.title ?: if (german) "Hermes fragen oder Smart Home steuern" else "Ask Hermes or run a quick action",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!lead?.body.isNullOrBlank()) {
                    Text(lead!!.body, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = cs.primaryContainer.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (german) "Tippen, um KI-Prompt zu starten…" else "Tap to start an AI prompt…",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }
            }
        }
    }
}
