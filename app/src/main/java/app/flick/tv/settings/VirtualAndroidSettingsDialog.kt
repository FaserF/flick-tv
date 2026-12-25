// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.common.EcosystemConfigStore
import de.faserf.integrations.virtualandroid.VirtualAndroidApiClient
import de.faserf.integrations.virtualandroid.VirtualAndroidApp
import de.faserf.integrations.virtualandroid.VirtualAndroidFilters
import kotlinx.coroutines.launch

/**
 * Interactive configuration dialog for Virtual Android URL, masked API token,
 * connection test, and app-picker notification allowlist.
 */
@Composable
internal fun VirtualAndroidSettingsDialog(
    configStore: EcosystemConfigStore,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val cfg = configStore.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(cfg.virtualAndroidUrl) }
    var token by remember { mutableStateOf(cfg.virtualAndroidApiToken) }
    var allowlistRaw by remember { mutableStateOf(cfg.virtualAndroidNotificationAllowlist) }
    var statusText by remember { mutableStateOf("") }
    var fetchedApps by remember { mutableStateOf<List<VirtualAndroidApp>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }

    val selectedPkgs = VirtualAndroidFilters.parseAllowlist(allowlistRaw)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Virtual Android Setup") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Server URL (https://...)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("API Token (Bearer)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = allowlistRaw,
                    onValueChange = { allowlistRaw = it },
                    label = { Text("Notification Allowlist (packages)") },
                    supportingText = { Text("Comma-separated. Empty = mirror nothing.") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = !busy && url.isNotBlank() && token.isNotBlank(),
                        onClick = {
                            busy = true
                            statusText = "Testing..."
                            scope.launch {
                                val client = VirtualAndroidApiClient({ url }, { token })
                                val st = client.fetchStatus()
                                st.fold(
                                    onSuccess = {
                                        val fg = it.foregroundLabel.ifBlank { "Online" }
                                        statusText = if (it.adbConnected) "OK · ADB connected ($fg)" else "API reachable · ADB offline"
                                    },
                                    onFailure = { err -> statusText = "Error: ${err.message}" },
                                )
                                client.fetchApps().onSuccess { fetchedApps = it }
                                busy = false
                            }
                        },
                    ) { Text("Test & Load Apps") }
                }
                if (statusText.isNotBlank()) {
                    Text(statusText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                if (fetchedApps.isNotEmpty()) {
                    Text("Tap apps to allow notifications:", style = MaterialTheme.typography.labelMedium)
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp)) {
                        items(fetchedApps, key = { it.packageName }) { app ->
                            val checked = app.packageName in selectedPkgs
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val next = if (checked) selectedPkgs - app.packageName else selectedPkgs + app.packageName
                                        allowlistRaw = next.sorted().joinToString(",")
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { on ->
                                        val next = if (on) selectedPkgs + app.packageName else selectedPkgs - app.packageName
                                        allowlistRaw = next.sorted().joinToString(",")
                                    },
                                )
                                Column {
                                    Text(app.label, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(app.packageName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val cleanUrl = VirtualAndroidFilters.normalizeBaseUrl(url)
                    val cleanAllow = VirtualAndroidFilters.parseAllowlist(allowlistRaw).sorted().joinToString(",")
                    configStore.update {
                        it.copy(
                            virtualAndroidUrl = cleanUrl,
                            virtualAndroidApiToken = token.trim(),
                            virtualAndroidNotificationAllowlist = cleanAllow,
                        )
                    }
                    onMessage("Virtual Android settings saved")
                    onDismiss()
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
