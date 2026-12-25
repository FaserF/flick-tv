// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.flick.tv.phone.smartspace.DeviceSystemSignals
import app.flick.tv.phone.smartspace.SmartSpaceCopy

/**
 * Compact Device, Battery, Bluetooth & Quick-Toggle monitor card inside Discover+.
 */
@Composable
internal fun DiscoverDeviceMonitorCard(
    signals: DeviceSystemSignals,
    german: Boolean,
    onToggleFlashlight: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = cs.surfaceContainerHigh.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.25f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = RoundedCornerShape(14.dp), color = cs.surfaceContainerHighest, modifier = Modifier.weight(1f)) {
                    Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.BatteryChargingFull, null, tint = cs.primary, modifier = Modifier.size(18.dp))
                        Column {
                            Text(
                                text = if (signals.batteryPct >= 0) "${signals.batteryPct}%${if (signals.isCharging) " ⚡" else ""}" else "—",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            val sub = buildList {
                                if (signals.batteryTempC > 0f) add("${"%.1f".format(signals.batteryTempC)}°C")
                                if (signals.chargeRemainingMin > 0) add("~${signals.chargeRemainingMin}m")
                            }.joinToString(" · ")
                            if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                        }
                    }
                }
                if (signals.storageFreeGb >= 0) {
                    Surface(shape = RoundedCornerShape(14.dp), color = cs.surfaceContainerHighest, modifier = Modifier.weight(1f)) {
                        Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Storage, null, tint = cs.primary, modifier = Modifier.size(18.dp))
                            Column {
                                Text("${signals.storageFreeGb} GB", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                Text(if (german) "Freier Speicher" else "Free storage", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            if (signals.bluetoothDevices.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    signals.bluetoothDevices.forEach { bt ->
                        Surface(shape = RoundedCornerShape(999.dp), color = cs.primaryContainer.copy(alpha = 0.65f)) {
                            Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Icon(Icons.Rounded.Bluetooth, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(14.dp))
                                Text(SmartSpaceCopy.btConnected(bt.name, bt.batteryPct), style = MaterialTheme.typography.labelSmall, color = cs.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = signals.flashlightOn,
                    onClick = onToggleFlashlight,
                    leadingIcon = { Icon(if (signals.flashlightOn) Icons.Rounded.FlashlightOn else Icons.Rounded.FlashlightOff, null, modifier = Modifier.size(16.dp)) },
                    label = { Text(if (german) "Lampe" else "Torch") },
                )
                FilterChip(
                    selected = signals.dndActive,
                    onClick = {
                        runCatching { ctx.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            .onFailure { Toast.makeText(ctx, if (german) "Toneinstellungen nicht verfügbar" else "Sound settings unavailable", Toast.LENGTH_SHORT).show() }
                    },
                    leadingIcon = { Icon(Icons.Rounded.DoNotDisturbOn, null, modifier = Modifier.size(16.dp)) },
                    label = { Text(if (german) "Nicht stören" else "DND") },
                )
                FilterChip(
                    selected = false,
                    onClick = {
                        runCatching { ctx.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            .onFailure { Toast.makeText(ctx, if (german) "Systemeinstellungen nicht verfügbar" else "System settings unavailable", Toast.LENGTH_SHORT).show() }
                    },
                    leadingIcon = { Icon(Icons.Rounded.Settings, null, modifier = Modifier.size(16.dp)) },
                    label = { Text(if (german) "System" else "System") },
                )
            }
        }
    }
}
