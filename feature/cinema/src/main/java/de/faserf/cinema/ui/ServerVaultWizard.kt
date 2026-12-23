package de.faserf.cinema.ui

import de.faserf.cinema.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cinema.state.CinemaVaultManager
import de.faserf.cinemaproto.vault.DiscoveredMediaServer
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Multi-server Jellyfin & Emby vault wizard supporting UDP LAN discovery (port 7359),
 * manual multi-URL failover entry, username/password login, Jellyfin Quick Connect,
 * and PIN-protected profile switching.
 */
@Composable
fun ServerVaultWizard(
    vaultManager: CinemaVaultManager,
    onSwitchProfile: (MediaServerConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val vault by vaultManager.vault.collectAsState()
    var discovered by remember { mutableStateOf<List<DiscoveredMediaServer>>(emptyList()) }
    var kind by remember { mutableStateOf(MediaServerKind.JELLYFIN) }
    var serverName by remember { mutableStateOf("") }
    var urlsText by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var quickCode by remember { mutableStateOf<String?>(null) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.SurfaceElevated,
        title = { Text(stringResource(R.string.cinema_servers_profiles), color = CinemaColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                vault.servers.forEach { srv ->
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable { onSwitchProfile(srv) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (srv.id == vault.activeServerId) CinemaColors.AccentSoft else CinemaColors.Bg,
                    ) {
                        Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${srv.name} (${srv.kind.wireName})", color = CinemaColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                Text(srv.userName ?: srv.primaryBaseUrl, color = CinemaColors.TextMuted, fontSize = 11.sp)
                            }
                            if (srv.hasPin) Icon(Icons.Rounded.Lock, "PIN Protected", tint = CinemaColors.Accent)
                            IconButton(onClick = { vaultManager.removeServer(srv.id) }) {
                                Icon(Icons.Rounded.Delete, "Remove", tint = CinemaColors.TextMuted)
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = kind == MediaServerKind.JELLYFIN, onClick = { kind = MediaServerKind.JELLYFIN }, label = { Text("Jellyfin") })
                    FilterChip(selected = kind == MediaServerKind.EMBY, onClick = { kind = MediaServerKind.EMBY }, label = { Text("Emby") })
                    OutlinedButton(onClick = {
                        scope.launch {
                            statusMsg = "Scanning LAN..."
                            discovered = runCatching { vaultManager.lanDiscovery.discover() }.getOrDefault(emptyList())
                            statusMsg = if (discovered.isEmpty()) "No servers found on LAN" else "Found ${discovered.size} server(s)"
                        }
                    }) { Text(stringResource(R.string.cinema_scan_lan)) }
                }

                discovered.forEach { d ->
                    TextButton(onClick = {
                        serverName = d.name
                        urlsText = d.address
                        kind = d.kind
                    }) { Text("Use ${d.name} (${d.address})") }
                }

                OutlinedTextField(value = serverName, onValueChange = { serverName = it }, label = { Text(stringResource(R.string.cinema_server_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = urlsText, onValueChange = { urlsText = it }, label = { Text(stringResource(R.string.cinema_urls_failover_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text(stringResource(R.string.cinema_username)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text(stringResource(R.string.cinema_password)) }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val urls = urlsText.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        val primary = urls.firstOrNull() ?: run { statusMsg = "Enter a server URL"; return@Button }
                        scope.launch {
                            runCatching {
                                val deviceId = UUID.randomUUID().toString()
                                val session = vaultManager.authClient.authenticateByName(primary, username, password, deviceId)
                                val cfg = MediaServerConfig(
                                    id = session.serverId ?: UUID.randomUUID().toString(),
                                    name = serverName.ifBlank { username.ifBlank { "Media Server" } },
                                    kind = kind,
                                    baseUrls = urls,
                                    userId = session.userId,
                                    userName = session.userName,
                                    deviceId = deviceId,
                                    token = session.accessToken,
                                )
                                vaultManager.upsertServer(cfg, setActive = true)
                            }.onSuccess { statusMsg = "Signed in!"; onDismiss() }
                                .onFailure { statusMsg = it.message ?: "Sign-in failed" }
                        }
                    }) { Text(stringResource(R.string.cinema_sign_in)) }

                    if (kind == MediaServerKind.JELLYFIN) {
                        OutlinedButton(onClick = {
                            val primary = urlsText.split(',').map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return@OutlinedButton
                            val urls = urlsText.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                            scope.launch {
                                runCatching {
                                    val deviceId = UUID.randomUUID().toString()
                                    val init = vaultManager.authClient.initiateQuickConnect(primary, deviceId)
                                    quickCode = init.code
                                    repeat(40) {
                                        delay(2_000L)
                                        val poll = vaultManager.authClient.pollQuickConnect(primary, init.secret, deviceId)
                                        if (poll.authenticated) {
                                            val session = vaultManager.authClient.authenticateWithQuickConnect(primary, init.secret, deviceId)
                                            vaultManager.upsertServer(
                                                MediaServerConfig(
                                                    id = session.serverId ?: UUID.randomUUID().toString(),
                                                    name = serverName.ifBlank { session.userName },
                                                    kind = MediaServerKind.JELLYFIN,
                                                    baseUrls = urls,
                                                    userId = session.userId,
                                                    userName = session.userName,
                                                    deviceId = deviceId,
                                                    token = session.accessToken,
                                                ),
                                                setActive = true,
                                            )
                                            quickCode = null
                                            onDismiss()
                                            return@launch
                                        }
                                    }
                                }.onFailure { statusMsg = it.message ?: "Quick Connect failed" }
                            }
                        }) { Text(stringResource(R.string.cinema_quick_connect)) }
                    }
                }
                quickCode?.let { Text("Enter Quick Connect code: $it", color = CinemaColors.Accent, fontWeight = FontWeight.Bold) }
                statusMsg?.let { Text(it, color = CinemaColors.TextMuted, fontSize = 12.sp) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cinema_done)) } },
    )
}
