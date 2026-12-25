// SPDX-License-Identifier: MIT
package de.faserf.feature.privatedns

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.designsystem.components.FaserfEmptyStateCard
import de.faserf.privatedns.AndroidPrivateDnsBackend
import de.faserf.privatedns.DnsAutoRule
import de.faserf.privatedns.DnsProviderProfile
import de.faserf.privatedns.PrivateDnsApplyResult
import de.faserf.privatedns.PrivateDnsController
import de.faserf.privatedns.PrivateDnsElevationTier
import de.faserf.privatedns.PrivateDnsMode
import org.json.JSONObject

/** Adaptive Phone + TV Private DNS manager (full `karasevm/PrivateDNSAndroid` parity). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrivateDnsScreen(
    modifier: Modifier = Modifier,
    defaultCustomHostname: String = "",
) {
    val context = LocalContext.current
    val backend = remember { AndroidPrivateDnsBackend(context) }
    val controller = remember { PrivateDnsController.create(context) }
    val tileController = remember { PrivateDnsTileController(controller, SharedPrefsPrivateDnsTilePrefs(context)) }
    var state by remember { mutableStateOf(controller.currentState()) }
    var providers by remember { mutableStateOf(controller.store.loadProviders()) }
    var rules by remember { mutableStateOf(controller.store.loadRules()) }
    var newName by remember { mutableStateOf("") }
    var newHost by remember { mutableStateOf(defaultCustomHostname) }
    var statusMsg by remember { mutableStateOf("") }
    var showRuleDialog by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<DnsAutoRule?>(null) }

    fun applyResult(res: PrivateDnsApplyResult) {
        if (res is PrivateDnsApplyResult.Success) {
            PrivateDnsTileService.requestUpdate(context)
        }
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

    if (showRuleDialog) {
        PrivateDnsRuleDialog(
            existingRule = editingRule,
            providers = providers,
            onDismiss = {
                showRuleDialog = false
                editingRule = null
            },
            onSave = { saved ->
                val updated = if (rules.any { it.id == saved.id }) {
                    rules.map { if (it.id == saved.id) saved else it }
                } else {
                    rules + saved
                }
                controller.store.saveRules(updated)
                rules = updated
                showRuleDialog = false
                editingRule = null
            },
            onDelete = { doomed ->
                val updated = rules.filterNot { it.id == doomed.id }
                controller.store.saveRules(updated)
                rules = updated
                showRuleDialog = false
                editingRule = null
            },
        )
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
                border = dnsCardBorder(),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Dns, contentDescription = null, tint = Color(0xFF38BDF8))
                            Text(
                                text = stringResource(R.string.pdns_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                            )
                        }
                        IconButton(onClick = {
                            val stateJson = JSONObject()
                                .put("mode", state.mode.settingValue)
                                .put("hostname", state.hostname)
                                .toString()
                            UniversalHandoffBridgeHost.instance?.requestHandoff(
                                UniversalHandoffPayload(
                                    kind = HandoffContentKind.VIRTUAL_APP,
                                    title = "Private DNS",
                                    virtualAppId = "privatedns",
                                    virtualAppRoute = "faserf-app://privatedns",
                                    virtualAppStateJson = stateJson,
                                ),
                                "Private DNS",
                            )
                        }) {
                            Icon(Icons.Rounded.Cast, contentDescription = "Handoff Private DNS", tint = Color(0xFF7DD3FC))
                        }
                    }
                    Text(
                        text = "${state.displayLabel()} • ${state.elevationTier.name}",
                        color = Color(0xFFCBD5E1),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (statusMsg.isNotBlank()) {
                        Text(text = statusMsg, color = Color(0xFF38BDF8), style = MaterialTheme.typography.bodySmall)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = { applyResult(controller.setMode(PrivateDnsMode.OFF)) },
                            colors = dnsOutlinedButtonColors(),
                            border = dnsOutlinedButtonBorder(),
                        ) {
                            Text(stringResource(R.string.pdns_mode_off))
                        }
                        OutlinedButton(
                            onClick = { applyResult(controller.setMode(PrivateDnsMode.OPPORTUNISTIC)) },
                            colors = dnsOutlinedButtonColors(),
                            border = dnsOutlinedButtonBorder(),
                        ) {
                            Text(stringResource(R.string.pdns_mode_auto))
                        }
                        Button(onClick = { applyResult(controller.cycleNext()) }, colors = dnsPrimaryButtonColors()) {
                            Text(stringResource(R.string.pdns_cycle_next))
                        }
                    }
                    if (state.elevationTier == PrivateDnsElevationTier.UNPRIVILEGED) {
                        Text(
                            text = stringResource(R.string.pdns_elevation_needed),
                            color = Color(0xFFFBBF24),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                colors = dnsPrimaryButtonColors(),
                                onClick = {
                                    backend.grantSelfViaShizuku()
                                        .onSuccess {
                                            state = controller.currentState()
                                            val msg = context.getString(R.string.pdns_shizuku_granted)
                                            statusMsg = msg
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        }
                                        .onFailure { err ->
                                            val msg = context.getString(
                                                R.string.pdns_shizuku_failed,
                                                err.message.orEmpty().ifBlank { "Shizuku" },
                                            )
                                            statusMsg = msg
                                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                        }
                                },
                            ) {
                                Text(stringResource(R.string.pdns_grant_shizuku))
                            }
                            OutlinedButton(
                                colors = dnsOutlinedButtonColors(),
                                border = dnsOutlinedButtonBorder(),
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("adb", controller.adbGrantCommand()))
                                    Toast.makeText(context, context.getString(R.string.pdns_adb_copied), Toast.LENGTH_SHORT).show()
                                },
                            ) {
                                Text(stringResource(R.string.pdns_copy_adb))
                            }
                        }
                    }
                }
            }
        }

        item {
            PrivateDnsTileSettingsCard(tileController = tileController, onToggleResult = ::applyResult)
        }

        items(providers, key = { it.id }) { profile ->
            val isActive = state.mode == PrivateDnsMode.HOSTNAME &&
                state.hostname.equals(profile.hostname, ignoreCase = true)
            Card(
                colors = CardDefaults.cardColors(containerColor = if (isActive) Color(0xFF163547) else Color(0xFF151F33)),
                border = dnsCardBorder(if (isActive) Color(0x6638BDF8) else Color.White.copy(alpha = 0.10f)),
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
                    OutlinedButton(
                        onClick = { applyResult(controller.setMode(PrivateDnsMode.HOSTNAME, profile.hostname)) },
                        colors = dnsOutlinedButtonColors(),
                        border = dnsOutlinedButtonBorder(),
                    ) {
                        Text(stringResource(if (isActive) R.string.pdns_active else R.string.pdns_use))
                    }
                    if (!profile.isBuiltIn) {
                        IconButton(
                            onClick = {
                                controller.store.removeProvider(profile.id)
                                providers = controller.store.loadProviders()
                            },
                        ) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = stringResource(R.string.pdns_delete),
                                tint = Color(0xFFF87171),
                            )
                        }
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF151F33)),
                border = dnsCardBorder(),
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
                        shape = RoundedCornerShape(14.dp),
                        colors = dnsGlassFieldColors(),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = newHost,
                        onValueChange = { newHost = it },
                        label = { Text(stringResource(R.string.pdns_provider_host)) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = dnsGlassFieldColors(),
                        singleLine = true,
                    )
                    Button(
                        enabled = DnsProviderProfile.isValidHostname(newHost),
                        colors = dnsPrimaryButtonColors(),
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

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.pdns_auto_rules),
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                OutlinedButton(
                    colors = dnsOutlinedButtonColors(),
                    border = dnsOutlinedButtonBorder(),
                    onClick = {
                        editingRule = null
                        showRuleDialog = true
                    },
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Text(stringResource(R.string.pdns_rule_add))
                }
            }
        }

        if (rules.isEmpty()) {
            item {
                FaserfEmptyStateCard(
                    title = stringResource(R.string.pdns_rule_empty),
                    icon = Icons.Rounded.Dns,
                    accentColor = Color(0xFF38BDF8),
                    actionLabel = stringResource(R.string.pdns_rule_add),
                    onAction = {
                        editingRule = null
                        showRuleDialog = true
                    },
                    compact = true,
                )
            }
        } else {
            items(rules, key = { it.id }) { rule ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF151F33)),
                    border = dnsCardBorder(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(rule.label, color = Color.White, fontWeight = FontWeight.SemiBold)
                            val targetDesc = if (rule.targetMode == PrivateDnsMode.HOSTNAME) rule.targetHostname else rule.targetMode.settingValue
                            val condDesc = stringResource(conditionLabelRes(rule.condition))
                            val patternPart = if (rule.ssidPattern.isNotBlank()) " (${rule.ssidPattern})" else ""
                            Text(
                                text = "$condDesc$patternPart → $targetDesc",
                                color = Color(0xFF94A3B8),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        IconButton(onClick = { editingRule = rule; showRuleDialog = true }) {
                            Icon(Icons.Rounded.Edit, contentDescription = stringResource(R.string.pdns_rule_edit), tint = Color(0xFF38BDF8))
                        }
                        IconButton(onClick = {
                            val updated = rules.filterNot { it.id == rule.id }
                            controller.store.saveRules(updated)
                            rules = updated
                        }) {
                            Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.pdns_delete), tint = Color(0xFFF87171))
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

@Composable
private fun dnsGlassFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Color.White,
    unfocusedTextColor = Color.White,
    focusedContainerColor = Color.White.copy(alpha = 0.08f),
    unfocusedContainerColor = Color.White.copy(alpha = 0.05f),
    focusedBorderColor = Color(0xFF38BDF8),
    unfocusedBorderColor = Color.White.copy(alpha = 0.22f),
    focusedLabelColor = Color(0xFF38BDF8),
    unfocusedLabelColor = Color(0xFF94A3B8),
    cursorColor = Color(0xFF38BDF8),
)

@Composable
private fun dnsPrimaryButtonColors() = ButtonDefaults.buttonColors(
    containerColor = Color(0xFF38BDF8),
    contentColor = Color(0xFF0B1221),
    disabledContainerColor = Color.White.copy(alpha = 0.12f),
    disabledContentColor = Color.White.copy(alpha = 0.45f),
)

@Composable
private fun dnsOutlinedButtonColors() = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)

private fun dnsOutlinedButtonBorder() = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f))

private fun dnsCardBorder(color: Color = Color.White.copy(alpha = 0.10f)) = BorderStroke(1.dp, color)
