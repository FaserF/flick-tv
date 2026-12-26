// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.messaginghub

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.messaginghub.core.ConversationThread
import de.faserf.messaginghub.core.MessagingPrivacyPolicy
import de.faserf.messaginghub.core.MessengerApp
import org.json.JSONObject
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.components.FaserfEmptyStateCard
import de.faserf.designsystem.components.FaserfGlassChip
import de.faserf.designsystem.components.FaserfGlassChipRow
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.shell.FaserfVirtualAppShell
import de.faserf.designsystem.stage.FaserfGlassAmbientStage
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents

/**
 * Adaptive Messaging Hub Inbox supporting:
 * - Android TV Overlay with D-Pad quick-reply chips and focus+confirm Privacy Blur unlock.
 * - Phone Unified Inbox with `READ_CONTACTS` runtime permission request, app filter chips,
 *   deep-link [initialThreadId] auto-selection, "Open in Messenger", and inline reply bar.
 */
@Composable
fun MessagingInboxScreen(
    threads: List<ConversationThread>,
    isTvMode: Boolean,
    isKidsBlocked: Boolean,
    enableInlineReply: Boolean,
    onRevealThread: (String) -> Unit,
    onSendReply: (threadId: String, text: String) -> Unit,
    onMarkRead: (threadId: String) -> Unit,
    onOpenConversation: (threadId: String) -> Unit,
    initialThreadId: String? = null,
    onContactsPermissionGranted: () -> Unit = {},
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var selectedApp by remember { mutableStateOf<MessengerApp?>(null) }
    var selectedThreadId by remember { mutableStateOf<String?>(initialThreadId) }
    var replyDraft by remember { mutableStateOf("") }
    var contactsGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val contactsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        contactsGranted = granted
        if (granted) onContactsPermissionGranted()
    }

    LaunchedEffect(initialThreadId, threads) {
        val target = initialThreadId?.trim().orEmpty()
        if (target.isNotEmpty() && threads.any { it.threadId == target }) {
            selectedThreadId = target
        }
    }

    val quickReplies = listOf(
        stringResource(R.string.messaging_hub_quick_ok),
        stringResource(R.string.messaging_hub_quick_omw),
        stringResource(R.string.messaging_hub_quick_later),
        stringResource(R.string.messaging_hub_quick_busy),
    )

    val primaryButtonColors = ButtonDefaults.buttonColors(
        containerColor = M3ExpressiveTokens.AccentPrimary,
        contentColor = M3ExpressiveTokens.SurfaceBase,
        disabledContainerColor = Color.White.copy(alpha = 0.12f),
        disabledContentColor = Color.White.copy(alpha = 0.45f),
    )
    val outlinedButtonColors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
    val outlinedButtonBorder = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f))

    FaserfGlassAmbientStage(
        modifier = modifier.fillMaxSize(),
        accentPrimary = FaserfEcoAccents.App.accent,
    ) {
        FaserfVirtualAppShell(
            title = stringResource(if (isTvMode) R.string.messaging_hub_title_tv else R.string.messaging_hub_title),
            accentColor = FaserfEcoAccents.App.accent,
            isTv = isTvMode,
            onBack = { onBack?.invoke() },
            transparentBackground = true,
            actions = {
                if (!isKidsBlocked) {
                    IconButton(onClick = {
                        val stateJson = JSONObject()
                            .put("threadId", selectedThreadId.orEmpty())
                            .put("draft", replyDraft)
                            .put("targetScope", "faserf_peers_only")
                            .toString()
                        UniversalHandoffBridgeHost.instance?.requestHandoff(
                            UniversalHandoffPayload(
                                kind = HandoffContentKind.VIRTUAL_APP,
                                title = "Messages",
                                virtualAppId = "messaging_hub",
                                virtualAppRoute = "faserf-app://messaging",
                                virtualAppStateJson = stateJson,
                            ),
                            "Messages",
                        )
                    }) {
                        Icon(Icons.Rounded.Cast, contentDescription = "Handoff to FaserF Peer", tint = FaserfDarkColors.Info)
                    }
                }
            },
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = if (isTvMode) 28.dp else 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
        if (isKidsBlocked) {
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, border = BorderStroke(1.dp, M3ExpressiveTokens.AccentWarning)) {
                Text(stringResource(R.string.messaging_hub_kids_blocked), color = M3ExpressiveTokens.AccentWarning, modifier = Modifier.fillMaxWidth().padding(16.dp))
            }
            return@Column
        }
        if (!contactsGranted && !isTvMode) {
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer, border = BorderStroke(1.dp, M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.33f))) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(stringResource(R.string.messaging_hub_contacts_banner), color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { contactsLauncher.launch(Manifest.permission.READ_CONTACTS) },
                        colors = primaryButtonColors,
                    ) {
                        Text(stringResource(R.string.messaging_hub_contacts_allow))
                    }
                }
            }
        }
        FaserfGlassChipRow(modifier = Modifier.fillMaxWidth()) {
            FaserfGlassChip(
                label = stringResource(R.string.messaging_hub_all),
                selected = selectedApp == null,
                onClick = { selectedApp = null },
                accentColor = M3ExpressiveTokens.AccentPrimary,
            )
            MessengerApp.entries.forEach { app ->
                FaserfGlassChip(
                    label = app.displayName,
                    selected = selectedApp == app,
                    onClick = { selectedApp = if (selectedApp == app) null else app },
                    accentColor = M3ExpressiveTokens.AccentPrimary,
                )
            }
        }
        val visible = remember(threads, selectedApp) {
            if (selectedApp == null) threads else threads.filter { it.app == selectedApp }
        }
        if (visible.isEmpty()) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.Center,
            ) {
                FaserfEmptyStateCard(
                    title = stringResource(R.string.messaging_hub_empty),
                    icon = Icons.Rounded.Forum,
                    accentColor = M3ExpressiveTokens.AccentPrimary,
                    compact = !isTvMode,
                )
            }
            return@Column
        }
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(visible, key = { it.threadId }) { thread ->
                var focused by remember { mutableStateOf(false) }
                val isSelected = selectedThreadId == thread.threadId
                val borderColor = if (focused || isSelected) M3ExpressiveTokens.AccentPrimary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(if (focused || isSelected) 2.dp else 1.dp, borderColor),
                    modifier = Modifier
                        .fillMaxWidth()
                        .faserfFocus(RoundedCornerShape(14.dp), focused = focused || isSelected)
                        .onFocusChanged { focused = it.isFocused }
                        .focusable()
                        .clickable {
                            selectedThreadId = thread.threadId
                            if (thread.redacted && (!isTvMode || focused)) onRevealThread(thread.threadId)
                        },
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(thread.title, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold, fontSize = if (isTvMode) 17.sp else 15.sp)
                            val badge = if (thread.unreadCount > 0) "${thread.app.displayName} · ${thread.unreadCount}" else thread.app.displayName
                            Text(badge, color = M3ExpressiveTokens.AccentPrimary, fontSize = 12.sp)
                        }
                        Text(
                            text = if (thread.redacted) {
                                stringResource(R.string.messaging_hub_reveal_hint, MessagingPrivacyPolicy.REDACTED_PREVIEW)
                            } else {
                                "${thread.sender}: ${thread.previewText}".trimStart(':', ' ')
                            },
                            color = if (thread.redacted) M3ExpressiveTokens.AccentWarning else M3ExpressiveTokens.OnSurfaceMuted,
                            fontSize = if (isTvMode) 14.sp else 13.sp,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (thread.redacted) {
                                OutlinedButton(
                                    onClick = { onRevealThread(thread.threadId) },
                                    colors = outlinedButtonColors,
                                    border = outlinedButtonBorder,
                                ) { Text(stringResource(R.string.messaging_hub_reveal)) }
                            }
                            if (thread.hasMarkRead) {
                                OutlinedButton(
                                    onClick = { onMarkRead(thread.threadId) },
                                    colors = outlinedButtonColors,
                                    border = outlinedButtonBorder,
                                ) { Text(stringResource(R.string.messaging_hub_mark_read)) }
                            }
                            OutlinedButton(
                                onClick = { onOpenConversation(thread.threadId) },
                                colors = outlinedButtonColors,
                                border = outlinedButtonBorder,
                            ) {
                                Text(stringResource(R.string.messaging_hub_open_in_messenger))
                            }
                        }
                    }
                }
            }
        }
        val activeThread = visible.firstOrNull { it.threadId == selectedThreadId } ?: visible.first()
        if (enableInlineReply && activeThread.hasInlineReply && !activeThread.redacted) {
            if (isTvMode) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(quickReplies) { chip ->
                        Button(
                            onClick = { onSendReply(activeThread.threadId, chip) },
                            colors = primaryButtonColors,
                        ) { Text(chip) }
                    }
                }
            } else {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = replyDraft,
                        onValueChange = { replyDraft = it },
                        placeholder = { Text(stringResource(R.string.messaging_hub_reply_placeholder, activeThread.title)) },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        shape = RoundedCornerShape(999.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedContainerColor = Color.White.copy(alpha = 0.08f),
                            unfocusedContainerColor = Color.White.copy(alpha = 0.06f),
                            focusedBorderColor = M3ExpressiveTokens.AccentPrimary,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.22f),
                            cursorColor = M3ExpressiveTokens.AccentPrimary,
                            focusedPlaceholderColor = M3ExpressiveTokens.OnSurfaceSubtle,
                            unfocusedPlaceholderColor = M3ExpressiveTokens.OnSurfaceSubtle,
                        ),
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = replyDraft.isNotBlank(),
                        colors = primaryButtonColors,
                        onClick = {
                            onSendReply(activeThread.threadId, replyDraft.trim())
                            replyDraft = ""
                        },
                    ) { Text(stringResource(R.string.messaging_hub_send)) }
                }
            }
        }
            }
        }
    }
}
