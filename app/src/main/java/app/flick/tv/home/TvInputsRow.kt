// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.Input
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import app.flick.tv.ui.components.TvFocusSurface
import app.flick.tv.ui.components.horizontalFadingEdges
import app.flick.tv.ui.theme.TvLayout
import de.faserf.common.FaserfLogger

internal data class TvInputItem(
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
                item.state == TvInputManager.INPUT_STATE_CONNECTED
        }
        .distinctBy { it.id }
        .sortedWith(compareBy({ tvInputSortRank(it.label, it.isTuner) }, { it.label.lowercase() }))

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
    var inputs by remember(context) { mutableStateOf(queryConnectedTvInputs(context)) }
    DisposableEffect(context) {
        val tim = context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
        if (tim == null) return@DisposableEffect onDispose { }
        val refresh = { inputs = queryConnectedTvInputs(context) }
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
    LazyRow(
        state = scrollState,
        modifier = modifier
            .fillMaxWidth()
            .horizontalFadingEdges(scrollState, startFade = 56.dp, endFade = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(start = startPad, end = TvLayout.SafeHorizontal, top = 8.dp, bottom = 10.dp),
    ) {
        itemsIndexed(inputs, key = { _, input -> input.id }) { index, input ->
            val icon = when {
                input.isTuner -> Icons.Default.LiveTv
                input.label.contains("HDMI", ignoreCase = true) -> Icons.Default.Cable
                else -> Icons.Default.Input
            }
            TvFocusSurface(
                onClick = {
                    val launch = Intent(Intent.ACTION_VIEW, buildTvInputLaunchUri(input.id))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(launch) }
                        .onFailure { err -> FaserfLogger.w("TvInputsRow", "Failed launching input ${input.label}", err) }
                },
                enabled = enabled,
                focusedScale = focusedScale,
                focusedBorderColor = Color.White,
                focusedBorderWidth = 2.5.dp,
                focusedGlowColor = Color(0x6638BDF8),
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
                        tint = Color(0xFF7DD3FC),
                        modifier = Modifier.size(22.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = input.label,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (input.isTuner) "Tuner" else "Connected",
                            fontSize = 9.5.sp,
                            color = Color(0xFF94A3B8),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
