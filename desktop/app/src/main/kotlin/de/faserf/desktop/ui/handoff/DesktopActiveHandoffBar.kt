// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.handoff

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.state.DesktopUniversalHandoff
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.i18n.tr

/**
 * Live Remote Control bar, Virtual App sync banner, and Proximity handoff suggestion card.
 */
@Composable
fun DesktopActiveHandoffBar(
    handoff: DesktopUniversalHandoff,
    modifier: Modifier = Modifier,
) {
    val active by handoff.activeRemoteSession.collectAsState()
    val banner by handoff.virtualAppSyncBanner.collectAsState()
    val suggestion by handoff.proximitySuggestion.collectAsState()
    val autoRules by handoff.roomAutoSwitchRules.collectAsState()

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        banner?.let { b ->
            Surface(
                color = DesktopColors.SurfaceElevated,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "Synced ${b.title} (${b.route}) from ${b.sourceDevice}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = handoff::dismissVirtualAppBanner) { Text(tr("desk_ho_dismiss")) }
                }
            }
        }

        suggestion?.let { s ->
            val autoEnabled = autoRules[s.room] == true
            Surface(
                color = DesktopColors.SurfaceElevated,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tr("desk_ho_move_to", s.targetName, s.room), fontWeight = FontWeight.Medium)
                        Text(s.reason, style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
                    }
                    Text(tr("desk_ho_auto"), style = MaterialTheme.typography.labelSmall)
                    Switch(
                        checked = autoEnabled,
                        onCheckedChange = { handoff.toggleRoomAutoSwitch(s.room, s.targetId, it) },
                    )
                    Button(onClick = handoff::acceptProximitySuggestion) { Text(tr("desk_ho_switch")) }
                    IconButton(onClick = handoff::dismissProximitySuggestion) {
                        Icon(Icons.Default.Close, contentDescription = "Dismiss suggestion")
                    }
                }
            }
        }

        active?.let { session ->
            Surface(
                color = DesktopColors.SurfaceElevated,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1.2f)) {
                        Text(session.title, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(
                            "${session.targetName} · ${session.protocol.badgeLabel}",
                            style = MaterialTheme.typography.bodySmall,
                            color = DesktopColors.TextMuted,
                        )
                    }
                    IconButton(onClick = { handoff.sendRemoteControl("prev") }) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = "Previous")
                    }
                    IconButton(onClick = { handoff.sendRemoteControl(if (session.isPlaying) "pause" else "play") }) {
                        Icon(
                            if (session.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = "Play or pause",
                        )
                    }
                    IconButton(onClick = { handoff.sendRemoteControl("next") }) {
                        Icon(Icons.Default.SkipNext, contentDescription = "Next")
                    }
                    if (session.durationMs > 0L) {
                        Slider(
                            value = (session.positionMs.toFloat() / session.durationMs.toFloat()).coerceIn(0f, 1f),
                            onValueChange = { frac ->
                                handoff.sendRemoteControl("seek", (frac * session.durationMs).toLong())
                            },
                            modifier = Modifier.width(120.dp),
                        )
                    }
                    Slider(
                        value = (session.volumePercent / 100f).coerceIn(0f, 1f),
                        onValueChange = { handoff.sendRemoteControl("volume", (it * 100).toInt()) },
                        modifier = Modifier.width(84.dp),
                    )
                    OutlinedButton(onClick = { handoff.pullToHere(session.targetId) }) {
                        Icon(Icons.Default.Download, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(tr("desk_ho_pull"))
                    }
                    IconButton(onClick = handoff::disconnectRemote) {
                        Icon(Icons.Default.Close, contentDescription = "Disconnect remote")
                    }
                }
            }
        }
    }
}
