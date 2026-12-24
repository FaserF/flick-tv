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
    var statusText by remember { mutableStateOf("Bereit") }
    var telemetry by remember { mutableStateOf<JSONObject?>(null) }
    val endpoint = discoveredEndpoints.firstOrNull()

    fun sendCommand(action: String, params: JSONObject = JSONObject()) {
        val target = endpoint ?: run {
            statusText = "Kein Windows-PC mit OmniDesk gekoppelt (:8765)"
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
                        if (resp.isSuccessful) "Gesendet: $action" else "HTTP ${resp.code}: $action"
                    }
                }.getOrElse { "Fehler: ${it.message}" }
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

    Box(Modifier.fillMaxSize().background(Color(0xD0020617)), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.76f)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xF50F172A))
                .border(1.5.dp, Color(0x5538BDF8), RoundedCornerShape(24.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text(
                        endpoint?.let { "PC & OmniDesk · ${it.name}" } ?: "PC & OmniDesk (Fernsteuerung)",
                        color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                    )
                    Text(statusText, color = Color(0xFF94A3B8), fontSize = 12.sp)
                }
                RemoteChip("Schließen", onClick = onClose)
            }

            if (endpoint == null) {
                Text(
                    "Starte SmartHomeLauncher.exe auf deinem Windows-PC und kopple ihn im Companion (:8765), um Raum-Ambilight, Monitor-Strip, Tastatur-LEDs/TFT, Case-LEDs, Logitech-Maus und PC-Aktionen von überall zu steuern.",
                    color = Color(0xFFCBD5E1), fontSize = 13.sp,
                )
            } else {
                telemetry?.optJSONObject("pc")?.let { pc ->
                    Text(
                        "CPU ${pc.optDouble("cpu_usage_pct", 0.0).toInt()}% · RAM ${pc.optDouble("ram_usage_pct", 0.0).toInt()}% · Aktiv: ${pc.optString("active_window", "-")}",
                        color = Color(0xFF38BDF8), fontSize = 12.sp,
                    )
                }
                Text(stringResource(R.string.omnidesk_section_room_monitor), color = Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RemoteChip("Raum-Ambilight An") { sendCommand("room_ambilight_toggle", JSONObject().put("enabled", true)) }
                    RemoteChip("Raum-Ambilight Aus") { sendCommand("room_ambilight_toggle", JSONObject().put("enabled", false)) }
                    RemoteChip("Monitor-Strip An") { sendCommand("monitor_ambilight_power", JSONObject().put("power", true)) }
                    RemoteChip("Monitor-Strip Aus") { sendCommand("monitor_ambilight_power", JSONObject().put("power", false)) }
                }
                Text(stringResource(R.string.omnidesk_section_keyboard_case), color = Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RemoteChip("Win11 LampArray") { sendCommand("keyboard_source", JSONObject().put("mode", "win11_lamparray")) }
                    RemoteChip("Screen Ambilight") { sendCommand("keyboard_source", JSONObject().put("mode", "screen_ambilight")) }
                    RemoteChip("Audio Rhythm") { sendCommand("keyboard_source", JSONObject().put("mode", "audio_rhythm")) }
                    RemoteChip("Case LED An") { sendCommand("pc_case_light", JSONObject().put("power", true)) }
                    RemoteChip("Case LED Aus") { sendCommand("pc_case_light", JSONObject().put("power", false)) }
                }
                Text(stringResource(R.string.omnidesk_section_pc_logitech), color = Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RemoteChip("Monitor Aus") { sendCommand("pc_action", JSONObject().put("command", "monitor_off")) }
                    RemoteChip("Sperren") { sendCommand("pc_action", JSONObject().put("command", "lock")) }
                    RemoteChip("Ruhezustand") { sendCommand("pc_action", JSONObject().put("command", "sleep")) }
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
        colors = ClickableSurfaceDefaults.colors(Color(0x661E293B), Color.White, Color.White, Color(0xFF020617)),
        border = ClickableSurfaceDefaults.border(Border(BorderStroke(1.dp, Color(0x33FFFFFF)), shape = RoundedCornerShape(999.dp))),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
    }
}
