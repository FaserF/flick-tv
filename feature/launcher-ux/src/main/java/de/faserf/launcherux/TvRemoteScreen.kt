package de.faserf.launcherux

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.M3ExpressiveTokens
import org.json.JSONObject

/**
 * Built-in Virtual App: TV Remote (`virtual.faserf.tvremote`) for Phone -> TV control via MQTT.
 */
@Composable
fun TvRemoteScreen(
    configStore: EcosystemConfigStore,
    onSendRemote: (JSONObject) -> Boolean,
    onSendMedia: (JSONObject) -> Boolean,
    onBack: () -> Unit,
) {
    val cfg = configStore.current
    val haptics = LocalHapticFeedback.current
    var textInput by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(if (cfg.pairedTvDeviceId.isNotBlank()) "Target: ${cfg.pairedTvDeviceId}" else "Set paired TV device ID in Settings") }

    fun fireRemote(cmd: String, extra: JSONObject.() -> Unit = {}) {
        if (cfg.phoneRemoteHaptics) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val ok = onSendRemote(JSONObject().put("command", cmd).apply(extra))
        status = if (ok) "Sent: $cmd" else "MQTT offline or TV ID missing"
    }

    fun fireMedia(action: String) {
        if (cfg.phoneRemoteHaptics) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val ok = onSendMedia(JSONObject().put("action", action))
        status = if (ok) "Media: $action" else "MQTT offline or TV ID missing"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(M3ExpressiveTokens.SurfaceContainerLow, M3ExpressiveTokens.SurfaceBase)))
            .statusBarsPadding()
            .displayCutoutPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Header
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            RemoteCircleIcon(Icons.Default.Close, "Close", onBack)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("TV Remote", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(status, color = M3ExpressiveTokens.AccentPrimary, fontSize = 11.sp)
            }
            RemoteCircleIcon(Icons.Default.PowerSettingsNew, "Power") { fireRemote("TURN_OFF") }
        }

        // Glass D-Pad
        Box(
            modifier = Modifier
                .size(230.dp)
                .clip(CircleShape)
                .background(M3ExpressiveTokens.GlassFill)
                .border(1.dp, M3ExpressiveTokens.GlassHairlineStrong, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.align(Alignment.TopCenter).padding(top = 18.dp).clickable { fireRemote("DPAD_UP") }) {
                Icon(Icons.Default.KeyboardArrowUp, "Up", tint = Color.White, modifier = Modifier.size(34.dp))
            }
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp).clickable { fireRemote("DPAD_DOWN") }) {
                Icon(Icons.Default.KeyboardArrowDown, "Down", tint = Color.White, modifier = Modifier.size(34.dp))
            }
            Box(Modifier.align(Alignment.CenterStart).padding(start = 18.dp).clickable { fireRemote("DPAD_LEFT") }) {
                Icon(Icons.Default.KeyboardArrowLeft, "Left", tint = Color.White, modifier = Modifier.size(34.dp))
            }
            Box(Modifier.align(Alignment.CenterEnd).padding(end = 18.dp).clickable { fireRemote("DPAD_RIGHT") }) {
                Icon(Icons.Default.KeyboardArrowRight, "Right", tint = Color.White, modifier = Modifier.size(34.dp))
            }
            Box(
                modifier = Modifier
                    .size(82.dp)
                    .clip(CircleShape)
                    .background(M3ExpressiveTokens.AccentPrimary)
                    .clickable { fireRemote("DPAD_CENTER") },
                contentAlignment = Alignment.Center,
            ) {
                Text("OK", color = M3ExpressiveTokens.SurfaceBase, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }

        // Nav + Volume + Media rows
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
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

        // Send Text or URL to TV
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(M3ExpressiveTokens.RadiusPill))
                .background(M3ExpressiveTokens.GlassFillStrong)
                .border(1.dp, M3ExpressiveTokens.GlassHairline, RoundedCornerShape(M3ExpressiveTokens.RadiusPill))
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.weight(1f)) {
                if (textInput.isEmpty()) Text("Type text or paste URL to TV…", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 13.sp)
                BasicTextField(
                    value = textInput,
                    onValueChange = { textInput = it },
                    singleLine = true,
                    cursorBrush = SolidColor(M3ExpressiveTokens.AccentPrimary),
                    textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(M3ExpressiveTokens.AccentPrimary)
                    .clickable {
                        val v = textInput.trim()
                        if (v.isNotEmpty()) {
                            if (v.startsWith("http")) fireRemote("OPEN_URL") { put("url", v) }
                            else fireRemote("INPUT_TEXT") { put("text", v) }
                            textInput = ""
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Send, "Send", tint = M3ExpressiveTokens.SurfaceBase, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun RemoteCircleIcon(icon: ImageVector, desc: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(50.dp)
            .clip(CircleShape)
            .background(M3ExpressiveTokens.GlassFillStrong)
            .border(1.dp, M3ExpressiveTokens.GlassHairline, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, desc, tint = Color.White, modifier = Modifier.size(22.dp))
    }
}
