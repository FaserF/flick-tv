// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.tvremote.pc

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.remotecontrol.RemoteDeviceEndpoint

internal object PcRemotePalette {
    val Background = Color(0xFF0A0F1A)
    val Surface = Color(0xFF121A2B)
    val SurfaceAlt = Color(0xFF192338)
    val Border = Color(0xFF283652)
    val FocusBorder = Color(0xFF38BDF8)
    val Accent = Color(0xFF0EA5E9)
    val Emerald = Color(0xFF10B981)
    val Amber = Color(0xFFF59E0B)
    val Danger = Color(0xFFEF4444)
    val TextPrimary = Color(0xFFF1F5F9)
    val TextSecondary = Color(0xFF94A3B8)
    val ConsoleBg = Color(0xFF060A12)
}

@Composable
internal fun PcRemoteCard(
    modifier: Modifier = Modifier,
    accent: Color = PcRemotePalette.Border,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(PcRemotePalette.Surface)
            .border(1.dp, accent, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
internal fun PcRemoteButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isTv: Boolean = false,
    enabled: Boolean = true,
    containerColor: Color = PcRemotePalette.SurfaceAlt,
    accentBorder: Color = PcRemotePalette.Border,
    contentColor: Color = PcRemotePalette.TextPrimary,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    val borderColor = when {
        focused -> PcRemotePalette.FocusBorder
        else -> accentBorder
    }
    Surface(
        modifier = modifier
            .heightIn(min = if (isTv) 48.dp else 40.dp)
            .clip(shape)
            .onFocusChanged { focused = it.isFocused }
            .focusable(enabled = enabled)
            .clickable(enabled = enabled, onClick = onClick),
        shape = shape,
        color = if (enabled) containerColor else containerColor.copy(alpha = 0.45f),
        border = BorderStroke(if (focused) 2.dp else 1.dp, borderColor),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = if (isTv) 16.dp else 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                color = if (enabled) contentColor else PcRemotePalette.TextSecondary,
                fontSize = if (isTv) 15.sp else 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
internal fun PcRemoteBadge(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.18f))
            .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(text = text, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun PcRemoteBannerView(
    banner: PcRemoteBanner,
    isTv: Boolean,
    onDismiss: () -> Unit,
    onRepair: () -> Unit,
) {
    val accent = when (banner.severity) {
        BannerSeverity.INFO -> PcRemotePalette.Accent
        BannerSeverity.WARNING -> PcRemotePalette.Amber
        BannerSeverity.ERROR -> PcRemotePalette.Danger
    }
    PcRemoteCard(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        accent = accent,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = banner.title,
                    color = accent,
                    fontSize = if (isTv) 15.sp else 13.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = banner.message,
                    color = PcRemotePalette.TextPrimary,
                    fontSize = if (isTv) 14.sp else 12.sp,
                )
            }
            Spacer(Modifier.width(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (banner.isUnauthorized) {
                    PcRemoteButton(
                        text = "Re-pair",
                        isTv = isTv,
                        onClick = onRepair,
                        containerColor = PcRemotePalette.Accent.copy(alpha = 0.22f),
                        accentBorder = PcRemotePalette.Accent,
                    )
                }
                PcRemoteButton(text = "Dismiss", isTv = isTv, onClick = onDismiss)
            }
        }
    }
}

@Composable
internal fun PcRemotePairingDialog(
    initialHost: String,
    initialEndpoint: PairedPcEndpoint?,
    pairingInProgress: Boolean,
    pairingStatus: String,
    onDismiss: () -> Unit,
    onPair: (host: String, port: Int, mcpPort: Int, name: String, useTls: Boolean, pin: String) -> Unit,
) {
    var name by remember(initialEndpoint) { mutableStateOf(initialEndpoint?.deviceName.orEmpty()) }
    var host by remember(initialEndpoint, initialHost) {
        mutableStateOf(initialHost.ifBlank { initialEndpoint?.host.orEmpty() })
    }
    var portText by remember(initialEndpoint) {
        mutableStateOf((initialEndpoint?.port ?: RemoteDeviceEndpoint.DEFAULT_PORT).toString())
    }
    var mcpPortText by remember(initialEndpoint) {
        mutableStateOf((initialEndpoint?.mcpPort ?: RemoteDeviceEndpoint.DEFAULT_MCP_PORT).toString())
    }
    var useTls by remember(initialEndpoint) { mutableStateOf(initialEndpoint?.useTls ?: false) }
    var pin by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PcRemotePalette.Surface,
        title = {
            Text("Pair Windows PC", color = PcRemotePalette.TextPrimary, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Enter the host address and 6-digit PIN shown by the Companion v2 app.",
                    color = PcRemotePalette.TextSecondary,
                    fontSize = 12.sp,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Display name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("Host or IP (e.g. pc-name.local)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it.filter(Char::isDigit).take(5) },
                        label = { Text("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = mcpPortText,
                        onValueChange = { mcpPortText = it.filter(Char::isDigit).take(5) },
                        label = { Text("MCP Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = useTls, onCheckedChange = { useTls = it })
                    Text("Use HTTPS / WSS (TLS)", color = PcRemotePalette.TextPrimary, fontSize = 13.sp)
                }
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it.filter(Char::isDigit).take(6) },
                    label = { Text("6-digit Pairing PIN") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (pairingStatus.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(pairingStatus, color = PcRemotePalette.Accent, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !pairingInProgress && host.isNotBlank() && pin.length >= 4,
                onClick = {
                    val port = portText.toIntOrNull() ?: RemoteDeviceEndpoint.DEFAULT_PORT
                    val mcpPort = mcpPortText.toIntOrNull() ?: RemoteDeviceEndpoint.DEFAULT_MCP_PORT
                    onPair(host, port, mcpPort, name, useTls, pin)
                },
            ) {
                Text(if (pairingInProgress) "Pairing..." else "Pair")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
