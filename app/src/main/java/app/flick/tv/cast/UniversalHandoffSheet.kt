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
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.SpeakerGroup
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.HandoffDeviceCategory
import de.faserf.cast.handoff.HandoffDeviceGroup
import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.cast.handoff.HandoffTargetRoute
import de.faserf.cast.handoff.UniversalHandoffFilter
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.designsystem.motion.FaserfMotion
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import app.flick.tv.R
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Capability-filtered, deduplicated Universal Handoff sheet shared by TV (D-Pad focusable)
 * and Phone (rounded bottom/overlay sheet), hosting protocol overrides, multi-room audio,
 * Pull-to-Here, Screen Mirror, Together Mode, FaserF Drop/Clipboard, Pairing PIN, and WAN approval.
 */
@Composable
fun UniversalHandoffSheetHost(
    coordinator: UniversalHandoffCoordinator,
    onResultMessage: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val request by coordinator.activeRequest.collectAsState()
    val allTargets by coordinator.allTargets.collectAsState()
    val liveActivities by coordinator.liveActivities.collectAsState()
    val pairingPrompt by coordinator.pairingPrompt.collectAsState()
    val wanApproval by coordinator.pendingWanApproval.collectAsState()
    val nfcWriterTarget by coordinator.nfcWriterTarget.collectAsState()
    val scope = rememberCoroutineScope()
    val multiRoomChecked = remember { mutableStateMapOf<String, Boolean>() }

    AnimatedVisibility(
        visible = request != null,
        enter = fadeIn(FaserfMotion.fastTween()) + slideInVertically(FaserfMotion.containerMorph()) { it / 5 },
        exit = fadeOut(FaserfMotion.fastTween()) + slideOutVertically(FaserfMotion.predictiveBack()) { it / 5 },
        modifier = modifier,
    ) {
        val active = request ?: return@AnimatedVisibility
        val groups = remember(active.payload.kind, allTargets) {
            UniversalHandoffFilter.deduplicateAndRank(active.payload.kind, allTargets)
        }
        val isAudioMultiRoom = active.payload.kind == HandoffContentKind.MUSIC_AUDIO
        val selectedMultiRoom = multiRoomChecked.filterValues { it }.keys.toList()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x99020617))
                .clickable { coordinator.dismissPicker() },
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier
                    .padding(16.dp)
                    .widthIn(min = 310.dp, max = 560.dp)
                    .heightIn(max = 620.dp)
                    .clickable(enabled = false) {},
                shape = RoundedCornerShape(28.dp),
                color = Color(0xF2111827),
                border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                tonalElevation = 12.dp,
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)),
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
                                text = if (active.payload.kind.requiresVideo) "Video-capable receivers (deduplicated)" else "All audio, TV & peer targets",
                                color = Color(0xB8CBD5E1),
                                fontSize = 11.5.sp,
                            )
                        }
                        IconButton(onClick = { coordinator.dismissPicker() }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close", tint = FaserfDarkColors.Text)
                        }
                    }

                    // Quick actions bar: Screen Mirror, Together Mode, Drop/Clipboard
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        QuickActionPill(Icons.Rounded.ScreenShare, "Mirror") {
                            coordinator.openPicker(
                                UniversalHandoffPayload(HandoffContentKind.SCREEN_MIRROR, "Screen Mirror"),
                                titleOverride = "Mirror screen to",
                            )
                        }
                        QuickActionPill(Icons.Rounded.Groups, "Together") {
                            coordinator.startTogetherRoom(
                                mediaKind = active.payload.kind.name.lowercase(),
                                itemId = active.payload.itemId ?: active.payload.videoId ?: "current",
                                title = active.payload.title,
                                positionMs = active.payload.positionMs,
                            )
                            onResultMessage("Started Together room")
                        }
                        QuickActionPill(Icons.Rounded.ContentPaste, "Drop") {
                            coordinator.clipboardService.pushText(active.payload.webUrl ?: active.payload.streamUrl.ifBlank { active.payload.title }, "drop")
                            onResultMessage("Sent to FaserF Drop / Clipboard")
                        }
                    }

                    // Pull-to-Here section when another device has a live activity
                    val pullable = liveActivities.filter { it.canPull }
                    if (pullable.isNotEmpty()) {
                        Surface(shape = RoundedCornerShape(16.dp), color = Color(0x1E38BDF8), border = BorderStroke(1.dp, Color(0x4438BDF8))) {
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    coordinator.requestPull(pullable.first().deviceId)
                                    coordinator.dismissPicker()
                                    onResultMessage("Pulling from ${pullable.first().deviceName}")
                                }.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = null, tint = FaserfDarkColors.Info, modifier = Modifier.size(18.dp))
                                Text("Pull \"${pullable.first().title}\" from ${pullable.first().deviceName}", color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text("PULL", color = FaserfDarkColors.Info, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    if (groups.isEmpty()) {
                        Text(
                            text = if (active.payload.kind.requiresVideo) "No video-capable TV or display discovered yet." else "No speakers, displays, or FaserF peers online yet.",
                            color = Color(0xB8CBD5E1),
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 20.dp),
                        )
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f, fill = false)) {
                            items(groups, key = { it.groupId }) { group ->
                                HandoffGroupRow(
                                    group = group,
                                    showMultiRoom = isAudioMultiRoom,
                                    checked = multiRoomChecked[group.primaryRoute.targetId] == true,
                                    onCheckedChange = { multiRoomChecked[group.primaryRoute.targetId] = it },
                                    onSelectRoute = { route ->
                                        val target = route.rawTarget ?: HandoffTarget(
                                            id = route.targetId, name = group.name, protocol = route.protocol,
                                            category = group.category, host = route.host, port = route.port,
                                            supportsAudio = route.supportsAudio, supportsVideo = route.supportsVideo,
                                            haEntityId = route.haEntityId, modelName = group.modelName,
                                            isPaired = route.isPaired, isActiveOutput = route.isActiveOutput,
                                            roomName = group.roomName, isOnline = route.isOnline,
                                        )
                                        scope.launch {
                                            val out = coordinator.handoff(target, active.payload)
                                            onResultMessage(out.message)
                                        }
                                    },
                                )
                            }
                        }
                    }

                    if (isAudioMultiRoom && selectedMultiRoom.size > 1) {
                        Button(
                            onClick = {
                                val first = groups.firstOrNull { it.primaryRoute.targetId == selectedMultiRoom.first() }
                                val route = first?.primaryRoute
                                if (first != null && route != null) {
                                    val target = route.rawTarget ?: return@Button
                                    val multiPayload = active.payload.copy(multiRoomTargetIds = selectedMultiRoom)
                                    scope.launch {
                                        val out = coordinator.handoff(target, multiPayload)
                                        onResultMessage(out.message)
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Play on ${selectedMultiRoom.size} rooms")
                        }
                    }
                }
            }
        }
    }

    // Companion modals (Pairing PIN, WAN Approval, NFC Tag Writer)
    pairingPrompt?.let { prompt ->
        Box(Modifier.fillMaxSize().background(Color(0x99020617)), contentAlignment = Alignment.Center) {
            AirPlayMatterPairingDialog(prompt, coordinator::submitPairingPin, coordinator::dismissPairingPrompt)
        }
    }
    wanApproval?.let { approval ->
        Box(Modifier.fillMaxSize().background(Color(0x99020617)), contentAlignment = Alignment.Center) {
            WanApprovalDialog(
                approval = approval,
                onApprove = { coordinator.answerWanApproval(approval.handoffId, true) },
                onReject = { coordinator.answerWanApproval(approval.handoffId, false) },
            )
        }
    }
    nfcWriterTarget?.let { target ->
        Box(Modifier.fillMaxSize().background(Color(0x99020617)), contentAlignment = Alignment.Center) {
            NfcTagWriterDialog(target, coordinator::dismissNfcTagWriter)
        }
    }
}

@Composable
private fun QuickActionPill(icon: ImageVector, label: String, onClick: () -> Unit) {
    var isFocused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (isFocused) Color(0x3838BDF8) else Color(0x1CFFFFFF),
        border = BorderStroke(
            width = if (isFocused) 2.dp else 1.dp,
            color = if (isFocused) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.GlassHairline,
        ),
        modifier = Modifier.onFocusChanged { isFocused = it.isFocused },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(icon, contentDescription = null, tint = FaserfDarkColors.Text, modifier = Modifier.size(14.dp))
            Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun HandoffGroupRow(
    group: HandoffDeviceGroup,
    showMultiRoom: Boolean,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onSelectRoute: (HandoffTargetRoute) -> Unit,
) {
    var expanded by remember(group.groupId) { mutableStateOf(false) }
    var isFocused by remember(group.groupId) { mutableStateOf(false) }
    val icon: ImageVector = when (group.category) {
        HandoffDeviceCategory.SPEAKER_GROUP -> Icons.Rounded.SpeakerGroup
        HandoffDeviceCategory.SPEAKER -> Icons.Rounded.Speaker
        HandoffDeviceCategory.DESKTOP -> Icons.Rounded.Computer
        HandoffDeviceCategory.PHONE_TABLET -> Icons.Rounded.Smartphone
        HandoffDeviceCategory.TV_DISPLAY -> Icons.Rounded.Tv
    }
    val badgeColor = protocolColor(group.primaryRoute.protocol)
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = when {
            isFocused -> Color(0x3838BDF8)
            group.isActiveOutput -> Color(0x2838BDF8)
            else -> Color(0x14FFFFFF)
        },
        border = BorderStroke(
            width = if (isFocused) 2.dp else 1.dp,
            color = when {
                isFocused -> M3ExpressiveTokens.AccentPrimary
                group.isActiveOutput -> Color(0x6638BDF8)
                else -> Color(0x22FFFFFF)
            },
        ),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { isFocused = it.isFocused }
                    .clickable { onSelectRoute(group.primaryRoute) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (showMultiRoom) {
                    Checkbox(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.size(24.dp))
                }
                Box(
                    modifier = Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(badgeColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = badgeColor, modifier = Modifier.size(20.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(group.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val subtitle = listOfNotNull(group.roomName, group.primaryRoute.protocol.badgeLabel, group.modelName).joinToString(" · ")
                    Text(subtitle, color = Color(0xB3CBD5E1), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (group.isActiveOutput) {
                    Text(
                        "ACTIVE",
                        color = FaserfDarkColors.Info,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0x2838BDF8)).padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
                if (group.routes.size > 1) {
                    IconButton(onClick = { expanded = !expanded }, modifier = Modifier.size(28.dp)) {
                        Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = "Protocol override", tint = M3ExpressiveTokens.OnSurfaceMuted)
                    }
                }
            }
            AnimatedVisibility(visible = expanded && group.routes.size > 1) {
                Column(modifier = Modifier.padding(start = 52.dp, end = 12.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.handoff_protocol_override), color = Color(0x99CBD5E1), fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    group.routes.forEach { route ->
                        var routeFocused by remember(route.targetId) { mutableStateOf(false) }
                        Surface(
                            onClick = { onSelectRoute(route) },
                            shape = RoundedCornerShape(10.dp),
                            color = if (routeFocused) Color(0x3838BDF8) else Color(0x16FFFFFF),
                            border = if (routeFocused) BorderStroke(1.5.dp, M3ExpressiveTokens.AccentPrimary) else null,
                            modifier = Modifier.onFocusChanged { routeFocused = it.isFocused },
                        ) {
                            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(route.protocol.badgeLabel, color = protocolColor(route.protocol), fontSize = 11.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                                if (route.host != null) Text(route.host.orEmpty(), color = Color(0x88CBD5E1), fontSize = 10.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun protocolColor(protocol: HandoffProtocol): Color = when (protocol) {
    HandoffProtocol.FASERF_PEER -> M3ExpressiveTokens.AccentPrimary
    HandoffProtocol.SERVER_RELAY -> Color(0xFFA78BFA)
    HandoffProtocol.GOOGLE_CAST -> FaserfDarkColors.Ok
    HandoffProtocol.MATTER_CASTING -> M3ExpressiveTokens.AccentSecondary
    HandoffProtocol.AIRPLAY_2 -> Color(0xFFF472B6)
    HandoffProtocol.DLNA_UPNP -> Color(0xFFFB923C)
    HandoffProtocol.HOME_ASSISTANT -> FaserfDarkColors.Warn
}
