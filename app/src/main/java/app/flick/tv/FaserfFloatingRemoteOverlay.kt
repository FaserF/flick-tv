// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.theme.LocalFaserfEcosystemLook

/**
 * Hoisted translucent floating quick-remote overlay accessible from mini-players and any active
 * overlay without unmounting playback state.
 */
@Composable
internal fun FaserfFloatingRemoteOverlay(
    visible: Boolean,
    isTv: Boolean,
    onDismiss: () -> Unit,
    onOpenFullTvRemote: () -> Unit,
    onOpenPcRemote: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalFaserfEcosystemLook.current
    val cs = MaterialTheme.colorScheme
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier.fillMaxSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(cs.scrim.copy(alpha = 0.42f))
                .clickable(onClick = onDismiss),
            contentAlignment = if (isTv) Alignment.CenterEnd else Alignment.BottomCenter,
        ) {
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = cs.surfaceContainerHigh.copy(alpha = look.defaultTintAlpha.coerceIn(0.84f, 1.0f)),
                border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier
                    .padding(20.dp)
                    .widthIn(min = 264.dp, max = 320.dp)
                    .clickable(enabled = false, onClick = {}),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Quick Remote",
                            color = cs.onSurface,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close quick remote", tint = cs.onSurfaceVariant)
                        }
                    }

                    // Compact D-Pad cluster
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        RemoteKeyCircle(Icons.Rounded.KeyboardArrowUp, "Up", isTv) {
                            TvRemoteSessionCoordinator.sendRemoteKey("DPAD_UP")
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            RemoteKeyCircle(Icons.Rounded.KeyboardArrowLeft, "Left", isTv) {
                                TvRemoteSessionCoordinator.sendRemoteKey("DPAD_LEFT")
                            }
                            Surface(
                                shape = CircleShape,
                                color = cs.primary,
                                modifier = Modifier
                                    .size(50.dp)
                                    .clip(CircleShape)
                                    .let { if (isTv) it.faserfFocus(CircleShape, accent = cs.onPrimary) else it }
                                    .clickable { TvRemoteSessionCoordinator.sendRemoteKey("DPAD_CENTER") },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("OK", color = cs.onPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            RemoteKeyCircle(Icons.Rounded.KeyboardArrowRight, "Right", isTv) {
                                TvRemoteSessionCoordinator.sendRemoteKey("DPAD_RIGHT")
                            }
                        }
                        RemoteKeyCircle(Icons.Rounded.KeyboardArrowDown, "Down", isTv) {
                            TvRemoteSessionCoordinator.sendRemoteKey("DPAD_DOWN")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        RemoteKeyCircle(Icons.AutoMirrored.Rounded.ArrowBack, "Back", isTv) {
                            TvRemoteSessionCoordinator.sendRemoteKey("BACK")
                        }
                        RemoteKeyCircle(Icons.Rounded.Home, "Home", isTv) {
                            TvRemoteSessionCoordinator.sendRemoteKey("HOME")
                        }
                        RemoteKeyCircle(Icons.Rounded.PlayArrow, "Play or pause", isTv) {
                            TvRemoteSessionCoordinator.sendMediaCommand("play_pause")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        RemoteKeyCircle(Icons.AutoMirrored.Rounded.VolumeDown, "Volume down", isTv) {
                            TvRemoteSessionCoordinator.sendRemoteKey("VOLUME_DOWN")
                        }
                        RemoteKeyCircle(Icons.AutoMirrored.Rounded.VolumeOff, "Mute", isTv) {
                            TvRemoteSessionCoordinator.sendRemoteKey("VOLUME_MUTE")
                        }
                        RemoteKeyCircle(Icons.AutoMirrored.Rounded.VolumeUp, "Volume up", isTv) {
                            TvRemoteSessionCoordinator.sendRemoteKey("VOLUME_UP")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextButton(
                            onClick = { onDismiss(); onOpenFullTvRemote() },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Tv, null, modifier = Modifier.size(16.dp))
                            Text("TV", modifier = Modifier.padding(start = 6.dp), fontSize = 12.sp)
                        }
                        TextButton(
                            onClick = { onDismiss(); onOpenPcRemote() },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Computer, null, modifier = Modifier.size(16.dp))
                            Text("PC", modifier = Modifier.padding(start = 6.dp), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteKeyCircle(
    icon: ImageVector,
    description: String,
    isTv: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape,
        color = cs.surfaceContainerHighest,
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .let { if (isTv) it.faserfFocus(CircleShape, accent = cs.primary) else it }
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = description, tint = cs.onSurface, modifier = Modifier.size(20.dp))
        }
    }
}
