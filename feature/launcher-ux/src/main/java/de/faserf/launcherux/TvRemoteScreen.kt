package de.faserf.launcherux

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.M3ExpressiveTokens
import kotlinx.coroutines.launch
import org.json.JSONObject

private data class ProcRow(val pkg: String, val label: String, val rssMb: Double)

/**
 * Built-in Virtual App: Tellyscope-style TV Companion (`virtual.faserf.tvremote`) for Phone -> TV.
 * Primary transport: direct LAN/Tailscale WebSocket (`_faserf-tv._tcp.`, < 5ms).
 * Seamless fallback: MQTT bridge when off-LAN.
 */
@Composable
fun TvRemoteScreen(
    configStore: EcosystemConfigStore,
    onSendRemote: (JSONObject) -> Boolean,
    onSendMedia: (JSONObject) -> Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cfg = configStore.current
    val haptics = LocalHapticFeedback.current
    val client = remember(context) { TvCompanionClient(context) }
    val tvs by client.discoveredTvs.collectAsState()
    val wsConnected by client.connected.collectAsState()
    val vitals by client.vitals.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) } // 0=Remote, 1=Processes, 2=Tweaks
    var textInput by remember { mutableStateOf("") }
    var pinInput by remember { mutableStateOf("") }
    var selectedTv by remember { mutableStateOf<DiscoveredTv?>(null) }
    var procs by remember { mutableStateOf<List<ProcRow>>(emptyList()) }
    var status by remember { mutableStateOf("Searching TVs on network…") }

    DisposableEffect(client) {
        client.startDiscovery()
        onDispose {
            client.stopDiscovery()
            client.disconnect()
        }
    }

    LaunchedEffect(tvs) {
        if (selectedTv == null && tvs.isNotEmpty()) {
            val tv = tvs.first()
            selectedTv = tv
            val saved = client.savedTokenFor(tv.baseUrl)
            if (saved.isNotBlank()) {
                client.connect(tv.baseUrl, saved)
                status = "Connecting to ${tv.name}…"
            } else {
                status = "Found ${tv.name} — enter 6-digit PIN"
            }
        }
    }

    LaunchedEffect(wsConnected, selectedTv) {
        if (wsConnected) status = "Direct WS · ${selectedTv?.name ?: "TV"}"
    }

    fun fireRemote(cmd: String, extra: JSONObject.() -> Unit = {}) {
        if (cfg.phoneRemoteHaptics) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (wsConnected && extra == {} && client.sendKey(cmd)) return
        val ok = onSendRemote(JSONObject().put("command", cmd).apply(extra))
        status = if (ok) "MQTT: $cmd" else "Offline — pair TV on LAN"
    }

    fun fireMedia(action: String) {
        if (cfg.phoneRemoteHaptics) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (wsConnected) {
            val key = when (action) {
                "volume_up" -> "VOLUME_UP"
                "volume_down" -> "VOLUME_DOWN"
                "mute" -> "MUTE"
                "play_pause" -> "MEDIA_PLAY_PAUSE"
                "next" -> "MEDIA_NEXT"
                "previous" -> "MEDIA_PREVIOUS"
                else -> ""
            }
            if (key.isNotEmpty() && client.sendKey(key)) return
        }
        val ok = onSendMedia(JSONObject().put("action", action))
        status = if (ok) "Media: $action" else "Offline — pair TV on LAN"
    }

    fun refreshProcs() {
        scope.launch {
            val arr = client.fetchProcesses()
            procs = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                ProcRow(o.optString("package"), o.optString("label"), o.optDouble("rss_mb", 0.0))
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(M3ExpressiveTokens.SurfaceContainerLow, M3ExpressiveTokens.SurfaceBase)))
            .statusBarsPadding()
            .displayCutoutPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            RemoteCircleIcon(Icons.Default.Close, "Close", onBack)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("TV Companion", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(status, color = if (wsConnected) Color(0xFF34D399) else M3ExpressiveTokens.AccentPrimary, fontSize = 11.sp)
            }
            RemoteCircleIcon(Icons.Default.PowerSettingsNew, "Power") { fireRemote("POWER") }
        }

        // Pairing banner when TV discovered but not paired yet
        if (!wsConnected && selectedTv != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(M3ExpressiveTokens.GlassFillStrong)
                    .border(1.dp, M3ExpressiveTokens.GlassHairline, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.weight(1f)) {
                    if (pinInput.isEmpty()) Text("6-digit PIN from TV", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp)
                    BasicTextField(
                        value = pinInput,
                        onValueChange = { if (it.length <= 6) pinInput = it },
                        singleLine = true,
                        cursorBrush = SolidColor(M3ExpressiveTokens.AccentPrimary),
                        textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(M3ExpressiveTokens.AccentPrimary)
                        .clickable {
                            val tv = selectedTv ?: return@clickable
                            scope.launch {
                                client.pair(tv.baseUrl, pinInput, Build.MODEL)
                                    .onSuccess { status = "Paired!"; pinInput = "" }
                                    .onFailure { status = it.message ?: "Pairing failed" }
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("Pair", color = M3ExpressiveTokens.SurfaceBase, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Compact tabs: Remote | Processes | Tweaks
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Remote", "Processes", "Tweaks").forEachIndexed { idx, label ->
                val active = selectedTab == idx
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (active) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.GlassFillStrong)
                        .clickable {
                            selectedTab = idx
                            if (idx == 1 && wsConnected) refreshProcs()
                        }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, color = if (active) M3ExpressiveTokens.SurfaceBase else Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        when (selectedTab) {
            0 -> {
                vitals?.let { v ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        Text("CPU ${v.optInt("cpu_percent")}%", color = Color(0xFF94A3B8), fontSize = 11.sp)
                        Text("RAM ${v.optInt("ram_used_pct")}%", color = Color(0xFF94A3B8), fontSize = 11.sp)
                        Text("Free ${v.optDouble("storage_free_gb")} GB", color = Color(0xFF94A3B8), fontSize = 11.sp)
                    }
                }
                Box(
                    modifier = Modifier
                        .size(214.dp)
                        .clip(CircleShape)
                        .background(M3ExpressiveTokens.GlassFill)
                        .border(1.dp, M3ExpressiveTokens.GlassHairlineStrong, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.align(Alignment.TopCenter).padding(top = 14.dp).clickable { fireRemote("DPAD_UP") }) {
                        Icon(Icons.Default.KeyboardArrowUp, "Up", tint = Color.White, modifier = Modifier.size(34.dp))
                    }
                    Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp).clickable { fireRemote("DPAD_DOWN") }) {
                        Icon(Icons.Default.KeyboardArrowDown, "Down", tint = Color.White, modifier = Modifier.size(34.dp))
                    }
                    Box(Modifier.align(Alignment.CenterStart).padding(start = 14.dp).clickable { fireRemote("DPAD_LEFT") }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Left", tint = Color.White, modifier = Modifier.size(34.dp))
                    }
                    Box(Modifier.align(Alignment.CenterEnd).padding(end = 14.dp).clickable { fireRemote("DPAD_RIGHT") }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Right", tint = Color.White, modifier = Modifier.size(34.dp))
                    }
                    Box(
                        modifier = Modifier.size(76.dp).clip(CircleShape).background(M3ExpressiveTokens.AccentPrimary).clickable { fireRemote("DPAD_CENTER") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("OK", color = M3ExpressiveTokens.SurfaceBase, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        RemoteCircleIcon(Icons.AutoMirrored.Filled.ArrowBack, "Back") { fireRemote("BACK") }
                        RemoteCircleIcon(Icons.Default.Home, "Home") { fireRemote("HOME") }
                        RemoteCircleIcon(Icons.Default.Menu, "Menu") { fireRemote("MENU") }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        RemoteCircleIcon(Icons.AutoMirrored.Filled.VolumeDown, "Vol -") { fireMedia("volume_down") }
                        RemoteCircleIcon(Icons.AutoMirrored.Filled.VolumeOff, "Mute") { fireMedia("mute") }
                        RemoteCircleIcon(Icons.AutoMirrored.Filled.VolumeUp, "Vol +") { fireMedia("volume_up") }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        RemoteCircleIcon(Icons.Default.SkipPrevious, "Prev") { fireMedia("previous") }
                        RemoteCircleIcon(Icons.Default.PlayArrow, "Play/Pause") { fireMedia("play_pause") }
                        RemoteCircleIcon(Icons.Default.SkipNext, "Next") { fireMedia("next") }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(M3ExpressiveTokens.RadiusPill))
                        .background(M3ExpressiveTokens.GlassFillStrong).border(1.dp, M3ExpressiveTokens.GlassHairline, RoundedCornerShape(M3ExpressiveTokens.RadiusPill))
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.weight(1f)) {
                        if (textInput.isEmpty()) Text("Type text to TV…", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 13.sp)
                        BasicTextField(value = textInput, onValueChange = { textInput = it }, singleLine = true, cursorBrush = SolidColor(M3ExpressiveTokens.AccentPrimary), textStyle = TextStyle(color = Color.White, fontSize = 13.sp), modifier = Modifier.fillMaxWidth())
                    }
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(M3ExpressiveTokens.AccentPrimary).clickable {
                            val v = textInput.trim()
                            if (v.isNotEmpty()) {
                                if (!(wsConnected && client.sendText(v))) fireRemote("INPUT_TEXT") { put("text", v) }
                                textInput = ""
                            }
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = M3ExpressiveTokens.SurfaceBase, modifier = Modifier.size(16.dp))
                    }
                }
            }
            1 -> LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(procs, key = { it.pkg }) { p ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(M3ExpressiveTokens.GlassFillStrong).padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(p.label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text("${p.pkg} · ${p.rssMb} MB", color = Color(0xFF94A3B8), fontSize = 11.sp)
                        }
                        Box(
                            Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0x44FB7185)).clickable {
                                scope.launch { client.stopProcess(p.pkg); refreshProcs() }
                            }.padding(horizontal = 10.dp, vertical = 6.dp),
                        ) { Text("Stop", color = Color(0xFFFECDD3), fontSize = 11.sp, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
            else -> Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TweakActionCard("Ad-Block Private DNS", "Enable dns.adguard-dns.com") {
                    scope.launch { status = if (client.applyTweak("private_dns", "dns.adguard-dns.com")) "Ad-Block DNS enabled" else "Failed" }
                }
                TweakActionCard("Faster Animations (0.5×)", "Snappy UI without breaking animations") {
                    scope.launch { status = if (client.applyTweak("animation_scale", "0.5")) "Animations set to 0.5×" else "Failed" }
                }
                TweakActionCard("Trim App Caches", "Free storage space on TV") {
                    scope.launch { status = if (client.applyTweak("clear_caches", "")) "Caches trimmed" else "Failed" }
                }
                selectedTv?.let { tv ->
                    Text("Browser Web-App: ${tv.baseUrl}", color = Color(0xFF7DD3FC), fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
    }
}

@Composable
private fun TweakActionCard(title: String, sub: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(M3ExpressiveTokens.GlassFillStrong)
            .border(1.dp, M3ExpressiveTokens.GlassHairline, RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(title, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            Text(sub, color = Color(0xFF94A3B8), fontSize = 11.sp)
        }
        Text("Run", color = M3ExpressiveTokens.AccentPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun RemoteCircleIcon(icon: ImageVector, desc: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier.size(48.dp).clip(CircleShape).background(M3ExpressiveTokens.GlassFillStrong)
            .border(1.dp, M3ExpressiveTokens.GlassHairline, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, desc, tint = Color.White, modifier = Modifier.size(21.dp)) }
}
