// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private enum class DesktopRemoteTab(val label: String) {
    CONTROL("Control"),
    TOUCHPAD("Pointer"),
    APPS("Apps"),
    VITALS("Vitals"),
    TWEAKS("Tweaks"),
    SHELL("Shell"),
}

/**
 * Standalone Compose Desktop TV Remote controlling any `:8765` Companion or LAN TV endpoint.
 */
@Composable
fun DesktopTvRemoteView(
    initialHost: String = "",
    initialPort: Int = 8765,
    initialToken: String = "",
) {
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf(initialHost) }
    var port by remember { mutableStateOf(initialPort.toString()) }
    var token by remember { mutableStateOf(initialToken) }
    var pin by remember { mutableStateOf("") }
    var activeTab by remember { mutableStateOf(DesktopRemoteTab.CONTROL) }
    var status by remember { mutableStateOf("Disconnected") }
    var textDraft by remember { mutableStateOf("") }
    var shellCmd by remember { mutableStateOf("getprop ro.product.model") }
    var shellOut by remember { mutableStateOf("") }
    var vitalsJson by remember { mutableStateOf("{}") }
    var apps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }

    suspend fun apiCall(method: String, path: String, body: JSONObject? = null): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val targetPort = port.toIntOrNull() ?: 8765
            val url = URL("http://${host.trim()}:$targetPort$path")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 4_000
                readTimeout = 8_000
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer ${token.trim()}")
                if (body != null) {
                    doOutput = true
                    outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                }
            }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}: $raw")
            raw
        }
    }

    fun sendKey(key: String) {
        scope.launch {
            val res = apiCall("POST", "/api/v1/remote/key", JSONObject().put("key", key))
            status = if (res.isSuccess) "Sent $key" else res.exceptionOrNull()?.message ?: "Key error"
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text("TV Host / IP") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(value = port, onValueChange = { port = it }, label = { Text("Port") }, singleLine = true, modifier = Modifier.weight(0.35f))
            OutlinedTextField(value = pin, onValueChange = { pin = it.take(6) }, label = { Text("PIN") }, singleLine = true, modifier = Modifier.weight(0.4f))
            Button(onClick = {
                scope.launch {
                    val res = apiCall("POST", "/api/v1/pair", JSONObject().put("pin", pin.trim()).put("device_name", "Desktop Remote"))
                    res.onSuccess { raw ->
                        val tok = runCatching { JSONObject(raw).optString("token") }.getOrDefault("")
                        if (tok.isNotBlank()) { token = tok; status = "Paired successfully" }
                    }.onFailure { status = it.message ?: "Pair failed" }
                }
            }) { Text("Pair :8765") }
        }
        Text(status, fontSize = 11.sp, color = Color(0xFF94A3B8))

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DesktopRemoteTab.entries.forEach { tab ->
                if (activeTab == tab) Button(onClick = { activeTab = tab }) { Text(tab.label, fontSize = 11.sp) }
                else OutlinedButton(onClick = { activeTab = tab }) { Text(tab.label, fontSize = 11.sp) }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (activeTab) {
                DesktopRemoteTab.CONTROL -> Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    OutlinedButton(onClick = { sendKey("DPAD_UP") }) { Text("Up") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { sendKey("DPAD_LEFT") }) { Text("Left") }
                        Button(onClick = { sendKey("DPAD_CENTER") }) { Text("OK") }
                        OutlinedButton(onClick = { sendKey("DPAD_RIGHT") }) { Text("Right") }
                    }
                    OutlinedButton(onClick = { sendKey("DPAD_DOWN") }) { Text("Down") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { sendKey("BACK") }) { Text("Back") }
                        OutlinedButton(onClick = { sendKey("HOME") }) { Text("Home") }
                        OutlinedButton(onClick = { sendKey("VOLUME_DOWN") }) { Text("Vol-") }
                        OutlinedButton(onClick = { sendKey("MUTE") }) { Text("Mute") }
                        OutlinedButton(onClick = { sendKey("VOLUME_UP") }) { Text("Vol+") }
                        OutlinedButton(onClick = { sendKey("POWER") }) { Text("Power") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(value = textDraft, onValueChange = { textDraft = it }, label = { Text("Send text") }, singleLine = true, modifier = Modifier.weight(1f))
                        Button(onClick = {
                            val txt = textDraft.trim()
                            if (txt.isNotEmpty()) {
                                scope.launch {
                                    apiCall("POST", "/api/v1/remote/text", JSONObject().put("text", txt))
                                    textDraft = ""
                                }
                            }
                        }) { Text("Send") }
                    }
                }
                DesktopRemoteTab.TOUCHPAD -> Box(
                    modifier = Modifier.fillMaxWidth().height(220.dp)
                        .background(Color(0xFF1E293B), RoundedCornerShape(14.dp))
                        .pointerInput(host, port, token) {
                            detectTapGestures(onTap = {
                                scope.launch { apiCall("POST", "/api/v1/remote/pointer", JSONObject().put("x", 0.5).put("y", 0.5).put("click", true)) }
                            })
                        }
                        .pointerInput(host, port, token) {
                            detectDragGestures { change, drag ->
                                change.consume()
                                scope.launch {
                                    apiCall("POST", "/api/v1/remote/pointer", JSONObject().put("dx", drag.x.toInt()).put("dy", drag.y.toInt()).put("click", false))
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) { Text("Drag to move cursor • Tap to click", color = Color(0xFFCBD5E1), fontSize = 12.sp) }
                DesktopRemoteTab.APPS -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        scope.launch {
                            apiCall("GET", "/api/v1/apps").onSuccess { raw ->
                                val arr = JSONObject(raw).optJSONArray("apps") ?: JSONArray()
                                apps = (0 until arr.length()).mapNotNull { i ->
                                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                                    o.optString("label") to o.optString("package")
                                }
                            }
                        }
                    }) { Text("Refresh Apps") }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(apps) { (label, pkg) ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("$label ($pkg)", fontSize = 12.sp)
                                Button(onClick = {
                                    scope.launch { apiCall("POST", "/api/v1/apps/launch", JSONObject().put("package", pkg)) }
                                }) { Text("Launch", fontSize = 11.sp) }
                            }
                        }
                    }
                }
                DesktopRemoteTab.VITALS -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        scope.launch { apiCall("GET", "/api/v1/vitals").onSuccess { vitalsJson = it } }
                    }) { Text("Poll Vitals") }
                    Text(vitalsJson, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
                DesktopRemoteTab.TWEAKS -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { scope.launch { apiCall("POST", "/api/v1/tweaks", JSONObject().put("key", "clear_caches").put("value", "1")) } }) { Text("Trim Caches") }
                    OutlinedButton(onClick = { scope.launch { apiCall("POST", "/api/v1/tweaks", JSONObject().put("key", "animation_scale").put("value", "0.5")) } }) { Text("Anim 0.5x") }
                    OutlinedButton(onClick = { scope.launch { apiCall("POST", "/api/v1/tweaks", JSONObject().put("key", "private_dns").put("value", "dns.adguard-dns.com")) } }) { Text("AdGuard DNS") }
                }
                DesktopRemoteTab.SHELL -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(value = shellCmd, onValueChange = { shellCmd = it }, label = { Text("ADB Shell Command") }, singleLine = true, modifier = Modifier.weight(1f))
                        Button(onClick = {
                            scope.launch {
                                apiCall("POST", "/api/v1/shell", JSONObject().put("command", shellCmd)).onSuccess {
                                    shellOut = JSONObject(it).optString("output", it)
                                }.onFailure { shellOut = it.message.orEmpty() }
                            }
                        }) { Text("Run") }
                    }
                    Text(shellOut, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                }
            }
        }
    }
}
