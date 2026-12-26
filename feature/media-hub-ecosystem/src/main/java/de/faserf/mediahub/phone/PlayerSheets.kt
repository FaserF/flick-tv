package de.faserf.mediahub.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.mediacore.engine.TransitionStyle
import de.faserf.mediahub.R
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.createTogetherRoom
import de.faserf.mediahub.controller.joinTogetherRoom
import de.faserf.mediahub.controller.leaveTogetherRoom
import de.faserf.mediahub.controller.refreshTogetherRooms
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

@Composable
private fun BottomGlassModal(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.60f))
            .clickable(onClick = onClose),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(FaserfDarkColors.Surface2)
                .clickable(enabled = false) {}
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Icon(Icons.Default.Close, "Close", tint = Color.White, modifier = Modifier.clickable(onClick = onClose))
            }
            content()
        }
    }
}

@Composable
fun AudioLabSheet(controller: FaserfPlaybackController, onClose: () -> Unit) {
    val ui by controller.uiState.collectAsState()
    BottomGlassModal("Audio Lab • Dual-Deck DSP", onClose) {
        Text(stringResource(R.string.media_transition_style_full), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(TransitionStyle.entries) { style ->
                val selected = ui.transitionStyle == style
                Text(
                    style.name,
                    color = if (selected) M3ExpressiveTokens.SurfaceBase else Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (selected) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.SurfaceContainerHigh)
                        .clickable { controller.setTransitionStyle(style) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
        Text(stringResource(R.string.media_eq_preset), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(FaserfPlaybackController.EQ_PRESETS, key = { it.name }) { preset ->
                val selected = ui.eqPreset.name.equals(preset.name, ignoreCase = true)
                Text(
                    preset.name,
                    color = if (selected) M3ExpressiveTokens.SurfaceBase else Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (selected) M3ExpressiveTokens.AccentSecondary else M3ExpressiveTokens.SurfaceContainerHigh)
                        .clickable { controller.setEqPreset(preset) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
        Text("Speed: ${"%.2f".format(ui.playbackSpeed)}x  •  Sleep: ${ui.sleepTimerMinutes}m", color = M3ExpressiveTokens.OnSurfaceMuted.copy(alpha = 0.80f), fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0.85f, 1.0f, 1.15f, 1.25f).forEach { sp ->
                Text(
                    "${sp}x",
                    color = if (ui.playbackSpeed == sp) M3ExpressiveTokens.SurfaceBase else Color.White,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (ui.playbackSpeed == sp) Color.White else M3ExpressiveTokens.SurfaceContainerHigh)
                        .clickable { controller.setSpeedAndPitch(sp, ui.playbackPitch) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0, 15, 30, 60).forEach { mins ->
                Text(
                    if (mins == 0) "Off" else "${mins}m",
                    color = if (ui.sleepTimerMinutes == mins) M3ExpressiveTokens.SurfaceBase else Color.White,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (ui.sleepTimerMinutes == mins) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.SurfaceContainerHigh)
                        .clickable { controller.setSleepTimerMinutes(mins) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
        Text(
            if (ui.skipSilence) "Silence Trimmer: ON" else "Silence Trimmer: OFF",
            color = if (ui.skipSilence) M3ExpressiveTokens.AccentSecondary else M3ExpressiveTokens.OnSurfaceSubtle,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(M3ExpressiveTokens.SurfaceContainerHigh)
                .clickable { controller.setSkipSilence(!ui.skipSilence) }
                .padding(horizontal = 14.dp, vertical = 8.dp),
        )
        AudioLabExtendedControls(controller = controller)
    }
}

@Composable
fun PhoneQueueSheet(controller: FaserfPlaybackController, onClose: () -> Unit) {
    val ui by controller.uiState.collectAsState()
    BottomGlassModal("Up Next Queue (${ui.queue.size})", onClose) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            itemsIndexed(ui.queue, key = { idx, t -> "${idx}_${t.id}" }) { idx, track ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (track.id == ui.track?.id) M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.20f) else M3ExpressiveTokens.SurfaceContainerHigh)
                        .clickable { controller.playTrack(track, ui.queue) }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(track.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artist, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (idx > 0) {
                        Icon(Icons.Default.ArrowUpward, "Move up", tint = Color.White, modifier = Modifier.clickable { controller.reorderQueue(idx, idx - 1) })
                    }
                    if (idx < ui.queue.lastIndex) {
                        Icon(Icons.Default.ArrowDownward, "Move down", tint = Color.White, modifier = Modifier.clickable { controller.reorderQueue(idx, idx + 1) })
                    }
                    Icon(Icons.Default.DeleteOutline, "Remove", tint = M3ExpressiveTokens.AccentDanger, modifier = Modifier.clickable { controller.removeFromQueue(idx) })
                }
            }
        }
    }
}

@Composable
fun TogetherRoomSheet(controller: FaserfPlaybackController, onClose: () -> Unit) {
    val ui by controller.uiState.collectAsState()
    var roomName by remember { mutableStateOf("") }
    var joinCode by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { controller.refreshTogetherRooms() }

    BottomGlassModal("Together Room • Live WS Sync", onClose) {
        if (ui.togetherRoomCode.isNotBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(M3ExpressiveTokens.AccentPositive.copy(alpha = 0.20f))
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Room ${ui.togetherRoomCode} (${if (ui.togetherConnected) "Live" else "Connecting…"})",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (ui.togetherLastReaction.isNotBlank()) {
                        Text("Latest reaction: ${ui.togetherLastReaction}", color = M3ExpressiveTokens.AccentPositive, fontSize = 11.sp)
                    }
                }
                Text(
                    "Leave",
                    color = M3ExpressiveTokens.AccentDanger,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { controller.leaveTogetherRoom() }.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(M3ExpressiveTokens.SurfaceContainer).padding(horizontal = 12.dp, vertical = 9.dp),
            ) {
                if (roomName.isEmpty()) Text(stringResource(R.string.media_new_room_name), color = FaserfDarkColors.TextSubtle, fontSize = 13.sp)
                BasicTextField(
                    value = roomName,
                    onValueChange = { roomName = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                    cursorBrush = SolidColor(M3ExpressiveTokens.AccentPrimary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Text(
                "Create",
                color = M3ExpressiveTokens.SurfaceBase,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(M3ExpressiveTokens.AccentPrimary)
                    .clickable { controller.createTogetherRoom(roomName); roomName = "" }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(M3ExpressiveTokens.SurfaceContainer).padding(horizontal = 12.dp, vertical = 9.dp),
            ) {
                if (joinCode.isEmpty()) Text(stringResource(R.string.media_enter_room_code), color = FaserfDarkColors.TextSubtle, fontSize = 13.sp)
                BasicTextField(
                    value = joinCode,
                    onValueChange = { joinCode = it.uppercase() },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                    cursorBrush = SolidColor(M3ExpressiveTokens.AccentSecondary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Text(
                "Join",
                color = M3ExpressiveTokens.SurfaceBase,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(M3ExpressiveTokens.AccentSecondary)
                    .clickable { if (joinCode.isNotBlank()) { controller.joinTogetherRoom(joinCode); joinCode = "" } }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            )
        }

        if (ui.togetherRooms.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(ui.togetherRooms, key = { it.id }) { room ->
                    Text(
                        "${room.name} (${room.members})",
                        color = Color.White,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(M3ExpressiveTokens.SurfaceContainerHigh)
                            .clickable { controller.joinTogetherRoom(room.id) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }
        Text("Pending offline outbox mutations: ${controller.outbox.size()}", color = FaserfDarkColors.Info, fontSize = 11.sp)
    }
}
