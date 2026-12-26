// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.googlehome

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.VoiceChat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.designsystem.components.FaserfEmptyStateCard
import de.faserf.designsystem.components.FaserfGlassChip
import de.faserf.designsystem.components.FaserfPromptCard
import de.faserf.designsystem.components.FaserfStatusActionHeader
import de.faserf.designsystem.shell.FaserfVirtualAppShell
import de.faserf.designsystem.stage.FaserfGlassAmbientStage
import de.faserf.designsystem.tokens.FaserfEcoAccents
import kotlinx.coroutines.launch
import org.json.JSONObject
import de.faserf.googlehome.R

/**
 * Adaptive Android TV & Phone Google Home screen with source-mode switcher chips
 * (`Merged | Google Home | Home Assistant`), Gemini for Home Ask/Voice bar guarded by
 * runtime `RECORD_AUDIO` permission, deep-link [initialFocusId]/[initialKind] support,
 * Room & Favorite device trait tiles, Home Brief / Camera Events strip, Automations
 * with "Help me create" dialog, and Matter commissioning action.
 */
@Composable
fun GoogleHomeScreen(
    driver: GoogleHomeDriver,
    controller: GeminiForHomeController,
    isTv: Boolean = false,
    locale: String = "en",
    initialFocusId: String? = null,
    initialKind: String? = null,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val structures by driver.structuresFlow.collectAsState()
    val automations by driver.automationsFlow.collectAsState()
    val events by driver.cameraEventsFlow.collectAsState()
    val caps by driver.capabilities.collectAsState()
    val geminiState by controller.state.collectAsState()
    val relayDriver = driver as? GoogleHomeRelayDriver
    val sourceMode by (relayDriver?.sourceModeFlow ?: remember { kotlinx.coroutines.flow.MutableStateFlow(GoogleHomeSourceMode.MERGED) }).collectAsState()

    var selectedRoomId by remember { mutableStateOf<String?>(null) }
    var focusedDeviceId by remember { mutableStateOf<String?>(initialFocusId) }
    var promptText by remember { mutableStateOf("") }
    var showCreateDialog by remember { mutableStateOf(false) }
    var automationPrompt by remember { mutableStateOf("") }
    var statusMessage by remember { mutableStateOf("") }
    val micPermissionMsg = stringResource(R.string.google_home_mic_permission_needed)

    val launchVoice: () -> Unit = {
        controller.startVoiceRecognition(context, if (locale == "de") "de-DE" else "en-US") { spoken ->
            promptText = spoken
            scope.launch { controller.submitPrompt(spoken) }
        }
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchVoice() else statusMessage = micPermissionMsg
    }

    LaunchedEffect(driver) {
        if (driver is GoogleHomeRelayDriver) driver.refreshStructures()
    }

    LaunchedEffect(structures, events, locale) {
        controller.refreshHomeBrief(locale)
    }

    LaunchedEffect(initialFocusId, initialKind, structures) {
        val targetId = initialFocusId?.trim().orEmpty()
        if (targetId.isEmpty()) return@LaunchedEffect
        focusedDeviceId = targetId
        if (initialKind == null || initialKind.equals("device", ignoreCase = true)) {
            val matchedRoom = structures.flatMap { it.rooms }.firstOrNull { room ->
                room.devices.any { it.id == targetId }
            }
            if (matchedRoom != null) selectedRoomId = matchedRoom.id
        }
    }

    LaunchedEffect(selectedRoomId, focusedDeviceId, initialKind) {
        val stateJson = JSONObject()
            .put("initialFocusId", focusedDeviceId.orEmpty())
            .put("initialKind", initialKind.orEmpty())
            .put("roomId", selectedRoomId.orEmpty())
            .toString()
        UniversalHandoffBridgeHost.instance?.reportActiveContext("google_home", "Google Home", stateJson)
    }

    val rooms = remember(structures) { structures.flatMap { it.rooms } }
    val allDevices = remember(rooms, selectedRoomId) {
        if (selectedRoomId == null) rooms.flatMap { it.devices }
        else rooms.firstOrNull { it.id == selectedRoomId }?.devices.orEmpty()
    }
    val padding = if (isTv) 28.dp else 16.dp
    val driverLabel = when (caps.driverKind.lowercase()) {
        "relay_host", "relay" -> "Home Relay"
        "google_home_sdk", "sdk" -> "Google Home SDK"
        "home_assistant", "ha" -> "Home Assistant"
        else -> caps.driverKind.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }
    FaserfGlassAmbientStage(
        modifier = modifier.fillMaxSize(),
        accentPrimary = FaserfEcoAccents.Ha.accent,
    ) {
        FaserfVirtualAppShell(
            title = stringResource(R.string.google_home_title),
            accentColor = FaserfEcoAccents.Ha.accent,
            isTv = isTv,
            onBack = { onBack?.invoke() },
            transparentBackground = true,
            actions = {
                IconButton(onClick = {
                    val stateJson = JSONObject().put("initialFocusId", focusedDeviceId.orEmpty()).put("initialKind", initialKind.orEmpty()).put("roomId", selectedRoomId.orEmpty()).toString()
                    UniversalHandoffBridgeHost.instance?.requestHandoff(
                        UniversalHandoffPayload(kind = HandoffContentKind.VIRTUAL_APP, title = "Google Home", virtualAppId = "google_home", virtualAppRoute = "faserf-app://google-home", virtualAppStateJson = stateJson),
                        "Google Home",
                    )
                }) { Icon(Icons.Rounded.Cast, contentDescription = "Handoff Google Home", tint = M3ExpressiveTokens.AccentPrimary) }
            },
        ) {
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = padding, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                item {
                    FaserfStatusActionHeader(
                        statusText = stringResource(R.string.google_home_subtitle, driverLabel, allDevices.size),
                        leadingDotColor = if (allDevices.isNotEmpty()) M3ExpressiveTokens.AccentPositive else M3ExpressiveTokens.OnSurfaceSubtle,
                        actions = {
                            FilledTonalButton(onClick = { showCreateDialog = true }) {
                                Text(stringResource(R.string.google_home_help_create), maxLines = 1)
                            }
                            if (allDevices.isNotEmpty()) {
                                Button(onClick = { scope.launch { statusMessage = driver.startCommissioning().message } }) {
                                    Text(stringResource(R.string.google_home_add_device), maxLines = 1)
                                }
                            }
                        },
                    )
                }

        if (relayDriver != null) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FaserfGlassChip(
                            label = stringResource(R.string.google_home_source_merged),
                            selected = sourceMode == GoogleHomeSourceMode.MERGED,
                            onClick = { relayDriver.setSourceMode(GoogleHomeSourceMode.MERGED) },
                            accentColor = M3ExpressiveTokens.AccentPrimary,
                        )
                    }
                    item {
                        FaserfGlassChip(
                            label = stringResource(R.string.google_home_source_google_home),
                            selected = sourceMode == GoogleHomeSourceMode.GOOGLE_HOME_ONLY,
                            onClick = { relayDriver.setSourceMode(GoogleHomeSourceMode.GOOGLE_HOME_ONLY) },
                            accentColor = M3ExpressiveTokens.AccentPrimary,
                        )
                    }
                    item {
                        FaserfGlassChip(
                            label = stringResource(R.string.google_home_source_home_assistant),
                            selected = sourceMode == GoogleHomeSourceMode.HOME_ASSISTANT_ONLY,
                            onClick = { relayDriver.setSourceMode(GoogleHomeSourceMode.HOME_ASSISTANT_ONLY) },
                            accentColor = M3ExpressiveTokens.AccentPrimary,
                        )
                    }
                }
            }
        }

        item {
            AskHomeBar(
                prompt = promptText,
                onPromptChange = { promptText = it },
                isListening = geminiState.isListening,
                responseText = geminiState.lastResponseText.ifBlank { statusMessage },
                onSubmit = {
                    val clean = promptText.trim()
                    if (clean.isNotEmpty()) scope.launch { controller.submitPrompt(clean) }
                },
                onVoice = {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    if (granted) launchVoice() else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                },
                onLive = { controller.launchGeminiLive(context) },
                onLens = { controller.launchGeminiCameraLens(context) },
            )
        }

        geminiState.homeBrief?.let { brief -> item { HomeBriefCard(brief = brief, events = events, highlightEventId = if (initialKind == "event") focusedDeviceId else null) } }

        if (rooms.isNotEmpty()) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FaserfGlassChip(
                            label = stringResource(R.string.google_home_favorites_all),
                            selected = selectedRoomId == null,
                            onClick = { selectedRoomId = null },
                            accentColor = M3ExpressiveTokens.AccentPrimary,
                        )
                    }
                    items(rooms, key = { it.id }) { room ->
                        FaserfGlassChip(
                            label = room.name,
                            selected = selectedRoomId == room.id,
                            onClick = { selectedRoomId = room.id },
                            accentColor = M3ExpressiveTokens.AccentPrimary,
                        )
                    }
                }
            }
        }

        item { Text(stringResource(R.string.google_home_devices), color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
        if (allDevices.isEmpty()) {
            item {
                FaserfEmptyStateCard(
                    title = stringResource(R.string.google_home_devices),
                    subtitle = stringResource(R.string.google_home_subtitle, driverLabel, 0),
                    icon = Icons.Rounded.Home,
                    actionLabel = stringResource(R.string.google_home_add_device),
                    onAction = { scope.launch { statusMessage = driver.startCommissioning().message } },
                    accentColor = M3ExpressiveTokens.AccentPrimary,
                    compact = true,
                )
            }
        }
        items(allDevices, key = { it.id }) { device ->
            DeviceTraitRow(
                device = device,
                highlighted = focusedDeviceId == device.id,
                onCommand = { cmd -> scope.launch { statusMessage = driver.executeCommand(cmd).message } },
            )
        }

        if (automations.isNotEmpty()) {
            item { Text(stringResource(R.string.google_home_automations), color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            items(automations, key = { it.id }) { automation ->
                val isHighlighted = initialKind == "automation" && focusedDeviceId == automation.id
                Surface(
                    shape = RoundedCornerShape(M3ExpressiveTokens.RadiusMd),
                    color = M3ExpressiveTokens.SurfaceContainer,
                    border = BorderStroke(if (isHighlighted) 2.dp else 1.dp, if (isHighlighted) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.GlassHairline),
                ) {
                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(automation.name, color = M3ExpressiveTokens.OnSurface, fontWeight = FontWeight.SemiBold)
                            Text(automation.trigger.description, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { scope.launch { statusMessage = driver.triggerAutomation(automation.id).message } }) {
                            Text(stringResource(R.string.google_home_run))
                        }
                    }
                }
            }
        }
            }
        }
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text(stringResource(R.string.google_home_create_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = automationPrompt,
                        onValueChange = { automationPrompt = it },
                        placeholder = { Text(stringResource(R.string.google_home_create_placeholder)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    geminiState.pendingDraft?.let { draft ->
                        Text(stringResource(R.string.google_home_trigger_label, draft.trigger.description), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.google_home_actions_label, draft.actions.joinToString { "${it.targetName} → ${it.command}" }), fontSize = 12.sp)
                        draft.warnings.forEach { warn -> Text(warn, color = M3ExpressiveTokens.AccentWarning, fontSize = 11.sp) }
                    }
                }
            },
            confirmButton = {
                val draft = geminiState.pendingDraft
                if (draft != null && draft.isValid) {
                    Button(onClick = {
                        scope.launch {
                            controller.confirmPendingDraft()
                            showCreateDialog = false
                            automationPrompt = ""
                        }
                    }) { Text(stringResource(R.string.google_home_save)) }
                } else {
                    Button(onClick = { scope.launch { controller.submitPrompt(automationPrompt, autoExecuteCommands = false) } }) {
                        Text(stringResource(R.string.google_home_preview_draft))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    controller.dismissPendingDraft()
                    showCreateDialog = false
                }) { Text(stringResource(R.string.google_home_cancel)) }
            },
        )
    }
}

@Composable
private fun AskHomeBar(
    prompt: String,
    onPromptChange: (String) -> Unit,
    isListening: Boolean,
    responseText: String,
    onSubmit: () -> Unit,
    onVoice: () -> Unit,
    onLive: () -> Unit,
    onLens: () -> Unit,
) {
    FaserfPromptCard(
        title = stringResource(R.string.google_home_gemini_title),
        titleIcon = Icons.Rounded.AutoAwesome,
        prompt = prompt,
        onPromptChange = onPromptChange,
        placeholder = stringResource(R.string.google_home_ask_placeholder),
        onSubmit = onSubmit,
        accentColor = M3ExpressiveTokens.AccentPrimary,
        isListening = isListening,
        onVoice = onVoice,
        voiceContentDescription = stringResource(if (isListening) R.string.google_home_listening else R.string.google_home_mic),
        submitContentDescription = stringResource(R.string.google_home_ask),
        responseText = responseText,
        responseColor = M3ExpressiveTokens.AccentSecondary,
        quickActions = {
            AssistChip(
                onClick = onLive,
                label = { Text(stringResource(R.string.google_home_live), maxLines = 1) },
                leadingIcon = { Icon(Icons.Rounded.VoiceChat, contentDescription = null) },
            )
            AssistChip(
                onClick = onLens,
                label = { Text(stringResource(R.string.google_home_camera_lens), maxLines = 1) },
                leadingIcon = { Icon(Icons.Rounded.PhotoCamera, contentDescription = null) },
            )
        },
    )
}

@Composable
private fun HomeBriefCard(brief: HomeBriefSummary, events: List<CameraEventEntry>, highlightEventId: String? = null) {
    Surface(
        shape = RoundedCornerShape(M3ExpressiveTokens.RadiusLg),
        color = M3ExpressiveTokens.SurfaceContainerLow,
        border = BorderStroke(1.dp, M3ExpressiveTokens.GlassHairline),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(brief.headline, color = M3ExpressiveTokens.OnSurface, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            if (events.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(events.take(8), key = { it.id }) { ev ->
                        val isHl = highlightEventId == ev.id
                        Surface(
                            shape = RoundedCornerShape(M3ExpressiveTokens.RadiusSm),
                            color = M3ExpressiveTokens.SurfaceContainerHigh,
                            border = if (isHl) BorderStroke(2.dp, M3ExpressiveTokens.AccentPrimary) else null,
                        ) {
                            Column(modifier = Modifier.width(200.dp).padding(10.dp)) {
                                Text(ev.deviceName, color = M3ExpressiveTokens.AccentPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text(ev.summary, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceTraitRow(device: GoogleHomeDevice, highlighted: Boolean = false, onCommand: (GoogleHomeCommand) -> Unit) {
    Surface(
        shape = RoundedCornerShape(M3ExpressiveTokens.RadiusMd),
        color = M3ExpressiveTokens.SurfaceContainer,
        border = BorderStroke(if (highlighted) 2.dp else 1.dp, if (highlighted) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.GlassHairline),
    ) {
        Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(modifier = Modifier.weight(1f)) {
                Text(device.name, color = M3ExpressiveTokens.OnSurface, fontWeight = FontWeight.SemiBold)
                Text(device.type.wireName.uppercase(), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                device.trait<GoogleHomeTrait.Camera>()?.let { cam ->
                    OutlinedButton(onClick = {
                        UniversalHandoffBridgeHost.instance?.requestHandoff(
                            UniversalHandoffPayload(
                                kind = HandoffContentKind.CAMERA_STREAM,
                                title = device.name,
                                subtitle = device.type.wireName.uppercase(),
                                streamUrl = cam.streamUrl.orEmpty(),
                                contentType = "application/x-mpegURL",
                                itemId = device.id,
                                isPlaying = true,
                                virtualAppId = "google_home",
                            ),
                            device.name,
                        )
                    }) { Text(stringResource(R.string.gh_cast_cam)) }
                }
                device.trait<GoogleHomeTrait.OnOff>()?.let { onOff ->
                    Button(onClick = { onCommand(GoogleHomeCommand(device.id, "on_off", if (onOff.isOn) "turn_off" else "turn_on")) }) {
                        Text(stringResource(if (onOff.isOn) R.string.google_home_on else R.string.google_home_off))
                    }
                }
                device.trait<GoogleHomeTrait.Lock>()?.let { lock ->
                    OutlinedButton(onClick = { onCommand(GoogleHomeCommand(device.id, "lock", if (lock.isLocked) "unlock" else "lock")) }) {
                        Text(stringResource(if (lock.isLocked) R.string.google_home_locked else R.string.google_home_unlocked))
                    }
                }
                device.trait<GoogleHomeTrait.Thermostat>()?.let { t ->
                    OutlinedButton(onClick = {
                        val next = (t.targetCelsius + 0.5).coerceAtMost(30.0)
                        onCommand(GoogleHomeCommand(device.id, "thermostat", "set_temperature", mapOf("celsius" to next.toString())))
                    }) { Text("${t.targetCelsius}°C +") }
                }
            }
        }
    }
}
