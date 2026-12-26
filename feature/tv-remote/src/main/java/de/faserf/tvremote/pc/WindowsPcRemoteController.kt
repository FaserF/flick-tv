// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.tvremote.pc

import de.faserf.common.FaserfLogger
import de.faserf.remotecontrol.RemoteDeviceClient
import de.faserf.remotecontrol.RemoteDeviceEndpoint
import de.faserf.remotecontrol.RemoteError
import de.faserf.remotecontrol.RemoteFileEntry
import de.faserf.remotecontrol.RemoteInputEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Stateful controller wrapping [RemoteDeviceClient] for Windows PC Companion v2 control.
 * Surfaces all typed [RemoteError] cases explicitly via [WindowsPcRemoteState.banner].
 */
class WindowsPcRemoteController(
    private val store: PcEndpointStore,
    private val clientFactory: (RemoteDeviceEndpoint) -> RemoteDeviceClient = { RemoteDeviceClient(it) },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val ownsScope: Boolean = false,
    private val pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS,
) {
    private val mcpProbeClient = OkHttpClient.Builder()
        .connectTimeout(2_500L, TimeUnit.MILLISECONDS)
        .readTimeout(2_500L, TimeUnit.MILLISECONDS)
        .build()

    private val _state = MutableStateFlow(buildInitialState())
    val state: StateFlow<WindowsPcRemoteState> = _state.asStateFlow()

    @Volatile
    private var activeClient: RemoteDeviceClient? = _state.value.selectedEndpoint
        ?.let { clientFactory(it.toRemoteDeviceEndpoint()) }

    private var pollJob: Job? = null

    private fun buildInitialState(): WindowsPcRemoteState {
        val saved = store.loadEndpoints()
        val selectedId = store.loadSelectedId()?.takeIf { id -> saved.any { it.id == id } } ?: saved.firstOrNull()?.id
        val selected = saved.firstOrNull { it.id == selectedId }
        return WindowsPcRemoteState(endpoints = saved, selectedEndpointId = selectedId, isPaired = selected?.isPaired == true)
    }

    fun selectTab(tab: PcRemoteTab) {
        _state.update { it.copy(activeTab = tab) }
        if (tab != PcRemoteTab.SCREEN) stopLivePolling()
        else if (_state.value.isLivePolling && _state.value.isPaired) startLivePolling()
    }

    fun dismissBanner() = _state.update { it.copy(banner = null, lastError = null) }

    fun setShellType(shell: String) {
        _state.update { it.copy(shellType = if (shell.equals("cmd", ignoreCase = true)) "cmd" else "powershell") }
    }

    fun clearFilePreview() = _state.update { it.copy(selectedFilePath = null, selectedFileContent = null) }

    fun saveEndpoint(endpoint: PairedPcEndpoint, select: Boolean = true) {
        val normalized = endpoint.copy(
            id = endpoint.id.trim().ifBlank { "${endpoint.host.trim().lowercase()}:${endpoint.port}" },
            host = endpoint.host.trim(),
            deviceName = endpoint.deviceName.trim().ifBlank { endpoint.host.trim() },
            port = endpoint.port.coerceIn(1, 65535),
            mcpPort = endpoint.mcpPort.coerceIn(1, 65535),
        )
        val updated = _state.value.endpoints.filterNot { it.id == normalized.id } + normalized
        store.saveEndpoints(updated)
        val nextId = if (select) normalized.id else (_state.value.selectedEndpointId ?: normalized.id)
        store.saveSelectedId(nextId)
        val nextSelected = updated.firstOrNull { it.id == nextId }
        activeClient = nextSelected?.let { clientFactory(it.toRemoteDeviceEndpoint()) }
        _state.update { it.copy(endpoints = updated, selectedEndpointId = nextId, isPaired = nextSelected?.isPaired == true) }
    }

    fun selectEndpoint(id: String) {
        val target = _state.value.endpoints.firstOrNull { it.id == id } ?: return
        stopLivePolling()
        store.saveSelectedId(target.id)
        activeClient = clientFactory(target.toRemoteDeviceEndpoint())
        _state.update {
            WindowsPcRemoteState(
                endpoints = it.endpoints,
                selectedEndpointId = target.id,
                isPaired = target.isPaired,
                activeTab = it.activeTab,
                shellType = it.shellType,
            )
        }
    }

    fun removeEndpoint(id: String) {
        val remaining = _state.value.endpoints.filterNot { it.id == id }
        store.saveEndpoints(remaining)
        val next = remaining.firstOrNull()
        store.saveSelectedId(next?.id)
        stopLivePolling()
        activeClient = next?.let { clientFactory(it.toRemoteDeviceEndpoint()) }
        _state.update {
            WindowsPcRemoteState(endpoints = remaining, selectedEndpointId = next?.id, isPaired = next?.isPaired == true, activeTab = it.activeTab)
        }
    }

    fun configureDraftHost(
        host: String,
        port: Int = RemoteDeviceEndpoint.DEFAULT_PORT,
        mcpPort: Int = RemoteDeviceEndpoint.DEFAULT_MCP_PORT,
        deviceName: String = "",
        useTls: Boolean = false,
    ) {
        val cleanHost = host.trim().ifEmpty { return }
        val existing = _state.value.endpoints.firstOrNull { it.host.equals(cleanHost, ignoreCase = true) && it.port == port }
        val endpoint = existing?.copy(
            deviceName = deviceName.trim().ifBlank { existing.deviceName },
            mcpPort = mcpPort.coerceIn(1, 65535),
            useTls = useTls,
        ) ?: PairedPcEndpoint(
            id = "${cleanHost.lowercase()}:$port",
            deviceName = deviceName.trim().ifBlank { cleanHost },
            host = cleanHost,
            port = port.coerceIn(1, 65535),
            mcpPort = mcpPort.coerceIn(1, 65535),
            useTls = useTls,
        )
        saveEndpoint(endpoint, select = true)
    }

    suspend fun pair(
        pin: String,
        hostOverride: String? = null,
        portOverride: Int? = null,
        mcpPortOverride: Int? = null,
        deviceNameOverride: String? = null,
        useTlsOverride: Boolean? = null,
    ): Result<String> {
        val trimmedPin = pin.trim()
        if (trimmedPin.isEmpty()) return failBadInput("Enter the 6-digit pairing PIN.", "Pairing")
        val base = _state.value.selectedEndpoint
        val targetHost = hostOverride?.trim()?.takeIf { it.isNotEmpty() } ?: base?.host.orEmpty()
        if (targetHost.isEmpty()) return failBadInput("Enter the Windows PC hostname or IP address.", "Pairing")
        val port = (portOverride ?: base?.port ?: RemoteDeviceEndpoint.DEFAULT_PORT).coerceIn(1, 65535)
        val draft = PairedPcEndpoint(
            id = "${targetHost.lowercase()}:$port",
            deviceName = deviceNameOverride?.trim()?.takeIf { it.isNotEmpty() } ?: base?.deviceName ?: targetHost,
            host = targetHost,
            port = port,
            mcpPort = (mcpPortOverride ?: base?.mcpPort ?: RemoteDeviceEndpoint.DEFAULT_MCP_PORT).coerceIn(1, 65535),
            useTls = useTlsOverride ?: base?.useTls ?: false,
            deviceId = base?.deviceId.orEmpty(),
        )
        saveEndpoint(draft, select = true)
        val client = requireClient() ?: return failBadInput("No PC configured.", "Pairing")
        _state.update { it.copy(pairingInProgress = true, pairingStatus = "Pairing with ${draft.deviceName}...", banner = null) }
        return client.pair(trimmedPin).onSuccess { token ->
            val info = client.fetchInfo().getOrNull()
            val paired = draft.copy(
                bearerToken = token,
                deviceId = info?.deviceId?.ifBlank { draft.deviceId } ?: draft.deviceId,
                deviceName = info?.deviceName?.ifBlank { draft.deviceName } ?: draft.deviceName,
            )
            saveEndpoint(paired, select = true)
            _state.update {
                it.copy(
                    pairingInProgress = false,
                    pairingStatus = "Paired with ${paired.deviceName}",
                    isPaired = true,
                    info = info ?: it.info,
                    actionFeedback = "Paired successfully",
                )
            }
            refreshVitals()
        }.onFailure { err ->
            _state.update { it.copy(pairingInProgress = false, pairingStatus = "Pairing failed") }
            recordError(err, "Pairing")
        }
    }

    suspend fun refreshInfo() {
        val client = requireClient() ?: return
        client.fetchInfo().onSuccess { info -> _state.update { it.copy(info = info) } }.onFailure { recordError(it, "Device info") }
    }

    suspend fun refreshVitals() {
        val client = requireClient() ?: return
        _state.update { it.copy(isLoading = true) }
        client.fetchVitals()
            .onSuccess { vitals ->
                _state.update { it.copy(vitals = vitals, isLoading = false, banner = if (it.banner?.isUnauthorized == true) null else it.banner) }
            }
            .onFailure {
                _state.update { st -> st.copy(isLoading = false) }
                recordError(it, "Vitals")
            }
        probeMcpStatus(client.mcpUrl())
    }

    suspend fun refreshScreenshot(telegramApproved: Boolean = true) {
        val client = requireClient() ?: return
        client.fetchScreenshotJpeg(telegramApproved)
            .onSuccess { bytes -> _state.update { it.copy(screenshotBytes = bytes, screenshotUpdatedMs = System.currentTimeMillis()) } }
            .onFailure { err ->
                recordError(err, "Screen capture")
                if (err is RemoteError.ApprovalRequired || err is RemoteError.KillSwitchActive || err is RemoteError.Unauthorized) {
                    stopLivePolling()
                }
            }
    }

    suspend fun sendInput(event: RemoteInputEvent, telegramApproved: Boolean = false) {
        val client = requireClient() ?: return
        client.sendInput(event, telegramApproved)
            .onSuccess { res -> _state.update { it.copy(actionFeedback = res.message.ifBlank { "Sent ${event.action}" }) } }
            .onFailure { recordError(it, "Input (${event.action})") }
    }

    suspend fun listWindows() {
        val client = requireClient() ?: return
        client.listWindows().onSuccess { list -> _state.update { it.copy(windows = list) } }.onFailure { recordError(it, "List windows") }
    }

    suspend fun windowAction(
        action: String,
        target: String,
        x: Int? = null,
        y: Int? = null,
        width: Int? = null,
        height: Int? = null,
        telegramApproved: Boolean = false,
    ) {
        val client = requireClient() ?: return
        client.windowAction(action, target, x, y, width, height, telegramApproved)
            .onSuccess { res ->
                _state.update { it.copy(actionFeedback = res.message.ifBlank { "Window $action ok" }) }
                listWindows()
            }
            .onFailure { recordError(it, "Window $action") }
    }

    suspend fun listProcesses() {
        val client = requireClient() ?: return
        client.listProcesses().onSuccess { list -> _state.update { it.copy(processes = list) } }.onFailure { recordError(it, "List processes") }
    }

    suspend fun killProcess(pid: Int, force: Boolean = false, telegramApproved: Boolean = false) {
        val client = requireClient() ?: return
        client.killProcess(pid, force, telegramApproved)
            .onSuccess { res ->
                _state.update { it.copy(actionFeedback = res.message.ifBlank { "Stopped PID $pid" }) }
                listProcesses()
            }
            .onFailure { recordError(it, "Kill PID $pid") }
    }

    suspend fun listFiles(path: String = _state.value.currentPath) {
        val client = requireClient() ?: return
        val normalized = path.trim().ifEmpty { "." }
        client.listFiles(normalized)
            .onSuccess { entries ->
                val sorted = entries.sortedWith(compareByDescending<RemoteFileEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
                _state.update { it.copy(currentPath = normalized, fileEntries = sorted) }
            }
            .onFailure { recordError(it, "List files") }
    }

    suspend fun readFile(path: String) {
        val client = requireClient() ?: return
        client.readFile(path)
            .onSuccess { content -> _state.update { it.copy(selectedFilePath = path, selectedFileContent = content) } }
            .onFailure { recordError(it, "Read file") }
    }

    suspend fun writeFile(path: String, content: String, overwrite: Boolean = true, telegramApproved: Boolean = false) {
        val client = requireClient() ?: return
        client.writeFile(path, content, overwrite, telegramApproved)
            .onSuccess { res ->
                _state.update { it.copy(actionFeedback = res.message.ifBlank { "Saved $path" }, selectedFilePath = path, selectedFileContent = content) }
                listFiles(_state.value.currentPath)
            }
            .onFailure { recordError(it, "Write file") }
    }

    suspend fun deleteFile(path: String, telegramApproved: Boolean = false) {
        val client = requireClient() ?: return
        client.deleteFile(path, telegramApproved)
            .onSuccess { res ->
                _state.update {
                    it.copy(
                        actionFeedback = res.message.ifBlank { "Deleted $path" },
                        selectedFilePath = if (it.selectedFilePath == path) null else it.selectedFilePath,
                        selectedFileContent = if (it.selectedFilePath == path) null else it.selectedFileContent,
                    )
                }
                listFiles(_state.value.currentPath)
            }
            .onFailure { recordError(it, "Delete file") }
    }

    suspend fun runShell(command: String, shell: String = _state.value.shellType, timeoutSeconds: Int = 30, telegramApproved: Boolean = false) {
        val client = requireClient() ?: return
        val trimmed = command.trim().ifEmpty { return }
        client.runShell(trimmed, shell, timeoutSeconds, telegramApproved)
            .onSuccess { result ->
                _state.update {
                    it.copy(
                        lastShellResult = result,
                        shellHistory = (listOf(result) + it.shellHistory).take(MAX_SHELL_HISTORY),
                        actionFeedback = "Exit ${result.exitCode} (${result.durationMs}ms)",
                    )
                }
            }
            .onFailure { recordError(it, "Shell ($shell)") }
    }

    suspend fun getClipboard(): Result<String> {
        val client = requireClient() ?: return failBadInput("No PC configured.", "Get clipboard")
        return client.getClipboard()
            .onSuccess { text -> _state.update { it.copy(remoteClipboard = text, actionFeedback = "Clipboard fetched") } }
            .onFailure { recordError(it, "Get clipboard") }
    }

    suspend fun setClipboard(text: String, telegramApproved: Boolean = false) {
        val client = requireClient() ?: return
        client.setClipboard(text, telegramApproved)
            .onSuccess { res -> _state.update { it.copy(remoteClipboard = text, actionFeedback = res.message.ifBlank { "Clipboard sent" }) } }
            .onFailure { recordError(it, "Set clipboard") }
    }

    suspend fun sendNotification(title: String, message: String) {
        val client = requireClient() ?: return
        client.sendNotification(title.trim(), message.trim())
            .onSuccess { res -> _state.update { it.copy(actionFeedback = res.message.ifBlank { "Toast sent" }) } }
            .onFailure { recordError(it, "Send notification") }
    }

    suspend fun systemAction(action: String, params: JSONObject = JSONObject(), telegramApproved: Boolean = false) {
        val client = requireClient() ?: return
        client.systemAction(action, params, telegramApproved)
            .onSuccess { res -> _state.update { it.copy(actionFeedback = res.message.ifBlank { "System action '$action' sent" }) } }
            .onFailure { recordError(it, "System ($action)") }
    }

    suspend fun launchApp(target: String, telegramApproved: Boolean = false) {
        val client = requireClient() ?: return
        val clean = target.trim().ifEmpty { return }
        client.launchApp(clean, telegramApproved)
            .onSuccess { res -> _state.update { it.copy(actionFeedback = res.message.ifBlank { "Launched $clean" }) } }
            .onFailure { recordError(it, "Launch app") }
    }

    suspend fun listApps() {
        val client = requireClient() ?: return
        client.listApps().onSuccess { apps -> _state.update { it.copy(apps = apps) } }.onFailure { recordError(it, "List apps") }
    }

    fun setLivePolling(enabled: Boolean, telegramApproved: Boolean = false) {
        _state.update { it.copy(isLivePolling = enabled) }
        if (enabled && _state.value.activeTab == PcRemoteTab.SCREEN && _state.value.isPaired) startLivePolling(telegramApproved)
        else stopLivePolling()
    }

    fun startLivePolling(telegramApproved: Boolean = false) {
        if (pollJob?.isActive == true || !_state.value.isPaired) return
        _state.update { it.copy(isLivePolling = true) }
        pollJob = scope.launch {
            while (isActive) {
                refreshScreenshot(telegramApproved = telegramApproved)
                delay(pollIntervalMs.coerceAtLeast(400L))
            }
        }
    }

    fun stopLivePolling() {
        pollJob?.cancel()
        pollJob = null
        _state.update { if (it.isLivePolling) it.copy(isLivePolling = false) else it }
    }

    fun close() {
        stopLivePolling()
        if (ownsScope) scope.cancel()
    }

    private suspend fun probeMcpStatus(mcpUrl: String) {
        val status = withContext(Dispatchers.IO) {
            val req = Request.Builder().url(mcpUrl).head().build()
            try {
                mcpProbeClient.newCall(req).execute().use { resp ->
                    if (resp.code in 200..499) "Reachable (HTTP ${resp.code}) · $mcpUrl" else "HTTP ${resp.code} · $mcpUrl"
                }
            } catch (err: IOException) {
                "Offline (${err.javaClass.simpleName}) · $mcpUrl"
            }
        }
        _state.update { it.copy(mcpStatusText = status) }
    }

    private fun failBadInput(message: String, actionLabel: String): Result<String> {
        val err = RemoteError.BadResponse(400, message)
        recordError(err, actionLabel)
        return Result.failure(err)
    }

    private fun requireClient(): RemoteDeviceClient? = activeClient ?: run {
        recordError(RemoteError.BadResponse(400, "No Windows PC endpoint configured. Pair a PC first."), "Connection")
        null
    }

    private fun recordError(err: Throwable, actionLabel: String) {
        val remoteErr = err as? RemoteError ?: RemoteError.NetworkError(err.message ?: "Unexpected failure", err)
        FaserfLogger.w(TAG, "$actionLabel failed: ${remoteErr.javaClass.simpleName} - ${remoteErr.message}")
        val banner = mapRemoteErrorToBanner(remoteErr, actionLabel)
        _state.update { it.copy(lastError = remoteErr, banner = banner, actionFeedback = banner.title) }
    }

    companion object {
        private const val TAG = "WindowsPcRemote"
        private const val DEFAULT_POLL_INTERVAL_MS = 1_500L
        private const val MAX_SHELL_HISTORY = 25

        fun mapErrorToBanner(error: RemoteError, actionLabel: String): PcRemoteBanner =
            mapRemoteErrorToBanner(error, actionLabel)
    }
}
