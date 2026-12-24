// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import de.faserf.antigravity.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import de.faserf.agy.client.HaAgyServiceClient
import de.faserf.agy.model.AgyChatMessage
import de.faserf.agy.model.AgyChatSession
import de.faserf.agy.smart.AgySmartAction
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.designsystem.dpad.faserfFocus
import org.json.JSONArray
import org.json.JSONObject
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Full native session browser, smart action strip, voice composer, and chat transcript pane.
 * Supports D-Pad smart focus, TV "Continue on Pixel" QR handoff, project chips, and Auto-Route.
 */
@Composable
fun AgySessionsAndChatPane(
    sessions: List<AgyChatSession>,
    projects: List<String>,
    selectedProject: String,
    autoRouteNewTasks: Boolean,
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
    onSmartAction: (AgySmartAction) -> Unit,
    onSendPrompt: (String) -> Unit,
    onSessionAction: (action: String, sessionId: String) -> Unit,
    onOpenHaWebUi: (String) -> Unit,
    haBaseUrl: String,
    modifier: Modifier = Modifier,
) {
    var draft by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var qrUri by remember { mutableStateOf<String?>(null) }
    val haptics = LocalHapticFeedback.current
    val de = lang.startsWith("de", ignoreCase = true)

    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim().orEmpty()
            if (spoken.isNotEmpty()) {
                draft = spoken
                onSendPrompt(spoken)
                draft = ""
            }
        }
    }

    val filtered = remember(sessions, search) {
        if (search.isBlank()) sessions
        else sessions.filter { it.title.contains(search, true) || it.project.contains(search, true) }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (smartActions.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(smartActions, key = { it.id }) { act ->
                    val isPrimary = act.kind in setOf(
                        AgySmartAction.Kind.APPROVE_PROMPT,
                        AgySmartAction.Kind.FAILOVER_AND_RESUME,
                        AgySmartAction.Kind.WAKE_NODE,
                    )
                    if (isPrimary) {
                        Button(
                            onClick = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onSmartAction(act) },
                            modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
                        ) { Text(act.label(lang), fontSize = 12.sp) }
                    } else {
                        OutlinedButton(
                            onClick = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onSmartAction(act) },
                            modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
                        ) { Text(act.label(lang), fontSize = 12.sp) }
                    }
                }
            }
        }

        val darkFieldColors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color(0xFFEEF2F9),
            unfocusedTextColor = Color(0xFFEEF2F9),
            focusedContainerColor = Color(0xCC0E1422),
            unfocusedContainerColor = Color(0x990E1422),
            focusedBorderColor = Color(0xFF3B82F6),
            unfocusedBorderColor = Color(0xFF334155),
            cursorColor = FaserfDarkColors.Info,
            focusedPlaceholderColor = M3ExpressiveTokens.OnSurfaceSubtle,
            unfocusedPlaceholderColor = FaserfDarkColors.TextSubtle,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text(if (de) "Sessions filtern…" else "Filter sessions…", fontSize = 12.sp, maxLines = 1) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = darkFieldColors,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                onClick = onNewSession,
                modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Text(if (de) "Neu" else "New", fontSize = 12.sp, maxLines = 1, softWrap = false)
            }
            OutlinedButton(
                onClick = { onOpenHaWebUi(HaAgyServiceClient.buildHaPanelUrl(haBaseUrl, entryId, "chat", activeSessionId)) },
                modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
            ) { Text(stringResource(R.string.agy_ha_web_ui), fontSize = 12.sp, maxLines = 1, softWrap = false) }
            IconButton(
                onClick = {
                    val approvals = JSONArray().apply {
                        smartActions.filter { it.kind == AgySmartAction.Kind.APPROVE_PROMPT }.forEach { act ->
                            put(JSONObject().put("id", act.id).put("label", act.label(lang)))
                        }
                    }
                    val stateJson = JSONObject()
                        .put("entryId", entryId.orEmpty())
                        .put("sessionId", activeSessionId.orEmpty())
                        .put("draft", draft)
                        .put("pendingApprovals", approvals)
                        .toString()
                    UniversalHandoffBridgeHost.instance?.requestHandoff(
                        UniversalHandoffPayload(
                            kind = HandoffContentKind.VIRTUAL_APP,
                            title = activeSessionId?.let { "Agents · ${it.take(8)}" } ?: "Agents",
                            virtualAppId = "agents",
                            virtualAppRoute = HaAgyServiceClient.buildPhoneHandoffUri(entryId, activeSessionId),
                            virtualAppStateJson = stateJson,
                        ),
                        "Agents",
                    )
                },
                modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
            ) {
                Icon(Icons.Default.Cast, contentDescription = "Handoff session", tint = FaserfDarkColors.Info)
            }
            if (isTv) {
                OutlinedButton(
                    onClick = { qrUri = HaAgyServiceClient.buildPhoneHandoffUri(entryId, activeSessionId) },
                    modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
                ) { Text(if (de) "Auf Pixel weiter" else "Continue on Pixel", fontSize = 12.sp, maxLines = 1, softWrap = false) }
            }
        }

        if (activeSessionId == null && (projects.isNotEmpty() || true)) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item(key = "auto_route") {
                    Surface(
                        modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)).clickable(onClick = onToggleAutoRoute),
                        shape = RoundedCornerShape(12.dp),
                        color = if (autoRouteNewTasks) Color(0xFF1D4ED8) else Color(0xAA0E1422),
                        border = BorderStroke(1.dp, if (autoRouteNewTasks) FaserfDarkColors.Info else Color(0x33FFFFFF)),
                    ) {
                        Text(
                            text = if (autoRouteNewTasks) (if (de) "⚡ Auto-Route AN" else "⚡ Auto-Route ON") else (if (de) "Auto-Route AUS" else "Auto-Route OFF"),
                            color = Color(0xFFEEF2F9),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                items(projects.take(12), key = { "proj_$it" }) { proj ->
                    val active = proj == selectedProject
                    Surface(
                        modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)).clickable { onSelectProject(if (active) "" else proj) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (active) Color(0xFF0F766E) else Color(0xAA0E1422),
                        border = BorderStroke(1.dp, if (active) Color(0xFF5EEAD4) else Color(0x33FFFFFF)),
                    ) {
                        Text(proj, color = Color(0xFFEEF2F9), fontSize = 11.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                }
            }
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(filtered.take(18), key = { it.id }) { session ->
                val selected = session.id == activeSessionId
                Surface(
                    modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)).clickable { onSelectSession(session.id) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) Color(0xFF3B5BDB) else Color(0xAA0E1422),
                    border = BorderStroke(1.dp, if (selected) FaserfDarkColors.Info else Color(0x33FFFFFF)),
                ) {
                    Text(
                        text = (if (session.pinned) "📌 " else "") + session.title.take(28),
                        color = Color(0xFFEEF2F9),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }

        if (activeSessionId != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { onSessionAction("pin", activeSessionId) }, modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp))) { Text(stringResource(R.string.agy_action_pin), fontSize = 11.sp) }
                OutlinedButton(onClick = { onSessionAction("compact", activeSessionId) }, modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp))) { Text(stringResource(R.string.agy_action_compact), fontSize = 11.sp) }
                OutlinedButton(onClick = { onSessionAction("delete", activeSessionId) }, modifier = Modifier.faserfFocus(RoundedCornerShape(10.dp))) { Text(stringResource(R.string.agy_action_delete), fontSize = 11.sp) }
            }
        }

        AgyChatTranscript(messages = messages, activeNodeName = activeNodeName, isWorking = isNodeWorking, isTv = isTv)

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_PROMPT, if (de) "Anweisung sprechen…" else "Speak instruction…")
                    }
                    runCatching { voiceLauncher.launch(intent) }
                },
                modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
            ) {
                Icon(Icons.Default.Mic, contentDescription = "Voice Input", tint = FaserfDarkColors.Info)
            }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text(if (de) "Nachricht oder Task eingeben…" else "Send message or start a task…", fontSize = 12.sp, maxLines = 1) },
                shape = RoundedCornerShape(14.dp),
                colors = darkFieldColors,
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
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2563EB),
                    contentColor = Color.White,
                    disabledContainerColor = M3ExpressiveTokens.SurfaceContainerHigh,
                    disabledContentColor = M3ExpressiveTokens.OnSurfaceSubtle,
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
            ) { Text(if (isSending) "…" else (if (de) "Senden" else "Send"), fontSize = 12.sp, maxLines = 1, softWrap = false) }
        }
    }

    qrUri?.let { uri -> QrHandoffDialog(uri = uri, onDismiss = { qrUri = null }) }
}

@Composable
private fun QrHandoffDialog(uri: String, onDismiss: () -> Unit) {
    val bitmap = remember(uri) { generateQrBitmap(uri, 420) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(18.dp), color = Color(0xF50E1422), border = BorderStroke(1.dp, Color(0x666D8DFF))) {
            Column(modifier = Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.agy_continue_on_pixel), color = Color(0xFFEEF2F9), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                bitmap?.let { Image(it.asImageBitmap(), contentDescription = "QR Handoff", modifier = Modifier.size(200.dp)) }
                Text(uri, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp)
                OutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.agy_close)) }
            }
        }
    }
}

private fun generateQrBitmap(content: String, sizePx: Int): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
    Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565).apply {
        for (x in 0 until sizePx) {
            for (y in 0 until sizePx) {
                setPixel(x, y, if (matrix.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
            }
        }
    }
}.getOrNull()
