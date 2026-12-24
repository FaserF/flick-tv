// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.vault.MediaServerAuthClient
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import de.faserf.desktop.i18n.LocalDesktopI18n
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

/** Dialog for adding & authenticating Jellyfin or Emby servers (password, token, or Quick-Connect). */
@Composable
fun CinemaServerAuthDialog(
    controller: DesktopAppController,
    onDismiss: () -> Unit,
) {
    val i18nBundle = LocalDesktopI18n.current
    val scope = rememberCoroutineScope()
    val authClient = remember { MediaServerAuthClient(controller.okHttpClient) }
    var serverKind by remember { mutableStateOf(MediaServerKind.JELLYFIN) }
    var serverName by remember { mutableStateOf("Jellyfin") }
    var serverUrl by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var apiToken by remember { mutableStateOf("") }
    var quickCode by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun saveServer(userId: String?, userName: String?, token: String?) {
        controller.addOrUpdateServer(
            MediaServerConfig(
                id = UUID.randomUUID().toString(),
                name = serverName.trim().ifBlank { serverKind.name },
                kind = serverKind,
                baseUrls = listOf(serverUrl.trim()),
                token = token?.trim()?.ifBlank { null },
                userId = userId,
                userName = userName,
            ),
        )
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("desk_connect_server")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (kind in listOf(MediaServerKind.JELLYFIN, MediaServerKind.EMBY)) {
                        ProviderPill(kind.wireName.uppercase(), selected = serverKind == kind) {
                            serverKind = kind
                            if (serverName == "Jellyfin" || serverName == "Emby") {
                                serverName = kind.wireName.replaceFirstChar { it.uppercase() }
                            }
                        }
                    }
                }
                OutlinedTextField(value = serverName, onValueChange = { serverName = it }, label = { Text(tr("desk_name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = serverUrl, onValueChange = { serverUrl = it }, label = { Text(tr("desk_server_url")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text(tr("desk_username")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(tr("desk_password")) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(value = apiToken, onValueChange = { apiToken = it }, label = { Text(tr("desk_api_token_optional")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                quickCode?.let { code ->
                    Text(tr("desk_quick_connect_code", code), color = DesktopColors.Accent, style = MaterialTheme.typography.titleSmall)
                }
                if (status.isNotBlank()) Text(status, color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (serverKind == MediaServerKind.JELLYFIN) {
                    OutlinedButton(enabled = !busy && serverUrl.isNotBlank(), onClick = {
                        busy = true
                        scope.launch {
                            runCatching {
                                val qc = authClient.initiateQuickConnect(serverUrl.trim())
                                quickCode = qc.code
                                status = i18nBundle.get("desk_quick_connect_wait")
                                repeat(30) {
                                    delay(2_000L)
                                    val polled = authClient.pollQuickConnect(serverUrl.trim(), qc.secret)
                                    if (polled.authenticated) {
                                        val session = authClient.authenticateWithQuickConnect(serverUrl.trim(), qc.secret)
                                        saveServer(session.userId, session.userName, session.accessToken)
                                        return@runCatching
                                    }
                                }
                                status = i18nBundle.get("desk_quick_connect_timeout")
                            }.onFailure { status = it.message.orEmpty() }
                            busy = false
                        }
                    }) { Text(tr("desk_quick_connect")) }
                }
                Button(enabled = !busy && serverUrl.isNotBlank(), onClick = {
                    busy = true
                    scope.launch {
                        runCatching {
                            when {
                                apiToken.isNotBlank() -> {
                                    val temp = MediaServerConfig(id = "tmp", name = serverName, kind = serverKind, baseUrls = listOf(serverUrl.trim()), token = apiToken.trim())
                                    val uid = MediaServerApiClient(temp, controller.okHttpClient).resolveTokenUserId()
                                    saveServer(uid, username.ifBlank { "Token" }, apiToken.trim())
                                }
                                username.isNotBlank() -> {
                                    val session = authClient.authenticateByName(serverUrl.trim(), username.trim(), password)
                                    saveServer(session.userId, session.userName, session.accessToken)
                                }
                                else -> saveServer(null, null, null)
                            }
                        }.onFailure { status = it.message.orEmpty() }
                        busy = false
                    }
                }) { Text(tr("desk_connect")) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("desk_close")) } },
    )
}
