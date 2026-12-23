// SPDX-License-Identifier: MIT
package de.faserf.feature.privatedns

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.privatedns.DnsProviderProfile
import de.faserf.privatedns.PrivateDnsApplyResult
import de.faserf.privatedns.PrivateDnsController
import de.faserf.privatedns.PrivateDnsElevationTier
import de.faserf.privatedns.PrivateDnsMode

/** Adaptive Phone + TV Private DNS manager (full `karasevm/PrivateDNSAndroid` parity). */
@Composable
fun PrivateDnsScreen(
    modifier: Modifier = Modifier,
    defaultCustomHostname: String = "",
) {
    val context = LocalContext.current
    val controller = remember { PrivateDnsController.create(context) }
    var state by remember { mutableStateOf(controller.currentState()) }
    var providers by remember { mutableStateOf(controller.store.loadProviders()) }
    var rules by remember { mutableStateOf(controller.store.loadRules()) }
    var newName by remember { mutableStateOf("") }
    var newHost by remember { mutableStateOf(defaultCustomHostname) }
    var statusMsg by remember { mutableStateOf("") }

    fun applyResult(res: PrivateDnsApplyResult) {
        when (res) {
            is PrivateDnsApplyResult.Success -> {
                state = res.state
                statusMsg = res.state.displayLabel()
            }
            is PrivateDnsApplyResult.ElevationRequired -> {
                statusMsg = res.adbGrantCommand
                Toast.makeText(context, res.reason, Toast.LENGTH_LONG).show()
            }
            is PrivateDnsApplyResult.Failure -> {
                statusMsg = res.error
                Toast.makeText(context, res.error, Toast.LENGTH_SHORT).show()
            }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0B1221))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF151F33)),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Dns, contentDescription = null, tint = Color(0xFF38BDF8))
                        Text(
                            text = stringResource(R.string.pdns_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                    }
                    Text(
                        text = "${state.displayLabel()} • ${state.elevationTier.name}",
                        color = Color(0xFFCBD5E1),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (statusMsg.isNotBlank()) {
                        Text(text = statusMsg, color = Color(0xFF38BDF8), style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { applyResult(controller.setMode(PrivateDnsMode.OFF)) }) {
                            Text(stringResource(R.string.pdns_mode_off))
                        }
                        OutlinedButton(onClick = { applyResult(controller.setMode(PrivateDnsMode.OPPORTUNISTIC)) }) {
                            Text(stringResource(R.string.pdns_mode_auto))
                        }
                        Button(onClick = { applyResult(controller.cycleNext()) }) {
                            Text(stringResource(R.string.pdns_cycle_next))
                        }
                    }
                    if (state.elevationTier == PrivateDnsElevationTier.UNPRIVILEGED) {
                        Text(
                            text = stringResource(R.string.pdns_elevation_needed),
                            color = Color(0xFFFBBF24),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("adb", controller.adbGrantCommand()))
                                Toast.makeText(context, "Copied ADB command", Toast.LENGTH_SHORT).show()
                            },
                        ) {
                            Text(stringResource(R.string.pdns_copy_adb))
                        }
                    }
                }
            }
        }

        items(providers, key = { it.id }) { profile ->
            val isActive = state.mode == PrivateDnsMode.HOSTNAME &&
                state.hostname.equals(profile.hostname, ignoreCase = true)
            Card(
                colors = CardDefaults.cardColors(containerColor = if (isActive) Color(0xFF163547) else Color(0xFF151F33)),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(profile.name, color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text(profile.hostname, color = Color(0xFF94A3B8), style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(
                        checked = profile.includeInCycle,
                        onCheckedChange = { checked ->
                            controller.store.upsertProvider(profile.copy(includeInCycle = checked))
                            providers = controller.store.loadProviders()
                        },
                    )
                    OutlinedButton(onClick = { applyResult(controller.setMode(PrivateDnsMode.HOSTNAME, profile.hostname)) }) {
                        Text(if (isActive) "Active" else "Use")
                    }
                    if (!profile.isBuiltIn) {
                        IconButton(
                            onClick = {
                                controller.store.removeProvider(profile.id)
                                providers = controller.store.loadProviders()
                            },
                        ) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = Color(0xFFF87171))
                        }
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF151F33)),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.pdns_add_provider), color = Color.White, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text(stringResource(R.string.pdns_provider_name)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = newHost,
                        onValueChange = { newHost = it },
                        label = { Text(stringResource(R.string.pdns_provider_host)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Button(
                        enabled = DnsProviderProfile.isValidHostname(newHost),
                        onClick = {
                            val cleanHost = newHost.trim().lowercase()
                            val cleanName = newName.trim().ifBlank { cleanHost }
                            controller.store.upsertProvider(
                                DnsProviderProfile(
                                    id = "custom_${System.currentTimeMillis()}",
                                    name = cleanName,
                                    hostname = cleanHost,
                                    isBuiltIn = false,
                                    includeInCycle = true,
                                ),
                            )
                            providers = controller.store.loadProviders()
                            newName = ""
                            newHost = ""
                        },
                    ) {
                        Text(stringResource(R.string.pdns_save))
                    }
                }
            }
        }

        if (rules.isNotEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.pdns_auto_rules),
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            items(rules, key = { it.id }) { rule ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF151F33)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(rule.label, color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${rule.condition.name} ${rule.ssidPattern} -> ${rule.targetMode.settingValue}",
                                color = Color(0xFF94A3B8),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Switch(
                            checked = rule.enabled,
                            onCheckedChange = { checked ->
                                val updated = rules.map { if (it.id == rule.id) it.copy(enabled = checked) else it }
                                controller.store.saveRules(updated)
                                rules = updated
                            },
                        )
                    }
                }
            }
        }
    }
}
