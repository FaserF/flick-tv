// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.videobridge.cast.LoungePairingCode
import de.faserf.videobridge.cast.LoungeQueueCommand
import de.faserf.videobridge.cast.YouTubeLoungeClient
import de.faserf.videoengine.DeviceCodeChallenge
import de.faserf.videoengine.VideoAuthSession
import de.faserf.videohub.R
import de.faserf.videohub.VideoHubDesign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class HubAccountDialogTab { ACCOUNTS, IMPORT, LOUNGE }

/**
 * Multi-tab Account, Subscription Import (OPML / NewPipe JSON / Google Takeout CSV),
 * and YouTube Lounge 12-digit TV Pairing Modal.
 */
@Composable
internal fun VideoHubAccountAndImportDialog(
    authSession: VideoAuthSession?,
    accounts: List<VideoAuthSession>,
    challenge: DeviceCodeChallenge?,
    syncAcrossDevices: Boolean,
    statusMessage: String?,
    importStatusMessage: String?,
    activeVideoId: String?,
    onStartFlow: () -> Unit,
    onPoll: () -> Unit,
    onSyncHub: () -> Unit,
    onSwitchAccount: (String) -> Unit,
    onRemoveAccount: (String) -> Unit,
    onSignOutEverywhere: () -> Unit,
    onImportSubscriptions: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val pillShape = RoundedCornerShape(VideoHubDesign.PillRadius)
    val scope = rememberCoroutineScope()
    val loungeClient = remember { YouTubeLoungeClient() }
    var tab by remember { mutableStateOf(HubAccountDialogTab.ACCOUNTS) }
    var importText by remember { mutableStateOf("") }
    var loungeCode by remember { mutableStateOf("") }
    var loungeStatus by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VideoHubDesign.SurfaceElevated,
        titleContentColor = Color.White,
        textContentColor = Color.White.copy(alpha = 0.88f),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.video_auth_modal_title), color = Color.White, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = tab == HubAccountDialogTab.ACCOUNTS, onClick = { tab = HubAccountDialogTab.ACCOUNTS }, label = { Text(stringResource(R.string.video_accounts_title), fontSize = 11.sp) })
                    FilterChip(selected = tab == HubAccountDialogTab.IMPORT, onClick = { tab = HubAccountDialogTab.IMPORT }, label = { Text(stringResource(R.string.video_import_subs_action), fontSize = 11.sp) })
                    FilterChip(selected = tab == HubAccountDialogTab.LOUNGE, onClick = { tab = HubAccountDialogTab.LOUNGE }, label = { Text(stringResource(R.string.video_lounge_pair), fontSize = 11.sp) })
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (tab) {
                    HubAccountDialogTab.ACCOUNTS -> {
                        Text(
                            text = stringResource(if (syncAcrossDevices) R.string.video_auth_sync_enabled else R.string.video_auth_sync_local),
                            color = if (syncAcrossDevices) VideoHubDesign.AccentTeal else Color.White.copy(alpha = 0.72f),
                            fontSize = 12.sp,
                        )
                        if (authSession?.isValid == true) {
                            Text(
                                text = stringResource(R.string.video_auth_signed_in_as, authSession.accountEmail.ifBlank { authSession.accountName.ifBlank { "Google" } }),
                                color = VideoHubDesign.AccentGreen,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        } else {
                            Text(stringResource(R.string.video_auth_not_signed_in), color = Color.White.copy(alpha = 0.82f), fontSize = 13.sp)
                        }

                        if (accounts.isNotEmpty()) {
                            HorizontalDivider(color = VideoHubDesign.CardBorder)
                            accounts.forEach { acc ->
                                val isActive = acc.resolvedAccountId.equals(authSession?.resolvedAccountId, ignoreCase = true)
                                Row(
                                    modifier = Modifier.fillMaxWidth().background(VideoHubDesign.CardFill, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(acc.accountName.ifBlank { acc.accountEmail.ifBlank { acc.resolvedAccountId } }, color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (acc.accountEmail.isNotBlank()) Text(acc.accountEmail, color = Color.White.copy(alpha = 0.65f), fontSize = 10.sp, maxLines = 1)
                                    }
                                    if (isActive) {
                                        Text(stringResource(R.string.video_account_active), color = VideoHubDesign.AccentGreen, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    } else {
                                        TextButton(onClick = { onSwitchAccount(acc.resolvedAccountId) }) { Text(stringResource(R.string.video_account_switch), fontSize = 11.sp) }
                                    }
                                    IconButton(onClick = { onRemoveAccount(acc.resolvedAccountId) }) {
                                        Icon(Icons.Default.Delete, stringResource(R.string.video_delete), tint = Color.White.copy(alpha = 0.7f))
                                    }
                                }
                            }
                        }

                        if (challenge != null) {
                            Text(stringResource(R.string.video_auth_modal_desc), color = Color.White.copy(alpha = 0.82f), fontSize = 12.sp)
                            Text(challenge.verificationUrl, color = VideoHubDesign.AccentBlue, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Box(modifier = Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.4f), RoundedCornerShape(10.dp)).padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                                Text(challenge.userCode, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                            }
                        }
                        if (!statusMessage.isNullOrBlank()) Text(statusMessage, color = VideoHubDesign.AccentAmber, fontSize = 12.sp)

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val primaryColors = ButtonDefaults.buttonColors(containerColor = VideoHubDesign.AccentBrand, contentColor = Color.White)
                            val btnPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                            if (challenge == null) {
                                Button(onClick = onStartFlow, shape = pillShape, colors = primaryColors, contentPadding = btnPadding) {
                                    Text(stringResource(R.string.video_auth_start_flow), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                            } else {
                                Button(onClick = onPoll, shape = pillShape, colors = primaryColors, contentPadding = btnPadding) {
                                    Text(stringResource(R.string.video_auth_check_status), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            OutlinedButton(
                                onClick = onSyncHub, shape = pillShape,
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                                colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White.copy(alpha = 0.08f), contentColor = Color.White),
                                contentPadding = btnPadding,
                            ) { Text(stringResource(R.string.video_auth_sync_hub), fontSize = 11.sp) }
                        }
                        if (authSession?.isValid == true) {
                            TextButton(onClick = onSignOutEverywhere) { Text(stringResource(R.string.video_sign_out_everywhere), color = VideoHubDesign.AccentRed) }
                        }
                    }

                    HubAccountDialogTab.IMPORT -> {
                        Text(stringResource(R.string.video_import_subs_title), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(
                            value = importText,
                            onValueChange = { importText = it },
                            placeholder = { Text(stringResource(R.string.video_import_subs_hint), fontSize = 11.sp) },
                            minLines = 4,
                            maxLines = 8,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            enabled = importText.isNotBlank(),
                            onClick = { onImportSubscriptions(importText) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(R.string.video_import_subs_action), fontSize = 12.sp) }
                        if (!importStatusMessage.isNullOrBlank()) Text(importStatusMessage, color = VideoHubDesign.AccentTeal, fontSize = 12.sp)
                    }

                    HubAccountDialogTab.LOUNGE -> {
                        Text(stringResource(R.string.video_lounge_title), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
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
                                        activeVideoId?.takeIf { it.isNotBlank() }?.let { vid ->
                                            loungeClient.sendCommand(session, LoungeQueueCommand.SetPlaylist(videoId = vid))
                                        }
                                        screen.name
                                    }.onSuccess { tvName ->
                                        withContext(Dispatchers.Main) { loungeStatus = "Connected to $tvName" }
                                    }.onFailure { err ->
                                        withContext(Dispatchers.Main) { loungeStatus = "Pairing failed: ${err.message}" }
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(R.string.video_lounge_pair), fontSize = 12.sp) }
                        loungeStatus?.let { Text(it, color = VideoHubDesign.AccentTeal, fontSize = 12.sp) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.video_close), color = Color.White, fontWeight = FontWeight.SemiBold) }
        },
    )
}
