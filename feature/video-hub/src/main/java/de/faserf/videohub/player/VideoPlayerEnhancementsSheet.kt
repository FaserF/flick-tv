// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.videobridge.cast.LoungePairingCode
import de.faserf.videobridge.cast.LoungeQueueCommand
import de.faserf.videobridge.cast.YouTubeLoungeClient
import de.faserf.videobridge.enhancements.SponsorBlockCategory
import de.faserf.videobridge.enhancements.SponsorBlockChannelWhitelist
import de.faserf.videobridge.enhancements.SponsorBlockSegmentSubmission
import de.faserf.videobridge.enhancements.SponsorBlockVoteType
import de.faserf.videobridge.enhancements.SponsorBlockWriteClient
import de.faserf.videoengine.SponsorSegment
import de.faserf.videohub.R
import de.faserf.videohub.VideoHubDesign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * In-player enhancements drawer: Sleep timer (incl. End of video), Loop / A-B repeat,
 * SponsorBlock voting/submission + channel whitelist, and YouTube Lounge TV pairing-code cast.
 */
@Composable
internal fun VideoPlayerEnhancementsSheet(
    videoId: String,
    channelId: String,
    channelName: String,
    positionMs: Long,
    durationMs: Long,
    segments: List<SponsorSegment>,
    loopEnabled: Boolean,
    abStartMs: Long?,
    abEndMs: Long?,
    sleepRemainingMin: Int?,
    sleepAtEndOfVideo: Boolean,
    whitelist: SponsorBlockChannelWhitelist,
    onToggleLoop: (Boolean) -> Unit,
    onSetAbStart: (Long?) -> Unit,
    onSetAbEnd: (Long?) -> Unit,
    onStartSleepTimer: (Int?) -> Unit,
    onToggleSleepAtEnd: (Boolean) -> Unit,
    onWhitelistChanged: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sbWriteClient = remember { SponsorBlockWriteClient() }
    val loungeClient = remember { YouTubeLoungeClient() }
    val localUserId = remember(context) { getOrCreateSponsorUserId(context) }
    var loungeCode by remember { mutableStateOf("") }
    var submitStartSec by remember { mutableStateOf("%.1f".format(positionMs / 1000.0)) }
    var submitEndSec by remember {
        val defEnd = ((positionMs + 15_000L) / 1000.0).coerceAtMost((durationMs / 1000.0).coerceAtLeast(15.0))
        mutableStateOf("%.1f".format(defEnd))
    }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    val isWhitelisted = whitelist.isWhitelisted(channelId, channelName)

    Column(
        modifier = modifier
            .width(340.dp)
            .fillMaxHeight()
            .background(VideoHubDesign.SurfaceElevated.copy(alpha = 0.96f))
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.video_loop_mode), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.video_close), tint = Color.White) }
        }

        // Loop & A-B Repeat
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.video_loop_video), color = Color.White, fontSize = 13.sp)
            Switch(checked = loopEnabled, onCheckedChange = onToggleLoop)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { onSetAbStart(positionMs) }, modifier = Modifier.weight(1f)) {
                Text(abStartMs?.let { "A: ${VideoHubDesign.formatDuration(it)}" } ?: stringResource(R.string.video_ab_set_a), fontSize = 11.sp)
            }
            OutlinedButton(onClick = { onSetAbEnd(positionMs) }, modifier = Modifier.weight(1f)) {
                Text(abEndMs?.let { "B: ${VideoHubDesign.formatDuration(it)}" } ?: stringResource(R.string.video_ab_set_b), fontSize = 11.sp)
            }
            if (abStartMs != null || abEndMs != null) {
                OutlinedButton(onClick = { onSetAbStart(null); onSetAbEnd(null) }) { Text(stringResource(R.string.video_ab_clear), fontSize = 11.sp) }
            }
        }

        HorizontalDivider(color = VideoHubDesign.CardBorder)
        val sleepSuffix = when {
            sleepAtEndOfVideo -> " (${stringResource(R.string.video_sleep_end_of_video)})"
            sleepRemainingMin != null -> " (${sleepRemainingMin}m)"
            else -> ""
        }
        Text("${stringResource(R.string.video_sleep_timer)}$sleepSuffix", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(null to stringResource(R.string.video_off), 15 to "15m", 30 to "30m", 60 to "60m").forEach { (mins, label) ->
                FilterChip(
                    selected = !sleepAtEndOfVideo && sleepRemainingMin == mins,
                    onClick = { onToggleSleepAtEnd(false); onStartSleepTimer(mins) },
                    label = { Text(label, fontSize = 11.sp) },
                )
            }
            FilterChip(
                selected = sleepAtEndOfVideo,
                onClick = { onStartSleepTimer(null); onToggleSleepAtEnd(!sleepAtEndOfVideo) },
                label = { Text(stringResource(R.string.video_sleep_end_of_video), fontSize = 11.sp) },
            )
        }

        HorizontalDivider(color = VideoHubDesign.CardBorder)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("${stringResource(R.string.video_sb_whitelist_channel)}: $channelName", color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Switch(
                checked = isWhitelisted,
                onCheckedChange = { allow ->
                    if (allow) whitelist.addChannel(channelId, channelName) else whitelist.removeChannel(channelId, channelName)
                    onWhitelistChanged()
                    statusMsg = if (allow) "Whitelisted $channelName" else "Removed $channelName"
                },
            )
        }

        val nearest = segments.minByOrNull { kotlin.math.abs(it.startSec - (positionMs / 1000.0)) }
        if (nearest != null) {
            Text("Vote segment: ${nearest.category.slug}", color = VideoHubDesign.TextMuted, fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    scope.launch(Dispatchers.IO) {
                        val res = sbWriteClient.voteOnSegment(
                            segmentUuid = nearest.uuid,
                            localUserId = localUserId,
                            voteType = SponsorBlockVoteType.UPVOTE,
                        )
                        withContext(Dispatchers.Main) { statusMsg = "Upvote: ${res::class.simpleName}" }
                    }
                }) { Text(stringResource(R.string.video_sb_vote_up), fontSize = 11.sp) }
                OutlinedButton(onClick = {
                    scope.launch(Dispatchers.IO) {
                        val res = sbWriteClient.voteOnSegment(
                            segmentUuid = nearest.uuid,
                            localUserId = localUserId,
                            voteType = SponsorBlockVoteType.DOWNVOTE,
                        )
                        withContext(Dispatchers.Main) { statusMsg = "Downvote: ${res::class.simpleName}" }
                    }
                }) { Text(stringResource(R.string.video_sb_vote_down), fontSize = 11.sp) }
            }
        }

        Text(stringResource(R.string.video_sb_submit_segment), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(value = submitStartSec, onValueChange = { submitStartSec = it }, label = { Text(stringResource(R.string.video_sb_mark_start)) }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(value = submitEndSec, onValueChange = { submitEndSec = it }, label = { Text(stringResource(R.string.video_sb_mark_end)) }, singleLine = true, modifier = Modifier.weight(1f))
        }
        Button(
            onClick = {
                val start = submitStartSec.toDoubleOrNull() ?: return@Button
                val end = submitEndSec.toDoubleOrNull() ?: return@Button
                if (end <= start) { statusMsg = "End must be after start"; return@Button }
                scope.launch(Dispatchers.IO) {
                    val res = sbWriteClient.submitSegments(
                        videoId = videoId,
                        localUserId = localUserId,
                        segments = listOf(SponsorBlockSegmentSubmission(start, end, SponsorBlockCategory.SPONSOR)),
                        videoDurationSec = (durationMs / 1000.0).takeIf { it > 0.0 },
                    )
                    withContext(Dispatchers.Main) { statusMsg = "Submitted: ${res::class.simpleName}" }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.video_sb_submit_segment), fontSize = 12.sp) }

        HorizontalDivider(color = VideoHubDesign.CardBorder)
        Text(stringResource(R.string.video_lounge_title), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(
            value = loungeCode,
            onValueChange = { loungeCode = it.filter { c -> c.isDigit() || c == '-' }.take(15) },
            label = { Text(stringResource(R.string.video_lounge_code_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            enabled = LoungePairingCode.parseOrNull(loungeCode) != null,
            onClick = {
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        val screen = loungeClient.pairWithCode(loungeCode)
                        val session = loungeClient.bindSession(screen)
                        loungeClient.sendCommand(
                            session,
                            LoungeQueueCommand.SetPlaylist(videoId = videoId, currentTimeSec = positionMs / 1000.0),
                        )
                        screen.name
                    }.onSuccess { tvName ->
                        withContext(Dispatchers.Main) { statusMsg = "Sent to $tvName" }
                    }.onFailure { err ->
                        withContext(Dispatchers.Main) { statusMsg = "Lounge failed: ${err.message}" }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.video_lounge_cast_now), fontSize = 12.sp) }

        statusMsg?.let { Text(it, color = VideoHubDesign.AccentTeal, fontSize = 11.sp) }
    }
}

private fun getOrCreateSponsorUserId(context: Context): String {
    val prefs = context.applicationContext.getSharedPreferences("faserf_sb_client", Context.MODE_PRIVATE)
    val existing = prefs.getString("local_user_id", null)
    if (!existing.isNullOrBlank() && existing.length >= 30) return existing
    return SponsorBlockWriteClient.generateLocalUserId().also { id ->
        prefs.edit().putString("local_user_id", id).apply()
    }
}
