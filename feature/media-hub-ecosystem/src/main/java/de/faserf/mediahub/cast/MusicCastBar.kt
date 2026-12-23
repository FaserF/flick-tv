package de.faserf.mediahub.cast

import de.faserf.mediahub.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cast.model.CastPlaybackState
import de.faserf.cast.transport.CastSessionState

/**
 * Compact shared Cast transport bar displaying active centralized `cast-core` session state.
 */
@Composable
fun MusicCastBar(
    bridge: MusicCastBridge,
    onOpenPicker: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val session by bridge.sessionState.collectAsState()
    val snap by bridge.snapshot.collectAsState()

    val (label, accent, connected) = when (val s = session) {
        is CastSessionState.Connected -> Triple(s.receiverName, Color(0xFF38BDF8), true)
        is CastSessionState.PairingRequired -> Triple("Pair ${s.receiverName} · Code ${s.verificationCode}", Color(0xFFFBBF24), false)
        is CastSessionState.Connecting -> Triple("Connecting…", Color(0xFF94A3B8), false)
        is CastSessionState.Handshaking -> Triple("Handshaking…", Color(0xFF94A3B8), false)
        is CastSessionState.Refused -> Triple("Refused: ${s.reason}", Color(0xFFEF4444), false)
        is CastSessionState.Error -> Triple("Cast error: ${s.message}", Color(0xFFEF4444), false)
        CastSessionState.Disconnected -> return
    }

    val isPlaying = snap?.state == CastPlaybackState.PLAYING
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xE60B1221))
            .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (connected) Icons.Default.CastConnected else Icons.Default.Cast,
            contentDescription = "Cast",
            tint = accent,
            modifier = Modifier.size(18.dp).clickable(onClick = onOpenPicker),
        )
        Column(Modifier.weight(1f).clickable(onClick = onOpenPicker)) {
            Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val detail = snap?.title?.takeIf { it.isNotBlank() } ?: if (connected) "Ready to cast queue" else "Tap to manage Cast"
            Text(detail, color = Color(0xFF94A3B8), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (connected) {
            Icon(Icons.Default.SkipPrevious, "Previous", tint = Color.White, modifier = Modifier.size(20.dp).clickable { bridge.previous() })
            Icon(
                if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                "Play or pause",
                tint = accent,
                modifier = Modifier.size(22.dp).clickable { if (isPlaying) bridge.pause() else bridge.play() },
            )
            Icon(Icons.Default.SkipNext, "Next", tint = Color.White, modifier = Modifier.size(20.dp).clickable { bridge.next() })
            Icon(Icons.Default.Stop, "Stop", tint = Color(0xFFCBD5E1), modifier = Modifier.size(18.dp).clickable { bridge.stop() })
        }
        Icon(Icons.Default.Close, "Disconnect", tint = Color(0xFF94A3B8), modifier = Modifier.size(18.dp).clickable { bridge.disconnect() })
    }
}

/**
 * Shared device picker modal supporting discovered LAN/Tailscale peers and manual host entry.
 */
@Composable
fun MusicCastPickerDialog(
    bridge: MusicCastBridge,
    onSelectPeer: (CastServiceAnnouncement) -> Unit,
    onDismiss: () -> Unit,
) {
    val peers by bridge.peers.collectAsState()
    val session by bridge.sessionState.collectAsState()
    var manualHost by remember { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xF5141822))
            .border(1.dp, Color(0x44FFFFFF), RoundedCornerShape(20.dp))
            .padding(18.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.media_cast_music_queue), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Icon(Icons.Default.Close, "Close", tint = Color.White, modifier = Modifier.size(20.dp).clickable(onClick = onDismiss))
            }
            if (session is CastSessionState.PairingRequired) {
                val pair = session as CastSessionState.PairingRequired
                Text(
                    "Confirm 6-digit code ${pair.verificationCode} on ${pair.receiverName}",
                    color = Color(0xFFFBBF24),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF0F172A))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    BasicTextField(
                        value = manualHost,
                        onValueChange = { manualHost = it },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                        cursorBrush = SolidColor(Color(0xFF38BDF8)),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text(
                    "Connect",
                    color = Color(0xFF020617),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF38BDF8))
                        .clickable {
                            val peer = bridge.registerManualPeer(manualHost)
                            if (peer != null) {
                                onSelectPeer(peer)
                                onDismiss()
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            if (peers.isEmpty()) {
                Text(stringResource(R.string.media_no_cast_receivers), color = Color(0xFF94A3B8), fontSize = 12.sp)
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(peers, key = { it.id }) { peer ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF1E293B))
                                .clickable {
                                    onSelectPeer(peer)
                                    onDismiss()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(peer.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("${peer.host}:${peer.port}", color = Color(0xFF94A3B8), fontSize = 11.sp)
                            }
                            Icon(Icons.Default.Cast, "Cast to ${peer.name}", tint = Color(0xFF38BDF8), modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}
