// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.NearMe
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Compact live Remote Control bar, Virtual App sync banner, and Proximity suggestion card
 * with per-room auto-switch toggle. Shared across Phone and Android TV shells.
 */
@Composable
fun ActiveHandoffRemoteBar(
    coordinator: UniversalHandoffCoordinator,
    onOpenVirtualApp: (VirtualAppSyncBanner) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val session by coordinator.activeRemoteSession.collectAsState()
    val banner by coordinator.virtualAppSyncBanner.collectAsState()
    val proximity by coordinator.proximitySuggestion.collectAsState()

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AnimatedVisibility(visible = banner != null) {
            banner?.let { b ->
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color(0xE01E293B),
                    border = BorderStroke(1.dp, Color(0x5538BDF8)),
                    modifier = Modifier.fillMaxWidth().clickable {
                        onOpenVirtualApp(b)
                        coordinator.dismissVirtualAppBanner()
                    },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.OpenInNew, contentDescription = null, tint = FaserfDarkColors.Info, modifier = Modifier.size(18.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Continue ${b.title}", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("From ${b.sourceDeviceName.ifBlank { "paired device" }}", color = Color(0xB3CBD5E1), fontSize = 10.5.sp)
                        }
                        IconButton(onClick = { coordinator.dismissVirtualAppBanner() }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = M3ExpressiveTokens.OnSurfaceMuted, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        AnimatedVisibility(visible = proximity != null) {
            proximity?.let { p ->
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color(0xE00F172A),
                    border = BorderStroke(1.dp, Color(0x5534D399)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.NearMe, contentDescription = null, tint = FaserfDarkColors.Ok, modifier = Modifier.size(18.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Move to ${p.targetName}?", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                            Text("${p.room} · ${p.reason}", color = Color(0xB3CBD5E1), fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Switch(
                            checked = p.autoSwitchEnabled,
                            onCheckedChange = { coordinator.setRoomAutoSwitch(p.room, it) },
                        )
                        IconButton(onClick = { coordinator.dismissProximitySuggestion() }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = M3ExpressiveTokens.OnSurfaceMuted, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        AnimatedVisibility(visible = session != null) {
            session?.let { s ->
                var vol by remember(s.targetId) { mutableFloatStateOf(s.volume) }
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xEB0F172A),
                    border = BorderStroke(1.dp, Color(0x5538BDF8)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.CastConnected, contentDescription = null, tint = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.size(18.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(s.title, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${s.targetName} · ${s.protocol.badgeLabel}", color = Color(0xB3CBD5E1), fontSize = 10.5.sp, maxLines = 1)
                            }
                            IconButton(onClick = { coordinator.requestPull(s.targetId) }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Rounded.Download, contentDescription = "Pull here", tint = FaserfDarkColors.Info, modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { coordinator.sendRemoteControl("disconnect") }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Rounded.Close, contentDescription = "Disconnect", tint = M3ExpressiveTokens.OnSurfaceMuted, modifier = Modifier.size(18.dp))
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            IconButton(onClick = { coordinator.sendRemoteControl("prev") }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(19.dp))
                            }
                            IconButton(
                                onClick = { coordinator.sendRemoteControl("seek", (s.positionMs - 15_000L).coerceAtLeast(0L)) },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(Icons.Rounded.VolumeDown, contentDescription = "Back 15s", tint = M3ExpressiveTokens.OnSurfaceMuted, modifier = Modifier.size(17.dp))
                            }
                            IconButton(
                                onClick = { coordinator.sendRemoteControl("toggle_play") },
                                modifier = Modifier.size(34.dp).background(Color(0x3338BDF8), RoundedCornerShape(999.dp)),
                            ) {
                                Icon(if (s.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "Play/Pause", tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                            IconButton(onClick = { coordinator.sendRemoteControl("next") }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(19.dp))
                            }
                            Icon(Icons.Rounded.VolumeUp, contentDescription = null, tint = M3ExpressiveTokens.OnSurfaceSubtle, modifier = Modifier.size(15.dp))
                            Slider(
                                value = vol,
                                onValueChange = { vol = it },
                                onValueChangeFinished = { coordinator.sendRemoteControl("volume", vol) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}
