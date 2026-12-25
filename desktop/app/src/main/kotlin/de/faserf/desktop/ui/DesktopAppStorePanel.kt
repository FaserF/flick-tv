// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.appstore.CuratedStoreCatalog
import de.faserf.appstore.RemoteInstallProtocol
import de.faserf.appstore.StoreAppListing
import de.faserf.appstore.StoreBackend
import de.faserf.appstore.StoreCategory
import de.faserf.appstore.StorePlatform
import de.faserf.desktop.i18n.LocalDesktopI18n
import de.faserf.desktop.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.net.URI

/**
 * Safe Windows `winget` CLI driver enforcing strict package-ID validation (`^[A-Za-z0-9._-]+$`),
 * OS guard, and passing argv arrays directly to [ProcessBuilder] without shell interpolation.
 */
object WingetCliDriver {
    private val PACKAGE_ID_REGEX = Regex("""^[A-Za-z0-9._-]+$""")

    fun isWindowsHost(osName: String = System.getProperty("os.name")): Boolean =
        osName.startsWith("Windows", ignoreCase = true)

    fun isValidPackageId(id: String): Boolean =
        id.isNotBlank() && id.length <= 128 && PACKAGE_ID_REGEX.matches(id)

    fun buildInstallCommand(packageId: String): List<String> {
        require(isValidPackageId(packageId)) { "Invalid WinGet package ID: '$packageId'" }
        return listOf("winget", "install", "--id", packageId, "--exact", "--accept-package-agreements", "--accept-source-agreements")
    }

    fun buildUpgradeCommand(packageId: String): List<String> {
        require(isValidPackageId(packageId)) { "Invalid WinGet package ID: '$packageId'" }
        return listOf("winget", "upgrade", "--id", packageId, "--exact", "--accept-package-agreements", "--accept-source-agreements")
    }

    fun buildSearchCommand(query: String): List<String> {
        val clean = query.trim().take(80)
        require(clean.isNotEmpty()) { "Search query must not be blank" }
        return listOf("winget", "search", clean, "--accept-source-agreements")
    }

    suspend fun runCommand(
        args: List<String>,
        allowNonWindows: Boolean = false,
        runner: (List<String>) -> Pair<Int, String> = ::executeProcess,
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!allowNonWindows && !isWindowsHost() && runner === ::executeProcess) {
            return@withContext Result.failure(UnsupportedOperationException("winget is only available on Windows"))
        }
        runCatching {
            val (exitCode, output) = runner(args)
            check(exitCode == 0) { "winget exited with code $exitCode: ${output.take(300)}" }
            output
        }
    }

    private fun executeProcess(args: List<String>): Pair<Int, String> {
        val process = ProcessBuilder(args).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val exitCode = process.waitFor()
        return exitCode to output
    }
}

/**
 * Native Desktop App Store panel combining curated Windows Desktop apps (WinGet search/install/upgrade),
 * browser fallbacks, and remote TV/Phone install triggers via [RemoteInstallProtocol].
 */
@Composable
fun DesktopAppStorePanel(
    enableWinget: Boolean = true,
    pairedDevices: List<Pair<String, String>> = emptyList(),
    onSendRemoteInstall: (suspend (targetDeviceId: String, payloadJson: String) -> Result<String>)? = null,
    onHandoff: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val i18n = LocalDesktopI18n.current
    val scope = rememberCoroutineScope()
    var selectedCategory by remember { mutableStateOf<StoreCategory?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var wingetOutput by remember { mutableStateOf("") }
    var selectedTargetDevice by remember(pairedDevices) { mutableStateOf(pairedDevices.firstOrNull()?.first.orEmpty()) }

    val catalog = remember(selectedCategory, searchQuery) {
        if (searchQuery.isNotBlank()) {
            CuratedStoreCatalog.search(searchQuery, platform = StorePlatform.WINDOWS_DESKTOP)
        } else {
            CuratedStoreCatalog.forPlatform(StorePlatform.WINDOWS_DESKTOP, category = selectedCategory)
        }
    }

    Column(modifier = modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(tr("desk_app_store_title"), color = Color(0xFFEEF2F9), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = if (enableWinget) tr("desk_app_store_winget_sub") else tr("desk_app_store_web_sub"),
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                de.faserf.desktop.ui.handoff.HandoffActionButton(onClick = onHandoff)
                if (pairedDevices.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pairedDevices.forEach { (id, label) ->
                            FilterChip(
                                selected = selectedTargetDevice == id,
                                onClick = { selectedTargetDevice = id },
                                label = { Text(tr("desk_app_store_push_to", label)) },
                            )
                        }
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(tr("desk_app_store_search_hint")) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            if (enableWinget && searchQuery.isNotBlank()) {
                OutlinedButton(onClick = {
                    scope.launch {
                        val cmd = runCatching { WingetCliDriver.buildSearchCommand(searchQuery) }.getOrElse {
                            status = it.message.orEmpty(); return@launch
                        }
                        status = i18n.get("desk_app_store_running_winget", searchQuery)
                        WingetCliDriver.runCommand(cmd)
                            .onSuccess { wingetOutput = it.take(1200); status = i18n.get("desk_app_store_search_done") }
                            .onFailure { err -> status = err.message.orEmpty() }
                    }
                }) { Text(tr("desk_app_store_winget_search")) }
            }
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilterChip(selected = selectedCategory == null, onClick = { selectedCategory = null }, label = { Text(tr("desk_all")) })
            }
            items(StoreCategory.entries) { category ->
                FilterChip(selected = selectedCategory == category, onClick = { selectedCategory = category }, label = { Text(category.label) })
            }
        }

        if (status.isNotBlank()) Text(status, color = Color(0xFF56B6C2), fontSize = 12.sp)
        if (wingetOutput.isNotBlank()) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(wingetOutput, modifier = Modifier.padding(10.dp), color = DesktopColors.TextMuted, fontSize = 11.sp)
            }
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(catalog, key = { it.id }) { app ->
                DesktopAppCard(
                    app = app,
                    enableWinget = enableWinget,
                    canPushRemote = selectedTargetDevice.isNotBlank() && onSendRemoteInstall != null,
                    onInstallLocal = {
                        scope.launch {
                            val wingetId = app.wingetId
                            if (enableWinget && !wingetId.isNullOrBlank()) {
                                val cmd = runCatching { WingetCliDriver.buildInstallCommand(wingetId) }
                                    .getOrElse { err -> status = i18n.get("desk_app_store_blocked_id", err.message.orEmpty()); return@launch }
                                status = i18n.get("desk_app_store_running_winget", app.title)
                                WingetCliDriver.runCommand(cmd)
                                    .onSuccess { status = i18n.get("desk_app_store_installed", app.title) }
                                    .onFailure { err -> status = err.message.orEmpty() }
                            } else {
                                status = openBrowserUrl(app.webUrl)
                            }
                        }
                    },
                    onUpgradeLocal = {
                        scope.launch {
                            val wingetId = app.wingetId ?: return@launch
                            val cmd = runCatching { WingetCliDriver.buildUpgradeCommand(wingetId) }
                                .getOrElse { err -> status = i18n.get("desk_app_store_blocked_id", err.message.orEmpty()); return@launch }
                            status = i18n.get("desk_app_store_running_winget", app.title)
                            WingetCliDriver.runCommand(cmd)
                                .onSuccess { status = i18n.get("desk_app_store_upgraded", app.title) }
                                .onFailure { err -> status = err.message.orEmpty() }
                        }
                    },
                    onPushRemote = {
                        val send = onSendRemoteInstall
                        if (send != null) {
                            scope.launch {
                                val payload = RemoteInstallProtocol.encodeCommand(
                                    RemoteInstallProtocol.RemoteInstallCommand(
                                        action = RemoteInstallProtocol.ACTION_INSTALL,
                                        appId = app.id,
                                        backend = if (app.backend == StoreBackend.WINGET) StoreBackend.PLAY_MARKET else app.backend,
                                        title = app.title,
                                        targetDeviceId = selectedTargetDevice,
                                        preferSilent = true,
                                    ),
                                )
                                send(selectedTargetDevice, payload)
                                    .onSuccess { msg -> status = i18n.get("desk_app_store_pushed", app.title, selectedTargetDevice, msg) }
                                    .onFailure { err -> status = i18n.get("desk_app_store_push_failed", err.message.orEmpty()) }
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun DesktopAppCard(
    app: StoreAppListing,
    enableWinget: Boolean,
    canPushRemote: Boolean,
    onInstallLocal: () -> Unit,
    onUpgradeLocal: () -> Unit,
    onPushRemote: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF0E1422),
        border = BorderStroke(1.dp, Color(0x336D8DFF)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(app.title, color = Color(0xFFEEF2F9), fontWeight = FontWeight.Bold)
                Text("${app.developer} · ${app.category.label}", color = Color(0xFF94A3B8), fontSize = 12.sp)
                Text(app.summary, color = Color(0xFFCBD5E1), fontSize = 12.sp)
            }
            Spacer(Modifier.width(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (canPushRemote) {
                    OutlinedButton(onClick = onPushRemote) { Text(tr("desk_app_store_push")) }
                }
                if (enableWinget && !app.wingetId.isNullOrBlank()) {
                    OutlinedButton(onClick = onUpgradeLocal) { Text(tr("desk_app_store_upgrade")) }
                }
                Button(onClick = onInstallLocal) {
                    Text(if (enableWinget && !app.wingetId.isNullOrBlank()) tr("desk_app_store_install_winget") else tr("desk_app_store_open_web"))
                }
            }
        }
    }
}

private fun openBrowserUrl(url: String?): String {
    if (url.isNullOrBlank() || (!url.startsWith("https://") && !url.startsWith("http://"))) {
        return "No web link available."
    }
    return runCatching {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(URI(url))
            "Opened $url"
        } else {
            "Browser launch unsupported on this platform."
        }
    }.getOrElse { err -> "Failed to open URL: ${err.message}" }
}
