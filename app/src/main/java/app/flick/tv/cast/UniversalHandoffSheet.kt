// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.SpeakerGroup
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.HandoffDeviceCategory
import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.cast.handoff.UniversalHandoffFilter
import de.faserf.designsystem.motion.FaserfMotion
import kotlinx.coroutines.launch

/**
 * Capability-filtered 1-Tap Universal Handoff sheet shared by TV and Smartphone shells.
 * - Music Media Hub shows Google Cast speakers, speaker groups, TVs, FaserF peers, and HA speakers.
 * - Video / Cinema / SmartTube / YouTube / Live TV strictly show video-capable displays only.
 */
@Composable
fun UniversalHandoffSheetHost(
    coordinator: UniversalHandoffCoordinator,
    onResultMessage: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val request by coordinator.activeRequest.collectAsState()
    val allTargets by coordinator.allTargets.collectAsState()
    val scope = rememberCoroutineScope()

    AnimatedVisibility(
        visible = request != null,
        enter = fadeIn(FaserfMotion.fastTween()) + slideInVertically(FaserfMotion.containerMorph()) { it / 5 },
        exit = fadeOut(FaserfMotion.fastTween()) + slideOutVertically(FaserfMotion.predictiveBack()) { it / 5 },
        modifier = modifier,
    ) {
        val active = request ?: return@AnimatedVisibility
        val targets = remember(active.payload.kind, allTargets) {
            UniversalHandoffFilter.filterForContent(active.payload.kind, allTargets)
        }
        val subtitle = if (active.payload.kind.requiresVideo) {
            "Video-capable TVs & displays only"
        } else {
            "All speakers, groups, TVs & peers"
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x99020617))
                .clickable { coordinator.dismissPicker() },
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier
                    .padding(20.dp)
                    .widthIn(min = 300.dp, max = 520.dp)
                    .heightIn(max = 520.dp)
                    .clickable(enabled = false) {},
                shape = RoundedCornerShape(28.dp),
                color = Color(0xF0111827),
                border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                tonalElevation = 12.dp,
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Cast, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        }
                        Spacer(Modifier.size(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = active.titleOverride ?: "Hand off \"${active.payload.title}\"",
                                color = Color.White,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = subtitle,
                                color = Color(0xB8CBD5E1),
                                fontSize = 12.sp,
                            )
                        }
                        IconButton(onClick = { coordinator.dismissPicker() }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color(0xFFE2E8F0))
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    if (targets.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = if (active.payload.kind.requiresVideo) {
                                    "No video-capable TV or display discovered on your network yet."
                                } else {
                                    "No speakers, Google Cast devices, or FaserF peers online yet."
                                },
                                color = Color(0xB8CBD5E1),
                                fontSize = 13.5.sp,
                            )
                        }
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(targets, key = { it.id }) { target ->
                                HandoffTargetRow(
                                    target = target,
                                    onClick = {
                                        scope.launch {
                                            val outcome = coordinator.handoff(target, active.payload)
                                            onResultMessage(outcome.message)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HandoffTargetRow(
    target: HandoffTarget,
    onClick: () -> Unit,
) {
    val icon: ImageVector = when (target.category) {
        HandoffDeviceCategory.SPEAKER_GROUP -> Icons.Rounded.SpeakerGroup
        HandoffDeviceCategory.SPEAKER -> Icons.Rounded.Speaker
        HandoffDeviceCategory.DESKTOP -> Icons.Rounded.Computer
        HandoffDeviceCategory.PHONE_TABLET -> Icons.Rounded.Smartphone
        HandoffDeviceCategory.TV_DISPLAY -> Icons.Rounded.Tv
    }
    val badgeColor = when (target.protocol) {
        HandoffProtocol.FASERF_PEER -> Color(0xFF38BDF8)
        HandoffProtocol.GOOGLE_CAST -> Color(0xFF34D399)
        HandoffProtocol.HOME_ASSISTANT -> Color(0xFFFBBF24)
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = if (target.isActiveOutput) Color(0x2838BDF8) else Color(0x14FFFFFF),
        border = BorderStroke(
            width = 1.dp,
            color = if (target.isActiveOutput) Color(0x6638BDF8) else Color(0x22FFFFFF),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(badgeColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = badgeColor, modifier = Modifier.size(20.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = target.name,
                    color = Color.White,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(target.protocol.badgeLabel, target.modelName).joinToString(" · "),
                    color = Color(0xB3CBD5E1),
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (target.isActiveOutput) {
                Text(
                    text = "ACTIVE",
                    color = Color(0xFF7DD3FC),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x2838BDF8))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
}
