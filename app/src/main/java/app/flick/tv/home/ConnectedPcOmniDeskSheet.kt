// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.tv.material3.*
import app.flick.tv.R
import de.faserf.common.EcosystemConfigStore
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import de.faserf.common.M3ExpressiveTokens

data class ConnectedPcEndpoint(
    val name: String,
    val baseUrl: String,
    val bearerToken: String,
)

private val omniDeskHttp = FaserfHttpPool.client(connectTimeoutMs = 3_000, readTimeoutMs = 5_000)

/**
 * Thin remote-control overlay for a paired Windows Desktop running SmartHomeLauncher.exe (`:8765`).
 * Contains ZERO Windows hardware code — dispatches JSON commands to `/api/v1/omnidesk/command`.
 */
@Composable
fun ConnectedPcOmniDeskSheet(
    configStore: EcosystemConfigStore,
    discoveredEndpoints: List<ConnectedPcEndpoint> = emptyList(),
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val http = omniDeskHttp
    val context = androidx.compose.ui.platform.LocalContext.current
    val readyLabel = stringResource(R.string.omnidesk_ready)
    var statusText by remember { mutableStateOf(readyLabel) }
    var telemetry by remember { mutableStateOf<JSONObject?>(null) }
    val endpoint = discoveredEndpoints.firstOrNull()

    fun sendCommand(action: String, params: JSONObject = JSONObject()) {
        val target = endpoint ?: run {
            statusText = context.getString(R.string.omnidesk_no_pc)
            return
        }
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val body = JSONObject().put("action", action).put("params", params).toString()
                        .toRequestBody("application/json; charset=utf-8".toMediaType())
                    val req = Request.Builder()
                        .url("${target.baseUrl.trimEnd('/')}/api/v1/omnidesk/command")
                        .header("Authorization", "Bearer ${target.bearerToken}")
                        .post(body)
                        .build()
                    http.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) context.getString(R.string.omnidesk_sent_fmt, action) else "HTTP ${resp.code}: $action"
                    }
                }.getOrElse { context.getString(R.string.omnidesk_error_fmt, it.message.orEmpty()) }
            }
            statusText = res
        }
    }

    LaunchedEffect(endpoint) {
        val target = endpoint ?: return@LaunchedEffect
        val obj = withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("${target.baseUrl.trimEnd('/')}/api/v1/omnidesk/status")
                    .header("Authorization", "Bearer ${target.bearerToken}")
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) JSONObject(resp.body?.string().orEmpty()) else null
                }
            }.getOrNull()
        }
        telemetry = obj
    }

    Box(Modifier.fillMaxSize().background(M3Theme.colorScheme.scrim.copy(alpha = 0.82f)), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.76f)
                .clip(RoundedCornerShape(24.dp))
                .background(M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f))
                .border(1.5.dp, M3Theme.colorScheme.primary.copy(alpha = 0.33f), RoundedCornerShape(24.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text(
                        endpoint?.let { "PC & OmniDesk · ${it.name}" } ?: stringResource(R.string.omnidesk_title_default),
                        color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                    )
                    Text(statusText, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp)
                }
                RemoteChip(stringResource(R.string.spatial_close), onClick = onClose)
            }

            if (endpoint == null) {
                Text(
                    stringResource(R.string.omnidesk_empty_hint),
                    color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 13.sp,
                )
            } else {
                telemetry?.optJSONObject("pc")?.let { pc ->
                    Text(
                        stringResource(
                            R.string.omnidesk_telemetry_fmt,
                            pc.optDouble("cpu_usage_pct", 0.0).toInt(),
                            pc.optDouble("ram_usage_pct", 0.0).toInt(),
                            pc.optString("active_window", "-"),
                        ),
                        color = M3ExpressiveTokens.AccentPrimary, fontSize = 12.sp,
                    )
                }
                Text(stringResource(R.string.omnidesk_section_room_monitor), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RemoteChip(stringResource(R.string.omnidesk_room_ambilight_on)) { sendCommand("room_ambilight_toggle", JSONObject().put("enabled", true)) }
                    RemoteChip(stringResource(R.string.omnidesk_room_ambilight_off)) { sendCommand("room_ambilight_toggle", JSONObject().put("enabled", false)) }
                    RemoteChip(stringResource(R.string.omnidesk_monitor_strip_on)) { sendCommand("monitor_ambilight_power", JSONObject().put("power", true)) }
                    RemoteChip(stringResource(R.string.omnidesk_monitor_strip_off)) { sendCommand("monitor_ambilight_power", JSONObject().put("power", false)) }
                }
                Text(stringResource(R.string.omnidesk_section_keyboard_case), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RemoteChip("Win11 LampArray") { sendCommand("keyboard_source", JSONObject().put("mode", "win11_lamparray")) }
                    RemoteChip("Screen Ambilight") { sendCommand("keyboard_source", JSONObject().put("mode", "screen_ambilight")) }
                    RemoteChip("Audio Rhythm") { sendCommand("keyboard_source", JSONObject().put("mode", "audio_rhythm")) }
                    RemoteChip(stringResource(R.string.omnidesk_case_led_on)) { sendCommand("pc_case_light", JSONObject().put("power", true)) }
                    RemoteChip(stringResource(R.string.omnidesk_case_led_off)) { sendCommand("pc_case_light", JSONObject().put("power", false)) }
                }
                Text(stringResource(R.string.omnidesk_section_pc_logitech), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RemoteChip(stringResource(R.string.omnidesk_monitor_off)) { sendCommand("pc_action", JSONObject().put("command", "monitor_off")) }
                    RemoteChip(stringResource(R.string.omnidesk_lock)) { sendCommand("pc_action", JSONObject().put("command", "lock")) }
                    RemoteChip(stringResource(R.string.omnidesk_sleep)) { sendCommand("pc_action", JSONObject().put("command", "sleep")) }
                    RemoteChip("SmartShift Toggle") { sendCommand("logitech_smartshift", JSONObject().put("mode", "toggle")) }
                }
            }
        }
    }
}

@Composable
private fun RemoteChip(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.40f), M3Theme.colorScheme.onSurface, M3Theme.colorScheme.inverseSurface, M3Theme.colorScheme.inverseOnSurface),
        border = ClickableSurfaceDefaults.border(Border(BorderStroke(1.dp, M3Theme.colorScheme.outlineVariant), shape = RoundedCornerShape(999.dp))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
    }
}
