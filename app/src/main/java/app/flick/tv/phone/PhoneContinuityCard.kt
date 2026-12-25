// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import de.faserf.hamqtt.CrossDeviceSynergyBus
import de.faserf.hamqtt.EveningHandoffCandidate
import de.faserf.hamqtt.PeerDeviceState
import de.faserf.hamqtt.SynergyRules
import de.faserf.common.M3ExpressiveTokens

private sealed interface ContinuityState {
    data object None : ContinuityState
    data class TvKeyboard(val peer: PeerDeviceState) : ContinuityState
    data class EveningHandoff(val candidate: EveningHandoffCandidate) : ContinuityState
    data class RemoteMedia(val peer: PeerDeviceState) : ContinuityState
}

/**
 * Zero-clutter contextual continuity strip rendered inside At-a-Glance ONLY when relevant:
 * 1) Active text input focused on a paired TV -> inline live keyboard sender.
 * 2) Evening Wohnzimmer->Schlafzimmer handoff candidate (15-min TTL).
 * 3) Active remote TV media controls + 1-tap handoff.
 */
@Composable
fun PhoneContinuityCard(modifier: Modifier = Modifier) {
    val peers by CrossDeviceSynergyBus.remotePeers.collectAsState()
    val handoff by CrossDeviceSynergyBus.eveningHandoff.collectAsState()
    val now = System.currentTimeMillis()

    val state: ContinuityState = remember(peers, handoff, now / 10_000L) {
        val focusedTv = peers.values.firstOrNull { it.role == "tv" && it.inputFocused }
        val activeHandoff = handoff?.takeIf { SynergyRules.isHandoffValid(it, now) }
        val playingTv = peers.values.firstOrNull {
            it.role == "tv" && (it.mediaState == "playing" || it.mediaState == "paused") && it.mediaTitle.isNotBlank()
        }
        when {
            focusedTv != null -> ContinuityState.TvKeyboard(focusedTv)
            activeHandoff != null -> ContinuityState.EveningHandoff(activeHandoff)
            playingTv != null -> ContinuityState.RemoteMedia(playingTv)
            else -> ContinuityState.None
        }
    }

    AnimatedContent(
        targetState = state,
        transitionSpec = {
            (fadeIn() + slideInVertically { -it / 3 }) togetherWith (fadeOut() + slideOutVertically { -it / 3 })
        },
        label = "phoneContinuityMorph",
        modifier = modifier,
    ) { cur ->
        when (cur) {
            ContinuityState.None -> Unit
            is ContinuityState.TvKeyboard -> TvKeyboardBanner(cur.peer)
            is ContinuityState.EveningHandoff -> EveningHandoffBanner(cur.candidate)
            is ContinuityState.RemoteMedia -> RemoteTvMediaBanner(cur.peer)
        }
    }
}

@Composable
private fun TvKeyboardBanner(peer: PeerDeviceState) {
    var draft by remember(peer.deviceId) { mutableStateOf("") }
    fun send() {
        val trimmed = draft.trim()
        if (trimmed.isNotEmpty() && CrossDeviceSynergyBus.sendTextToPeerTv(peer.deviceId, trimmed)) {
            draft = ""
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Color(0xB30F172A))
            .border(1.dp, Color(0x6638BDF8), RoundedCornerShape(28.dp))
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Keyboard,
            contentDescription = null,
            tint = M3ExpressiveTokens.AccentPrimary,
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(Color(0x2E38BDF8))
                .padding(5.dp),
        )
        BasicTextField(
            value = draft,
            onValueChange = { draft = it },
            singleLine = true,
            cursorBrush = SolidColor(M3ExpressiveTokens.AccentPrimary),
            textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
            decorationBox = { inner ->
                if (draft.isEmpty()) {
                    Text(
                        text = peer.inputHint.ifBlank { "Type on ${peer.deviceName}" },
                        color = Color(0x99E2E8F0),
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                inner()
            },
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { send() }, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Rounded.Send, contentDescription = "Send", tint = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun EveningHandoffBanner(candidate: EveningHandoffCandidate) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Color(0xA6111827))
            .border(1.dp, Color(0x55A78BFA), RoundedCornerShape(28.dp))
            .clickable {
                val bridge = de.faserf.common.handoff.UniversalHandoffBridgeHost.instance
                if (bridge != null) {
                    bridge.requestHandoff(
                        de.faserf.cast.handoff.UniversalHandoffPayload(
                            kind = de.faserf.cast.handoff.HandoffContentKind.CINEMA_VIDEO,
                            title = candidate.title,
                            itemId = candidate.packageName,
                            positionMs = candidate.positionMs,
                        ),
                    )
                } else {
                    CrossDeviceSynergyBus.handoffMediaToPeer("", candidate.title, candidate.packageName, candidate.positionMs)
                }
                CrossDeviceSynergyBus.clearEveningHandoff()
            }
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Tv,
            contentDescription = null,
            tint = Color(0xFFA78BFA),
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(Color(0x2EA78BFA))
                .padding(5.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.phone_continuity_evening_handoff),
                color = Color.White,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = candidate.title,
                color = Color(0xB3E2E8F0),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = { CrossDeviceSynergyBus.clearEveningHandoff() }, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = Color(0x99FFFFFF), modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun RemoteTvMediaBanner(peer: PeerDeviceState) {
    val playing = peer.mediaState == "playing"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Color(0x99111827))
            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(28.dp))
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Cast,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                .padding(5.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = peer.mediaTitle,
                color = Color.White,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = peer.deviceName,
                color = Color(0xB3E2E8F0),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(
            onClick = { CrossDeviceSynergyBus.sendMediaCommandToPeer(peer.deviceId, "play_pause") },
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = "Play/Pause TV",
                tint = Color.White,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
