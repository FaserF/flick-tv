// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hermesjarvis.phonelink

import de.faserf.hermesjarvis.R

import androidx.compose.ui.res.stringResource

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.hamqtt.LauncherAccessibilityService
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.phonelink.MediaProjectionConsentActivity
import de.faserf.hamqtt.phonelink.PhoneLinkConfigStore
import de.faserf.hamqtt.phonelink.PhoneLinkEventBus
import de.faserf.hamqtt.phonelink.PhoneLinkMediaAndFiles
import de.faserf.hamqtt.phonelink.PhoneLinkScreenStreamer
import de.faserf.hamqtt.phonelink.PhoneLinkService

/**
 * Native Android Phone Link control & diagnostics screen:
 * live Dual-Path transport status, 6-digit Windows pairing PIN, permission shortcuts,
 * high-FPS MediaProjection trigger, Ad-Silence muted packages, cache cleanup, and debug log.
 */
@Composable
fun PhoneLinkCompanionScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val config = remember(context) { PhoneLinkConfigStore(context) }
    val status by PhoneLinkEventBus.status.collectAsState()
    var mutedInput by remember { mutableStateOf(config.mutedPackages.joinToString(", ")) }
    var feedback by remember { mutableStateOf("") }
    var logEntries by remember { mutableStateOf<List<String>>(emptyList()) }

    fun refreshLogs() {
        val arr = PhoneLinkEventBus.getLogs(40)
        logEntries = (0 until arr.length()).mapNotNull { idx ->
            val o = arr.optJSONObject(idx) ?: return@mapNotNull null
            "[${o.optString("ts")}] ${o.optString("type")}: ${o.optString("summary")}"
        }
    }

    LaunchedEffect(Unit) {
        PhoneLinkService.start(context)
        config.getOrRotatePin()
        refreshLogs()
    }

    Column(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(stringResource(R.string.pl_phone_link_remote), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    "LAN :${if (status.lanServerPort > 0) status.lanServerPort else "off"} · Hub ${if (status.hubConnected) "Connected" else "Standby"} · Stream ${status.streamMode}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedButton(onClick = onBack) { Text(stringResource(R.string.pl_back)) }
        }

        Surface(tonalElevation = 2.dp, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Pairing PIN: ${status.pairingPin.ifBlank { "------" }}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Device ID: ${config.deviceId}", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val pin = config.getOrRotatePin(forceRotate = true)
                        feedback = "Rotated PIN: $pin"
                    }) { Text(stringResource(R.string.pl_new_pin)) }
                    OutlinedButton(onClick = {
                        MediaProjectionConsentActivity.launch(context)
                        feedback = "Prompted high-FPS screen capture"
                    }) { Text(if (PhoneLinkScreenStreamer.hasMediaProjection()) "Screen Ready" else "Enable Screen") }
                    OutlinedButton(onClick = {
                        val freed = PhoneLinkMediaAndFiles.executeCacheCleanup(context).optLong("freed_bytes", 0L)
                        feedback = "Freed ${freed / 1024} KB cache"
                    }) { Text(stringResource(R.string.pl_clean_cache)) }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text(if (LauncherNotificationListenerService.instance != null) "Notifs OK" else "Grant Notifs") }
            OutlinedButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text(if (LauncherAccessibilityService.instance != null) "A11y OK" else "Grant A11y") }
            OutlinedButton(onClick = { refreshLogs() }) { Text(stringResource(R.string.pl_refresh_log)) }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = mutedInput,
                onValueChange = { mutedInput = it },
                label = { Text(stringResource(R.string.pl_muted_packages_ad_silence)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = {
                val parsed = mutedInput.split(',').map { it.trim() }.filter { it.isNotBlank() }.toSet()
                config.mutedPackages = parsed
                feedback = "Saved ${parsed.size} muted package(s)"
            }) { Text(stringResource(R.string.pl_save)) }
        }

        if (feedback.isNotBlank()) {
            Text(feedback, style = MaterialTheme.typography.bodySmall)
        }

        Text(stringResource(R.string.pl_recent_rpc_event_log), fontWeight = FontWeight.SemiBold)
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(logEntries) { line ->
                Text(line, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
