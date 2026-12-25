// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.LocalFaserfPalette
import de.faserf.googlehome.GeminiForHomeEngine
import de.faserf.googlehome.GeminiHomeResponse
import de.faserf.googlehome.GeminiLlmConfig
import de.faserf.googlehome.GoogleHomeAutomationDraft
import de.faserf.googlehome.GoogleHomeCommand
import de.faserf.googlehome.GoogleHomeDevice
import de.faserf.googlehome.GoogleHomeSnapshot
import de.faserf.googlehome.GoogleHomeTrait
import de.faserf.tokens.FaserfEcoAccents
import kotlinx.coroutines.launch

/** Source filter for unified Google Home + Home Assistant device view. */
enum class GoogleHomeSourceFilter(val labelKey: String) {
    MERGED("desk_gh_filter_merged"),
    GOOGLE_HOME("desk_gh_filter_google"),
    HOME_ASSISTANT("desk_gh_filter_ha"),
    ;

    fun matches(device: GoogleHomeDevice): Boolean = when (this) {
        MERGED -> true
        GOOGLE_HOME -> !device.source.equals("ha", ignoreCase = true) && !device.source.equals("homeassistant", ignoreCase = true)
        HOME_ASSISTANT -> device.source.equals("ha", ignoreCase = true) || device.source.equals("homeassistant", ignoreCase = true)
    }
}

/** Pure state/logic controller for [DesktopGoogleHomePanel], testable on JVM without Compose rendering. */
class DesktopGoogleHomeState(
    private val engine: GeminiForHomeEngine = GeminiForHomeEngine(),
    private val llmConfigProvider: () -> GeminiLlmConfig = { GeminiLlmConfig() },
) {
    suspend fun submitPrompt(
        prompt: String,
        snapshot: GoogleHomeSnapshot,
        onCommand: (GoogleHomeCommand) -> Unit,
    ): Pair<String, GoogleHomeAutomationDraft?> = when (
        val res = engine.process(prompt, snapshot.structures, snapshot.cameraEvents, llmConfigProvider())
    ) {
        is GeminiHomeResponse.Answer -> res.text to null
        is GeminiHomeResponse.Commands -> {
            res.commands.forEach(onCommand)
            "${res.summary} (${res.commands.size} sent)" to null
        }
        is GeminiHomeResponse.AutomationDraftResult ->
            "Draft ready: ${res.draft.name}" to res.draft
    }

    fun filterDevices(devices: List<GoogleHomeDevice>, filter: GoogleHomeSourceFilter): List<GoogleHomeDevice> =
        devices.filter(filter::matches)
}

/**
 * Native Windows Desktop Google Home & Gemini for Home panel displaying synced Phone relay rooms,
 * `Merged | Google Home | Home Assistant` filter, Ask Home prompt bar, and automation drafts.
 */
@Composable
fun DesktopGoogleHomePanel(
    snapshot: GoogleHomeSnapshot,
    onSendCommand: (GoogleHomeCommand) -> Unit,
    onTriggerAutomation: (String) -> Unit,
    onSaveAutomationDraft: (GoogleHomeAutomationDraft) -> Unit = {},
    onHandoff: () -> Unit = {},
    llmConfig: GeminiLlmConfig = GeminiLlmConfig(),
    modifier: Modifier = Modifier,
) {
    val palette = LocalFaserfPalette.current
    val infraAccent = if (palette.isDark) Color(FaserfEcoAccents.Infra.accentTextDark) else Color(FaserfEcoAccents.Infra.accentTextLight)
    val scope = rememberCoroutineScope()
    val stateHelper = remember(llmConfig) { DesktopGoogleHomeState(llmConfigProvider = { llmConfig }) }
    var prompt by remember { mutableStateOf("") }
    var responseText by remember { mutableStateOf("") }
    var pendingDraft by remember { mutableStateOf<GoogleHomeAutomationDraft?>(null) }
    var sourceFilter by remember { mutableStateOf(GoogleHomeSourceFilter.MERGED) }

    val rooms = remember(snapshot) { snapshot.structures.flatMap { it.rooms } }

    Column(modifier = modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(tr("desk_gh_title"), color = palette.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            de.faserf.desktop.ui.handoff.HandoffActionButton(onClick = onHandoff)
        }
        Text(
            text = if (snapshot.sourceDeviceId.isNotBlank()) {
                tr("desk_gh_synced", snapshot.sourceDeviceId, rooms.sumOf { it.devices.size })
            } else {
                tr("desk_gh_waiting")
            },
            color = palette.textMuted,
            fontSize = 12.sp,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GoogleHomeSourceFilter.entries.forEach { filter ->
                FilterChip(
                    selected = sourceFilter == filter,
                    onClick = { sourceFilter = filter },
                    label = { Text(tr(filter.labelKey)) },
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                placeholder = { Text(tr("desk_gh_prompt_hint")) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = {
                scope.launch {
                    val (msg, draft) = stateHelper.submitPrompt(prompt, snapshot, onSendCommand)
                    responseText = msg
                    pendingDraft = draft
                }
            }) { Text(tr("desk_gh_run")) }
        }

        if (responseText.isNotBlank()) {
            Text(responseText, color = infraAccent, fontSize = 12.sp)
        }

        pendingDraft?.let { draft ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.4f)),
            ) {
                Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tr("desk_gh_draft_title", draft.name), color = palette.text, fontWeight = FontWeight.SemiBold)
                        Text("${draft.trigger.description} · ${draft.actions.size}", color = palette.textMuted, fontSize = 12.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { pendingDraft = null }) { Text(tr("desk_gh_dismiss")) }
                        Button(enabled = draft.isValid, onClick = {
                            onSaveAutomationDraft(draft)
                            pendingDraft = null
                        }) { Text(tr("desk_gh_save_draft")) }
                    }
                }
            }
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(rooms, key = { it.id }) { room ->
                val filtered = stateHelper.filterDevices(room.devices, sourceFilter)
                if (filtered.isEmpty()) return@items
                Text(room.name, color = palette.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                filtered.forEach { device ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.surface,
                        border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    ) {
                        Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text(device.name, color = palette.text, fontWeight = FontWeight.Bold)
                                Text("${device.type.wireName.uppercase()} · ${device.source}", color = palette.textMuted, fontSize = 11.sp)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                device.trait<GoogleHomeTrait.OnOff>()?.let { onOff ->
                                    Button(onClick = {
                                        onSendCommand(GoogleHomeCommand(device.id, "on_off", if (onOff.isOn) "turn_off" else "turn_on"))
                                    }) { Text(if (onOff.isOn) tr("desk_on") else tr("desk_off")) }
                                }
                                device.trait<GoogleHomeTrait.Lock>()?.let { lock ->
                                    OutlinedButton(onClick = {
                                        onSendCommand(GoogleHomeCommand(device.id, "lock", if (lock.isLocked) "unlock" else "lock"))
                                    }) { Text(if (lock.isLocked) tr("desk_gh_locked") else tr("desk_gh_unlocked")) }
                                }
                            }
                        }
                    }
                }
            }
            if (snapshot.automations.isNotEmpty()) {
                item { Text(tr("desk_gh_automations"), color = palette.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp) }
                items(snapshot.automations, key = { it.id }) { auto ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.surface,
                        border = BorderStroke(1.dp, infraAccent.copy(alpha = 0.28f)),
                    ) {
                        Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text(auto.name, color = palette.text, fontWeight = FontWeight.Bold)
                                Text(auto.trigger.description, color = palette.textMuted, fontSize = 11.sp)
                            }
                            OutlinedButton(onClick = { onTriggerAutomation(auto.id) }) { Text(tr("desk_gh_run")) }
                        }
                    }
                }
            }
        }
    }
}
