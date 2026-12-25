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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.pixelai.AiExecutionTier
import de.faserf.pixelai.AiSummaryRequest
import de.faserf.pixelai.DefaultAiCoreDetector
import de.faserf.pixelai.HttpOmniRouteFallback
import de.faserf.pixelai.InferenceBudget
import de.faserf.pixelai.LocalAiEngine
import de.faserf.pixelai.PixelAiCoreRuntime
import de.faserf.pixelai.TensorG5HardwareProfile

/**
 * Upgraded At-a-Glance / SmartSpace bar using Tensor G5 thermal-aware [PixelAiCoreRuntime]
 * and local-first AI (NPU Manager -> AICore/Nano -> heuristic) with opt-in OmniRoute fallback.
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
    val hardwareProfile = remember(context) {
        runCatching { TensorG5HardwareProfile.probe(context) }.getOrNull()
    }
    val runtime = remember(context) { PixelAiCoreRuntime(context) }
    val thermalAllowsLocal = hardwareProfile?.budget != InferenceBudget.CLOUD_OR_HEURISTIC_ONLY
    val engine = remember(preferLocal, thermalAllowsLocal, omniRouteEnabled, omniRouteUrl, omniRouteKey) {
        LocalAiEngine(
            nanoAdapter = DefaultAiCoreDetector(context),
            omniRouteAdapter = if (omniRouteUrl.isNotBlank() && omniRouteKey.isNotBlank()) {
                HttpOmniRouteFallback({ omniRouteUrl }, { omniRouteKey })
            } else {
                null
            },
            preferLocal = { preferLocal && thermalAllowsLocal },
            omniRouteFallbackEnabled = { omniRouteEnabled },
        )
    }
    var summary by remember { mutableStateOf(contextLines.firstOrNull().orEmpty()) }
    var tier by remember {
        mutableStateOf(
            runCatching { runtime.probeCapabilities().activeTier }.getOrDefault(AiExecutionTier.ON_DEVICE_HEURISTIC),
        )
    }

    LaunchedEffect(headline, contextLines) {
        if (contextLines.isNotEmpty()) {
            val res = engine.summarize(AiSummaryRequest(headline, contextLines))
            summary = res.text
            tier = res.tier
        }
    }

    val tierColor = when (tier) {
        AiExecutionTier.OMNIROUTE_FALLBACK -> MaterialTheme.colorScheme.tertiary
        AiExecutionTier.ON_DEVICE_NPU_MANAGER, AiExecutionTier.ON_DEVICE_AICORE_NANO -> MaterialTheme.colorScheme.primary
        AiExecutionTier.ON_DEVICE_HEURISTIC -> MaterialTheme.colorScheme.secondary
    }
    val tierLabel = when (tier) {
        AiExecutionTier.OMNIROUTE_FALLBACK -> stringResource(R.string.pai_tier_fallback)
        AiExecutionTier.ON_DEVICE_NPU_MANAGER -> "NPU"
        AiExecutionTier.ON_DEVICE_AICORE_NANO -> "AICore"
        AiExecutionTier.ON_DEVICE_HEURISTIC -> stringResource(R.string.pai_tier_local)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.86f))
            .let { if (onClick != null) it.clickable { onClick() } else it }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = headline,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = tierLabel,
                style = MaterialTheme.typography.labelSmall,
                color = tierColor,
            )
        }
        if (summary.isNotBlank()) {
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}
