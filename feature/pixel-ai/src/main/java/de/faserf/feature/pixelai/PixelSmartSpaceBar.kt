// SPDX-License-Identifier: MIT
package de.faserf.feature.pixelai

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.pixelai.AiExecutionTier
import de.faserf.pixelai.AiSummaryRequest
import de.faserf.pixelai.DefaultAiCoreDetector
import de.faserf.pixelai.HttpOmniRouteFallback
import de.faserf.pixelai.LocalAiEngine

/**
 * Upgraded At-a-Glance / SmartSpace bar using local-first AI (AICore/Nano -> heuristic)
 * with opt-in OmniRoute fallback only when local AI is unavailable.
 */
@Composable
fun PixelSmartSpaceBar(
    headline: String,
    contextLines: List<String>,
    badges: List<String> = emptyList(),
    preferLocal: Boolean = true,
    omniRouteEnabled: Boolean = false,
    omniRouteUrl: String = "",
    omniRouteKey: String = "",
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val engine = remember(preferLocal, omniRouteEnabled, omniRouteUrl, omniRouteKey) {
        LocalAiEngine(
            nanoAdapter = DefaultAiCoreDetector(context),
            omniRouteAdapter = if (omniRouteUrl.isNotBlank() && omniRouteKey.isNotBlank()) {
                HttpOmniRouteFallback({ omniRouteUrl }, { omniRouteKey })
            } else {
                null
            },
            preferLocal = { preferLocal },
            omniRouteFallbackEnabled = { omniRouteEnabled },
        )
    }
    var summary by remember { mutableStateOf(contextLines.firstOrNull().orEmpty()) }
    var tier by remember { mutableStateOf(AiExecutionTier.ON_DEVICE_HEURISTIC) }

    LaunchedEffect(headline, contextLines) {
        if (contextLines.isNotEmpty()) {
            val res = engine.summarize(AiSummaryRequest(headline, contextLines))
            summary = res.text
            tier = res.tier
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xCC0F172A))
            .let { if (onClick != null) it.clickable { onClick() } else it }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = headline,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(
                    if (tier == AiExecutionTier.OMNIROUTE_FALLBACK) R.string.pai_tier_fallback else R.string.pai_tier_local,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = if (tier == AiExecutionTier.OMNIROUTE_FALLBACK) Color(0xFFFBBF24) else Color(0xFF34D399),
            )
        }
        if (summary.isNotBlank()) {
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFCBD5E1),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (badges.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                badges.take(4).forEach { badge ->
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF38BDF8),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF1E293B))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}
