// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

private data class HermesChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
)

/** First-class Hermes Chat view dispatching prompts to Hermes Hub or Home Assistant Assist. */
@Composable
fun DesktopHermesChatView(controller: DesktopAppController) {
    val state = controller.state.value
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val messages = remember { mutableStateListOf<HermesChatMessage>() }
    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    val hubUrl = state.preferences.launcherAccountBaseUrl.ifBlank { state.preferences.mediaHubBaseUrl }
    val haUrl = state.preferences.haUrl

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    fun sendMessage(text: String) {
        val clean = text.trim()
        if (clean.isEmpty() || busy) return
        messages.add(HermesChatMessage("u-${System.nanoTime()}", isUser = true, text = clean))
        draft = ""
        busy = true
        scope.launch {
            val reply = sendHermesPrompt(
                controller = controller,
                hubUrl = hubUrl,
                hubToken = controller.getSecret("launcher_bearer_token"),
                haUrl = haUrl,
                haToken = controller.getSecret("ha_access_token"),
                prompt = clean,
            )
            messages.add(HermesChatMessage("a-${System.nanoTime()}", isUser = false, text = reply))
            busy = false
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionHeader(tr("desk_hermes_chat_title"), tr("desk_hermes_chat_subtitle"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                de.faserf.desktop.ui.handoff.HandoffActionButton(
                    onClick = {
                        controller.openHandoff(
                            de.faserf.cast.handoff.UniversalHandoffPayload(
                                kind = de.faserf.cast.handoff.HandoffContentKind.VIRTUAL_APP,
                                title = "Hermes Chat",
                                virtualAppId = "hermes_chat",
                                virtualAppRoute = "hermes_chat",
                            ),
                        )
                    },
                )
                OutlinedButton(onClick = { messages.clear() }) { Text(tr("desk_clear")) }
            }
        }

        if (hubUrl.isBlank() && haUrl.isBlank()) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(tr("desk_hermes_chat_unconfigured"), modifier = Modifier.padding(16.dp), color = DesktopColors.TextMuted)
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(messages, key = { it.id }) { msg ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (msg.isUser) tr("desk_hermes_you") else tr("desk_hermes_assistant"),
                            color = if (msg.isUser) DesktopColors.Accent else DesktopColors.AccentSecondary,
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Text(msg.text, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text(tr("desk_hermes_prompt_hint")) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(enabled = !busy && draft.isNotBlank(), onClick = { sendMessage(draft) }) {
                Text(if (busy) tr("desk_loading") else tr("desk_send"))
            }
        }
    }
}

private suspend fun sendHermesPrompt(
    controller: DesktopAppController,
    hubUrl: String,
    hubToken: String,
    haUrl: String,
    haToken: String,
    prompt: String,
): String = withContext(Dispatchers.IO) {
    val jsonType = "application/json; charset=utf-8".toMediaType()
    if (hubUrl.isNotBlank()) {
        val res = runCatching {
            val body = JSONObject().put("message", prompt).toString().toRequestBody(jsonType)
            val req = Request.Builder().url("${hubUrl.trimEnd('/')}/api/v1/hermes/chat").post(body).apply {
                if (hubToken.isNotBlank()) header("Authorization", "Bearer $hubToken")
            }.build()
            controller.okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Hermes Hub HTTP ${resp.code}")
                val obj = JSONObject(resp.body?.string().orEmpty())
                obj.optString("reply", obj.optString("text", obj.toString()))
            }
        }
        if (res.isSuccess) return@withContext res.getOrThrow()
        DesktopLog.w("DesktopHermesChat", res.exceptionOrNull()) { "Hermes Hub chat failed; trying HA Assist" }
    }
    if (haUrl.isNotBlank() && haToken.isNotBlank()) {
        return@withContext runCatching {
            val body = JSONObject().put("text", prompt).toString().toRequestBody(jsonType)
            val req = Request.Builder()
                .url("${haUrl.trimEnd('/')}/api/conversation/process")
                .header("Authorization", "Bearer $haToken")
                .post(body)
                .build()
            controller.okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("HA Assist HTTP ${resp.code}")
                val obj = JSONObject(resp.body?.string().orEmpty())
                obj.optJSONObject("response")?.optJSONObject("speech")?.optJSONObject("plain")?.optString("speech")
                    ?: obj.toString()
            }
        }.getOrElse { err -> "Error: ${err.message}" }
    }
    "Configure Media Hub URL or Home Assistant URL/token in Settings."
}
