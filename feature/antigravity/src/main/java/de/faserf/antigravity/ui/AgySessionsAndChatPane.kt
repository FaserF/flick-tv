// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import de.faserf.agy.client.HaAgyServiceClient
import de.faserf.agy.model.AgyChatMessage
import de.faserf.agy.model.AgyChatSession
import de.faserf.agy.model.AgyExecutionMode
import de.faserf.agy.model.AgyPaseoWorker
import de.faserf.agy.smart.AgySmartAction
import de.faserf.antigravity.R
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.designsystem.dpad.faserfFocus
import org.json.JSONArray
import org.json.JSONObject

/**
 * Adaptive Antigravity Sessions & Chat workspace:
 * - Phone: Full-height Sessions List <-> focused Fullscreen Chat with sticky composer.
 * - TV: Master-Detail Split-Pane (36% Sessions List / 64% Chat + QR Handoff).
 */
@Composable
fun AgySessionsAndChatPane(
    sessions: List<AgyChatSession>,
    paseoWorkers: List<AgyPaseoWorker> = emptyList(),
    projects: List<String>,
    selectedProject: String,
    autoRouteNewTasks: Boolean,
    executionMode: AgyExecutionMode = AgyExecutionMode.STANDARD,
    activeSessionId: String?,
    activeNodeName: String,
    isNodeWorking: Boolean,
    smartActions: List<AgySmartAction>,
    messages: List<AgyChatMessage>,
    entryId: String?,
    isTv: Boolean,
    isSending: Boolean,
    lang: String,
    onSelectSession: (String) -> Unit,
    onNewSession: () -> Unit,
    onSelectProject: (String) -> Unit,
    onToggleAutoRoute: () -> Unit,
    onSelectExecutionMode: (AgyExecutionMode) -> Unit = {},
    onSmartAction: (AgySmartAction) -> Unit,
    onSendPrompt: (String) -> Unit,
    onStopPaseoWorker: (String) -> Unit = {},
    onSessionAction: (action: String, sessionId: String) -> Unit,
    onOpenHaWebUi: (String) -> Unit,
    haBaseUrl: String,
    modifier: Modifier = Modifier,
) {
    var search by remember { mutableStateOf("") }
    var phoneChatOpen by remember { mutableStateOf(activeSessionId != null || messages.isNotEmpty()) }
    var qrUri by remember { mutableStateOf<String?>(null) }
    val de = lang.startsWith("de", ignoreCase = true)

    BackHandler(enabled = !isTv && phoneChatOpen) { phoneChatOpen = false }

    val listPane: @Composable (Modifier) -> Unit = { m ->
        AgySessionListPane(
            sessions = sessions,
            paseoWorkers = paseoWorkers,
            projects = projects,
            selectedProject = selectedProject,
            autoRouteNewTasks = autoRouteNewTasks,
            activeSessionId = activeSessionId,
            search = search,
            de = de,
            onSearchChange = { search = it },
            onSelectSession = { sid -> onSelectSession(sid); phoneChatOpen = true },
            onNewSession = { onNewSession(); phoneChatOpen = true },
            onSelectProject = onSelectProject,
            onToggleAutoRoute = onToggleAutoRoute,
            onStopPaseoWorker = onStopPaseoWorker,
            modifier = m,
        )
    }

    val chatPane: @Composable (Modifier) -> Unit = { m ->
        AgyFocusedChatPane(
            activeTitle = sessions.firstOrNull { it.id == activeSessionId }?.title ?: (if (de) "Neue Aufgabe" else "New Task"),
            activeNodeName = activeNodeName,
            activeSessionId = activeSessionId,
            isNodeWorking = isNodeWorking,
            executionMode = executionMode,
            smartActions = smartActions,
            messages = messages,
            entryId = entryId,
            isTv = isTv,
            isSending = isSending,
            de = de,
            lang = lang,
            showBackToList = !isTv,
            onBackToList = { phoneChatOpen = false },
            onSelectExecutionMode = onSelectExecutionMode,
            onSmartAction = onSmartAction,
            onSendPrompt = onSendPrompt,
            onSessionAction = onSessionAction,
            onOpenHaWebUi = { onOpenHaWebUi(HaAgyServiceClient.buildHaPanelUrl(haBaseUrl, entryId, "chat", activeSessionId)) },
            onShowQr = { qrUri = HaAgyServiceClient.buildPhoneHandoffUri(entryId, activeSessionId) },
            modifier = m,
        )
    }

    if (isTv) {
        Row(modifier = modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            listPane(Modifier.weight(0.36f).fillMaxHeight())
            chatPane(Modifier.weight(0.64f).fillMaxHeight())
        }
    } else if (phoneChatOpen) {
        chatPane(modifier.fillMaxSize())
    } else {
        listPane(modifier.fillMaxSize())
    }

    qrUri?.let { uri -> QrHandoffDialog(uri = uri, onDismiss = { qrUri = null }) }
}

@Composable
private fun AgyFocusedChatPane(
    activeTitle: String,
    activeNodeName: String,
    activeSessionId: String?,
    isNodeWorking: Boolean,
    executionMode: AgyExecutionMode,
    smartActions: List<AgySmartAction>,
    messages: List<AgyChatMessage>,
    entryId: String?,
    isTv: Boolean,
    isSending: Boolean,
    de: Boolean,
    lang: String,
    showBackToList: Boolean,
    onBackToList: () -> Unit,
    onSelectExecutionMode: (AgyExecutionMode) -> Unit,
    onSmartAction: (AgySmartAction) -> Unit,
    onSendPrompt: (String) -> Unit,
    onSessionAction: (String, String) -> Unit,
    onOpenHaWebUi: () -> Unit,
    onShowQr: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    var draft by remember { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }

    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim().orEmpty()
            if (spoken.isNotEmpty()) onSendPrompt(spoken)
        }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(shape = RoundedCornerShape(16.dp), color = cs.surfaceContainer) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showBackToList) {
                    IconButton(onClick = onBackToList) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Sessions", tint = cs.onSurface) }
                }
                Column(modifier = Modifier.weight(1f).padding(horizontal = 6.dp)) {
                    Text(activeTitle, color = cs.onSurface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(activeNodeName, color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
                IconButton(onClick = {
                    val approvals = JSONArray().apply {
                        smartActions.filter { it.kind == AgySmartAction.Kind.APPROVE_PROMPT }.forEach { act ->
                            put(JSONObject().put("id", act.id).put("label", act.label(lang)))
                        }
                    }
                    val stateJson = JSONObject().put("entryId", entryId.orEmpty()).put("sessionId", activeSessionId.orEmpty()).put("draft", draft).put("pendingApprovals", approvals).toString()
                    UniversalHandoffBridgeHost.instance?.requestHandoff(
                        UniversalHandoffPayload(HandoffContentKind.VIRTUAL_APP, activeTitle, virtualAppId = "agents", virtualAppRoute = HaAgyServiceClient.buildPhoneHandoffUri(entryId, activeSessionId), virtualAppStateJson = stateJson),
                        "Antigravity",
                    )
                }) { Icon(Icons.Rounded.Cast, contentDescription = "Handoff", tint = cs.primary) }
                if (isTv) IconButton(onClick = onShowQr) { Icon(Icons.Rounded.QrCode2, contentDescription = "QR Handoff", tint = cs.primary) }
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "Session actions", tint = cs.onSurfaceVariant) }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (activeSessionId != null) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.agy_action_pin)) }, onClick = { menuOpen = false; onSessionAction("pin", activeSessionId) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.agy_action_compact)) }, onClick = { menuOpen = false; onSessionAction("compact", activeSessionId) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.agy_action_delete)) }, onClick = { menuOpen = false; onSessionAction("delete", activeSessionId) })
                    }
                    DropdownMenuItem(text = { Text(stringResource(R.string.agy_ha_web_ui)) }, onClick = { menuOpen = false; onOpenHaWebUi() })
                }
            }
        }

        if (smartActions.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(smartActions, key = { it.id }) { act ->
                    val primary = act.kind in setOf(AgySmartAction.Kind.APPROVE_PROMPT, AgySmartAction.Kind.FAILOVER_AND_RESUME, AgySmartAction.Kind.WAKE_NODE)
                    if (primary) Button(onClick = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onSmartAction(act) }) { Text(act.label(lang), maxLines = 1) }
                    else OutlinedButton(onClick = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onSmartAction(act) }) { Text(act.label(lang), maxLines = 1) }
                }
            }
        }

        AgyChatTranscript(messages = messages, activeNodeName = activeNodeName, isWorking = isNodeWorking, isTv = isTv, modifier = Modifier.weight(1f))

        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            items(AgyExecutionMode.entries, key = { it.id }) { mode ->
                FilterChip(
                    selected = executionMode == mode,
                    onClick = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onSelectExecutionMode(mode) },
                    label = { Text(mode.label(lang), maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp)),
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PROMPT, if (de) "Anweisung sprechen…" else "Speak instruction…")
                }
                runCatching { voiceLauncher.launch(intent) }
            }) { Icon(Icons.Rounded.Mic, contentDescription = "Voice Input", tint = cs.primary) }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text(if (de) "Nachricht oder Task…" else "Message or task…", maxLines = 1) },
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.weight(1f),
                maxLines = if (isTv) 3 else 2,
            )
            Button(
                onClick = {
                    val clean = draft.trim()
                    if (clean.isNotEmpty()) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        draft = ""
                        onSendPrompt(clean)
                    }
                },
                enabled = draft.isNotBlank() && !isSending,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.faserfFocus(RoundedCornerShape(18.dp)),
            ) { Icon(Icons.Rounded.Send, contentDescription = "Send", modifier = Modifier.size(18.dp)) }
        }
    }
}

@Composable
private fun QrHandoffDialog(uri: String, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val bitmap = remember(uri) { generateQrBitmap(uri, 420) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerHigh, border = BorderStroke(1.dp, cs.outlineVariant)) {
            Column(modifier = Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.agy_continue_on_pixel), color = cs.onSurface, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                bitmap?.let { Image(it.asImageBitmap(), contentDescription = "QR Handoff", modifier = Modifier.size(200.dp)) }
                Text(uri, color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                OutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.agy_close)) }
            }
        }
    }
}

private fun generateQrBitmap(content: String, sizePx: Int): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
    Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565).apply {
        for (x in 0 until sizePx) for (y in 0 until sizePx) {
            setPixel(x, y, if (matrix.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        }
    }
}.getOrNull()
