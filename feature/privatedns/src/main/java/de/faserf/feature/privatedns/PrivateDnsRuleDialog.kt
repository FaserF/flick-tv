// SPDX-License-Identifier: MIT
package de.faserf.feature.privatedns

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.faserf.privatedns.DnsAutoRule
import de.faserf.privatedns.DnsProviderProfile
import de.faserf.privatedns.DnsRuleCondition
import de.faserf.privatedns.PrivateDnsMode

/**
 * Dialog to create, edit, or delete a Private DNS auto-switch rule
 * (Wi-Fi SSID pattern, VPN/Tailscale state, or metered cellular data).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrivateDnsRuleDialog(
    existingRule: DnsAutoRule?,
    providers: List<DnsProviderProfile>,
    onDismiss: () -> Unit,
    onSave: (DnsAutoRule) -> Unit,
    onDelete: ((DnsAutoRule) -> Unit)? = null,
) {
    var label by remember(existingRule) { mutableStateOf(existingRule?.label.orEmpty()) }
    var condition by remember(existingRule) { mutableStateOf(existingRule?.condition ?: DnsRuleCondition.WIFI_SSID) }
    var ssidPattern by remember(existingRule) { mutableStateOf(existingRule?.ssidPattern.orEmpty()) }
    var targetMode by remember(existingRule) { mutableStateOf(existingRule?.targetMode ?: PrivateDnsMode.HOSTNAME) }
    var targetHostname by remember(existingRule) {
        mutableStateOf(
            existingRule?.targetHostname?.ifBlank { providers.firstOrNull()?.hostname.orEmpty() }
                ?: providers.firstOrNull()?.hostname.orEmpty(),
        )
    }

    val needsSsid = condition == DnsRuleCondition.WIFI_SSID
    val needsHost = targetMode == PrivateDnsMode.HOSTNAME
    val isValid = (!needsSsid || ssidPattern.isNotBlank()) &&
        (!needsHost || DnsProviderProfile.isValidHostname(targetHostname))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(if (existingRule == null) R.string.pdns_rule_add_title else R.string.pdns_rule_edit_title),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text(stringResource(R.string.pdns_rule_label)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Text(stringResource(R.string.pdns_rule_condition), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DnsRuleCondition.entries.forEach { cond ->
                        FilterChip(
                            selected = condition == cond,
                            onClick = { condition = cond },
                            label = { Text(stringResource(conditionLabelRes(cond))) },
                        )
                    }
                }
                if (needsSsid) {
                    OutlinedTextField(
                        value = ssidPattern,
                        onValueChange = { ssidPattern = it },
                        label = { Text(stringResource(R.string.pdns_rule_ssid_pattern)) },
                        placeholder = { Text(stringResource(R.string.pdns_rule_ssid_hint)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                }
                Text(stringResource(R.string.pdns_rule_target_mode), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PrivateDnsMode.entries.forEach { mode ->
                        FilterChip(
                            selected = targetMode == mode,
                            onClick = { targetMode = mode },
                            label = { Text(stringResource(modeLabelRes(mode))) },
                        )
                    }
                }
                if (needsHost) {
                    if (providers.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            providers.forEach { p ->
                                FilterChip(
                                    selected = targetHostname.equals(p.hostname, ignoreCase = true),
                                    onClick = { targetHostname = p.hostname },
                                    label = { Text(p.name) },
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = targetHostname,
                        onValueChange = { targetHostname = it },
                        label = { Text(stringResource(R.string.pdns_provider_host)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = isValid,
                onClick = {
                    val defaultLabel = when (condition) {
                        DnsRuleCondition.WIFI_SSID -> ssidPattern.trim()
                        DnsRuleCondition.MOBILE_DATA -> "Cellular"
                        DnsRuleCondition.TAILSCALE_CONNECTED -> "VPN / Tailscale"
                        DnsRuleCondition.TAILSCALE_DISCONNECTED -> "No VPN"
                    }
                    val rule = DnsAutoRule(
                        id = existingRule?.id ?: "rule_${System.currentTimeMillis()}",
                        label = label.trim().ifBlank { defaultLabel },
                        condition = condition,
                        ssidPattern = if (needsSsid) ssidPattern.trim() else "",
                        targetMode = targetMode,
                        targetHostname = if (needsHost) targetHostname.trim().lowercase() else "",
                        enabled = existingRule?.enabled ?: true,
                    )
                    onSave(rule)
                },
            ) {
                Text(stringResource(R.string.pdns_save))
            }
        },
        dismissButton = {
            if (existingRule != null && onDelete != null) {
                TextButton(onClick = { onDelete(existingRule) }) {
                    Text(stringResource(R.string.pdns_delete), color = MaterialTheme.colorScheme.error)
                }
            }
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.pdns_cancel))
            }
        },
    )
}

internal fun conditionLabelRes(condition: DnsRuleCondition): Int = when (condition) {
    DnsRuleCondition.WIFI_SSID -> R.string.pdns_cond_wifi_ssid
    DnsRuleCondition.MOBILE_DATA -> R.string.pdns_cond_mobile_data
    DnsRuleCondition.TAILSCALE_CONNECTED -> R.string.pdns_cond_vpn_connected
    DnsRuleCondition.TAILSCALE_DISCONNECTED -> R.string.pdns_cond_vpn_disconnected
}

internal fun modeLabelRes(mode: PrivateDnsMode): Int = when (mode) {
    PrivateDnsMode.OFF -> R.string.pdns_mode_off
    PrivateDnsMode.OPPORTUNISTIC -> R.string.pdns_mode_auto
    PrivateDnsMode.HOSTNAME -> R.string.pdns_mode_hostname
}
