// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Input
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.res.stringResource
import app.flick.tv.R
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.flick.tv.ui.components.TvFocusSurface
import app.flick.tv.ui.components.horizontalFadingEdges
import app.flick.tv.ui.theme.TvLayout
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.TvInputCustomNameResolver
import de.faserf.designsystem.tokens.FaserfDarkColors

data class TvInputItem(
    val id: String,
    val label: String,
    val state: Int,
    val isTuner: Boolean = false,
    val isPassthrough: Boolean = true,
    val packageName: String = "",
)

internal fun tvInputSortRank(label: String, isTuner: Boolean): Int {
    val upper = label.uppercase()
    return when {
        upper.contains("HDMI") -> {
            val digit = Regex("(\\d+)").find(upper)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 9
            digit.coerceIn(1, 9)
        }
        upper.contains("CEC") -> 15
        !isTuner -> 20
        else -> 30
    }
}

internal fun filterConnectedTvInputs(candidates: List<TvInputItem>): List<TvInputItem> =
    candidates
        .filter { item ->
            item.id.isNotBlank() &&
                (item.isPassthrough || item.isTuner) &&
                (item.state == TvInputManager.INPUT_STATE_CONNECTED || item.state == TvInputManager.INPUT_STATE_CONNECTED_STANDBY)
        }
        .distinctBy { it.id }
        .sortedWith(compareBy({ tvInputSortRank(it.label, it.isTuner) }, { it.label.lowercase() }))

internal fun launchTvInput(context: Context, input: TvInputItem, onMessage: ((String) -> Unit)? = null) {
    val launch = Intent(Intent.ACTION_VIEW, buildTvInputLaunchUri(input.id))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val directOk = runCatching { context.startActivity(launch); true }
        .onFailure { err -> FaserfLogger.w("TvInputsRow", "Failed launching input ${input.label}", err) }
        .getOrDefault(false)
    if (!directOk) {
        val fallbackOk = runCatching {
            val setupIntent = Intent("android.media.tv.action.SETUP_INPUTS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(setupIntent)
            true
        }.getOrDefault(false)
        if (!fallbackOk) onMessage?.invoke("Could not switch to ${input.label}")
    }
}

@Composable
internal fun TvInputsQuickDialog(
    inputs: List<TvInputItem>,
    onDismiss: () -> Unit,
    onMessage: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val configStore = remember(context) { EcosystemConfigStore.get(context) }
    val ecoCfg by configStore.state.collectAsState()
    var renamingInput by remember { mutableStateOf<TvInputItem?>(null) }
    var renameDraft by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = M3ExpressiveTokens.SurfaceContainer,
        titleContentColor = Color.White,
        textContentColor = FaserfDarkColors.Text,
        title = { Text(stringResource(R.string.tv_inputs_title), style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Custom input names",
                        style = MaterialTheme.typography.bodySmall,
                        color = M3ExpressiveTokens.OnSurfaceMuted,
                    )
                    Switch(
                        checked = ecoCfg.customTvInputNamesEnabled,
                        onCheckedChange = { enabled ->
                            configStore.update { it.copy(customTvInputNamesEnabled = enabled) }
                        },
                    )
                }
                if (inputs.isEmpty()) {
                    Text(stringResource(R.string.tv_inputs_empty), style = MaterialTheme.typography.bodySmall, color = M3ExpressiveTokens.OnSurfaceSubtle)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        inputs.forEach { input ->
                            val isStandby = input.state == TvInputManager.INPUT_STATE_CONNECTED_STANDBY
                            val display = TvInputCustomNameResolver.resolve(
                                inputId = input.id,
                                rawLabel = input.label,
                                enabled = ecoCfg.customTvInputNamesEnabled,
                                json = ecoCfg.customTvInputNamesJson,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TvFocusSurface(
                                    onClick = { launchTvInput(context, input, onMessage); onDismiss() },
                                    modifier = Modifier.weight(1f).height(54.dp),
                                    focusedScale = 1.02f,
                                ) {
                                    Row(
                                        modifier = Modifier.align(Alignment.CenterStart).padding(horizontal = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Box(
                                            Modifier.size(8.dp).clip(CircleShape)
                                                .background(if (isStandby) FaserfDarkColors.Warn else FaserfDarkColors.Ok),
                                        )
                                        Text(display.primaryLabel, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        display.portSubLabel?.let { port ->
                                            Text(port, style = MaterialTheme.typography.labelSmall, color = M3ExpressiveTokens.OnSurfaceSubtle, maxLines = 1)
                                        }
                                        Text(
                                            when {
                                                input.isTuner -> "Tuner"
                                                isStandby -> "Standby"
                                                else -> "Connected"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = M3ExpressiveTokens.OnSurfaceSubtle,
                                            maxLines = 1,
                                        )
                                    }
                                }
                                TvFocusSurface(
                                    onClick = {
                                        renamingInput = input
                                        renameDraft = display.primaryLabel.takeIf { display.portSubLabel != null }.orEmpty()
                                    },
                                    modifier = Modifier.size(44.dp),
                                    focusedScale = 1.06f,
                                ) {
                                    Icon(
                                        Icons.Default.Edit,
                                        contentDescription = "Rename ${input.label}",
                                        modifier = Modifier.align(Alignment.Center).size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.tv_inputs_close)) } },
    )

    renamingInput?.let { target ->
        AlertDialog(
            onDismissRequest = { renamingInput = null },
            containerColor = M3ExpressiveTokens.SurfaceContainer,
            titleContentColor = Color.White,
            textContentColor = FaserfDarkColors.Text,
            title = { Text("Rename ${target.label}", style = MaterialTheme.typography.titleMedium) },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    label = { Text("Custom name (blank resets)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val updatedJson = TvInputCustomNameResolver.withRename(
                            ecoCfg.customTvInputNamesJson,
                            target.label,
                            renameDraft,
                        )
                        configStore.update { cur ->
                            cur.copy(
                                customTvInputNamesEnabled = if (renameDraft.isNotBlank()) true else cur.customTvInputNamesEnabled,
                                customTvInputNamesJson = updatedJson,
                            )
                        }
                        renamingInput = null
                    },
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renamingInput = null }) { Text("Cancel") }
            },
        )
    }
}

internal fun buildTvInputLaunchUri(inputId: String): Uri =
    TvContract.buildChannelUriForPassthroughInput(inputId)

private fun queryConnectedTvInputs(context: Context): List<TvInputItem> {
    val tim = context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager ?: return emptyList()
    return runCatching {
        val raw = tim.tvInputList.mapNotNull { info ->
            if (info.isHidden(context)) return@mapNotNull null
            val isTuner = info.type == TvInputInfo.TYPE_TUNER
            val isPassthrough = info.isPassthroughInput
            if (!isPassthrough && !isTuner) return@mapNotNull null
            val customLabel = runCatching { info.loadCustomLabel(context)?.toString() }.getOrNull()
            val baseLabel = runCatching { info.loadLabel(context)?.toString() }.getOrNull()
            val label = customLabel?.takeIf { it.isNotBlank() }
                ?: baseLabel?.takeIf { it.isNotBlank() }
                ?: defaultInputLabel(info)
            TvInputItem(
                id = info.id,
                label = label,
                state = runCatching { tim.getInputState(info.id) }.getOrDefault(TvInputManager.INPUT_STATE_DISCONNECTED),
                isTuner = isTuner,
                isPassthrough = isPassthrough,
                packageName = info.serviceInfo?.packageName.orEmpty(),
            )
        }
        filterConnectedTvInputs(raw)
    }.onFailure { err ->
        FaserfLogger.d("TvInputsRow", "Unable to query TV inputs: ${err.message}")
    }.getOrDefault(emptyList())
}

private fun defaultInputLabel(info: TvInputInfo): String = when (info.type) {
    TvInputInfo.TYPE_HDMI -> "HDMI"
    TvInputInfo.TYPE_TUNER -> "TV Tuner"
    TvInputInfo.TYPE_COMPONENT -> "Component"
    TvInputInfo.TYPE_COMPOSITE -> "AV"
    TvInputInfo.TYPE_DISPLAY_PORT -> "DisplayPort"
    else -> "Input"
}

@Composable
internal fun rememberConnectedTvInputs(): List<TvInputItem> {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var inputs by remember(context) { mutableStateOf<List<TvInputItem>>(emptyList()) }
    androidx.compose.runtime.LaunchedEffect(context) {
        inputs = kotlinx.coroutines.withContext(app.flick.tv.platform.TvBackgroundDispatcher.dispatcher) {
            queryConnectedTvInputs(context)
        }
    }
    DisposableEffect(context) {
        val tim = context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
        if (tim == null) return@DisposableEffect onDispose { }
        val refresh = {
            scope.launch(app.flick.tv.platform.TvBackgroundDispatcher.dispatcher) {
                val updated = queryConnectedTvInputs(context)
                inputs = updated
            }
        }
        val callback = object : TvInputManager.TvInputCallback() {
            override fun onInputStateChanged(inputId: String, state: Int) { refresh() }
            override fun onInputAdded(inputId: String) { refresh() }
            override fun onInputRemoved(inputId: String) { refresh() }
            override fun onTvInputInfoUpdated(inputInfo: TvInputInfo) { refresh() }
        }
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        runCatching { tim.registerCallback(callback, handler) }
            .onFailure { err -> FaserfLogger.d("TvInputsRow", "registerCallback failed: ${err.message}") }
        onDispose {
            runCatching { tim.unregisterCallback(callback) }
        }
    }
    return inputs
}

@Composable
internal fun TvInputsRow(
    inputs: List<TvInputItem>,
    scrollState: LazyListState,
    startPad: Dp,
    enabled: Boolean,
    tileWidth: Dp,
    focusedScale: Float,
    itemModifier: (index: Int, input: TvInputItem) -> Modifier,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val configStore = remember(context) { EcosystemConfigStore.get(context) }
    val ecoCfg by configStore.state.collectAsState()
    var renamingInput by remember { mutableStateOf<TvInputItem?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    LazyRow(
        state = scrollState,
        modifier = modifier
            .fillMaxWidth()
            .horizontalFadingEdges(scrollState, startFade = 56.dp, endFade = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(start = startPad, end = TvLayout.SafeHorizontal, top = 8.dp, bottom = 10.dp),
    ) {
        itemsIndexed(
            inputs,
            key = { _, input -> input.id },
            contentType = { _, _ -> "tv_input_card" },
        ) { index, input ->
            val display = TvInputCustomNameResolver.resolve(
                inputId = input.id,
                rawLabel = input.label,
                enabled = ecoCfg.customTvInputNamesEnabled,
                json = ecoCfg.customTvInputNamesJson,
            )
            val icon = when {
                input.isTuner -> Icons.Default.LiveTv
                input.label.contains("HDMI", ignoreCase = true) -> Icons.Default.Cable
                else -> Icons.Default.Input
            }
            val isStandby = input.state == TvInputManager.INPUT_STATE_CONNECTED_STANDBY
            TvFocusSurface(
                onClick = { launchTvInput(context, input) },
                onLongClick = {
                    renamingInput = input
                    renameDraft = display.primaryLabel.takeIf { display.portSubLabel != null }.orEmpty()
                },
                enabled = enabled,
                focusedScale = focusedScale,
                focusedBorderColor = Color.White,
                focusedBorderWidth = 2.5.dp,
                focusedGlowColor = M3Theme.colorScheme.primary.copy(alpha = 0.40f),
                focusedGlowElevation = 14.dp,
                modifier = itemModifier(index, input)
                    .width(tileWidth)
                    .height(64.dp),
            ) {
                Row(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (isStandby) FaserfDarkColors.Warn else FaserfDarkColors.Info,
                        modifier = Modifier.size(22.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = display.primaryLabel,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Box(
                                Modifier.size(6.dp).clip(CircleShape)
                                    .background(if (isStandby) FaserfDarkColors.Warn else FaserfDarkColors.Ok),
                            )
                            Text(
                                text = listOfNotNull(
                                    display.portSubLabel,
                                    when {
                                        input.isTuner -> "Tuner"
                                        isStandby -> "Standby"
                                        else -> "Connected"
                                    },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = M3ExpressiveTokens.OnSurfaceSubtle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
    renamingInput?.let { target ->
        AlertDialog(
            onDismissRequest = { renamingInput = null },
            containerColor = M3ExpressiveTokens.SurfaceContainer,
            titleContentColor = Color.White,
            textContentColor = FaserfDarkColors.Text,
            title = { Text("Rename ${target.label}", style = MaterialTheme.typography.titleMedium) },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    label = { Text("Custom name (blank resets)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val updatedJson = TvInputCustomNameResolver.withRename(
                            ecoCfg.customTvInputNamesJson,
                            target.label,
                            renameDraft,
                        )
                        configStore.update { cur ->
                            cur.copy(
                                customTvInputNamesEnabled = if (renameDraft.isNotBlank()) true else cur.customTvInputNamesEnabled,
                                customTvInputNamesJson = updatedJson,
                            )
                        }
                        renamingInput = null
                    },
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renamingInput = null }) { Text("Cancel") }
            },
        )
    }
}
