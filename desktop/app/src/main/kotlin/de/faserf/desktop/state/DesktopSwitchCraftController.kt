// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.windows.AuthenticodeSignRequest
import de.faserf.desktop.windows.CertStoreLocation
import de.faserf.desktop.windows.CommandExecutionResult
import de.faserf.desktop.windows.DetectionEvaluation
import de.faserf.desktop.windows.DetectionRule
import de.faserf.desktop.windows.HelpSwitchCapture
import de.faserf.desktop.windows.PackagingResult
import de.faserf.desktop.windows.SapPackageCommand
import de.faserf.desktop.windows.WindowsPackagingBridge
import de.faserf.desktop.windows.WingetScope
import de.faserf.desktop.windows.WsbConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.Path

/** Immutable UI state snapshot for the SwitchCraft Desktop virtual app. */
data class SwitchCraftUiState(
    val busy: Boolean = false,
    val lastOutput: String = "",
    val lastWsbPath: String = "",
    val lastError: String? = null,
    val lastHistoryJson: String = "",
    val lastWingetSearchJson: String = "",
    val lastCommunityJson: String = "",
    val lastLibraryJson: String = "",
    val lastStacksJson: String = "",
    val lastIntuneJson: String = "",
    val helpCaptures: List<HelpSwitchCapture> = emptyList(),
    val agentRunning: Boolean = false,
    val agentRegistered: Boolean = false,
    val agentId: String = "",
    val agentTasksHandled: Int = 0,
)

/**
 * Controller for the SwitchCraft Desktop `.exe` packaging Virtual App.
 * Wraps local [WindowsPackagingBridge] operations, Hub `/api/v1/switchcraft/` APIs,
 * background HTTP long-poll Windows-agent registration/execution, and Companion WS relay dispatch.
 */
class DesktopSwitchCraftController(
    val bridge: WindowsPackagingBridge = WindowsPackagingBridge(),
    private val http: OkHttpClient = OkHttpClient(),
    private val hubBaseUrlProvider: () -> String = { "" },
    private val hubTokenProvider: () -> String = { "" },
) {
    private val _state = MutableStateFlow(SwitchCraftUiState())
    val state: StateFlow<SwitchCraftUiState> = _state.asStateFlow()
    @Volatile private var agentJob: Job? = null

    fun evaluateDetectionRule(rule: DetectionRule): PackagingResult<DetectionEvaluation> =
        bridge.evaluateDetectionRule(rule).also { res ->
            recordResult("evaluateDetectionRule", res) { ev ->
                "detected=${ev.detected} · ${ev.detail}${ev.observedValue?.let { " (observed=$it)" }.orEmpty()}"
            }
        }

    fun signScript(request: AuthenticodeSignRequest): PackagingResult<CommandExecutionResult> =
        bridge.signScript(request).also { recordResult("signScript", it, ::formatCommandResult) }

    fun wingetInstall(id: String, silent: Boolean = true, scope: WingetScope? = null): PackagingResult<CommandExecutionResult> =
        bridge.wingetInstall(id = id, silent = silent, scope = scope).also { recordResult("wingetInstall", it, ::formatCommandResult) }

    fun wingetList(query: String? = null): PackagingResult<CommandExecutionResult> =
        bridge.wingetList(query = query).also { recordResult("wingetList", it, ::formatCommandResult) }

    fun wingetValidate(manifestDir: String): PackagingResult<CommandExecutionResult> =
        bridge.wingetValidate(manifestDir = manifestDir).also { recordResult("wingetValidate", it, ::formatCommandResult) }

    fun discoverHelpSwitches(
        executablePath: String,
        perFlagTimeoutMillis: Long = WindowsPackagingBridge.DEFAULT_HELP_FLAG_TIMEOUT_MILLIS,
    ): PackagingResult<List<HelpSwitchCapture>> = bridge.discoverHelpSwitches(executablePath, perFlagTimeoutMillis).also { result ->
        if (result is PackagingResult.Ok) {
            _state.update {
                it.copy(
                    helpCaptures = result.value,
                    lastOutput = result.value.joinToString("\n") { c ->
                        "${c.flag} (exit=${c.exitCode}, timedOut=${c.timedOut}): ${c.stdout.ifBlank { c.stderr }.take(120)}"
                    },
                    lastError = null,
                )
            }
        } else {
            recordResult("discoverHelpSwitches", result) { it.toString() }
        }
    }

    fun buildWsbXml(config: WsbConfig): String = WindowsPackagingBridge.buildWsbXml(config).also { xml ->
        _state.update { it.copy(lastOutput = xml, lastError = null) }
    }

    fun writeWsbFile(path: Path, config: WsbConfig): Result<Path> = runCatching {
        WindowsPackagingBridge.writeWsbFile(path, config)
    }.onSuccess { written ->
        _state.update { it.copy(lastWsbPath = written.toString(), lastOutput = "Wrote $written", lastError = null) }
    }.onFailure { err ->
        _state.update { it.copy(lastError = err.message ?: "Failed to write .wsb file") }
    }

    fun launchSandbox(wsbPath: String): PackagingResult<CommandExecutionResult> =
        bridge.launchSandbox(wsbPath).also { recordResult("launchSandbox", it, ::formatCommandResult) }

    fun buildSapArgs(command: SapPackageCommand, executablePath: String = WindowsPackagingBridge.DEFAULT_SAP_ADMIN_EXE): List<String> =
        WindowsPackagingBridge.buildNwSapSetupAdminArgs(executablePath, command).also { args ->
            _state.update { it.copy(lastOutput = args.joinToString(" "), lastError = null) }
        }

    fun runNwSapSetupAdmin(command: SapPackageCommand, executablePath: String = WindowsPackagingBridge.DEFAULT_SAP_ADMIN_EXE): PackagingResult<CommandExecutionResult> =
        bridge.runNwSapSetupAdmin(command, executablePath).also { recordResult("runNwSapSetupAdmin", it, ::formatCommandResult) }

    // --- Hub Windows-Agent Registration & HTTP Task Polling Loop ---

    suspend fun registerWindowsAgent(
        agentId: String = defaultAgentId(),
        hostname: String = defaultHostname(),
        version: String = "0.5.0",
        capabilities: List<String> = CANONICAL_RELAY_ACTIONS,
    ): Result<JSONObject> {
        val body = JSONObject().put("agent_id", agentId).put("hostname", hostname)
            .put("platform", "windows").put("version", version).put("capabilities", JSONArray(capabilities))
        return hubPost("/api/v1/switchcraft/windows-agent/register", body, updateBusy = false)
            .onSuccess { _state.update { s -> s.copy(agentRegistered = true, agentId = agentId, lastError = null) } }
            .onFailure { err -> _state.update { s -> s.copy(agentRegistered = false, lastError = err.message ?: "Agent registration failed") } }
    }

    suspend fun pollAndExecuteAgentTasks(agentId: String = defaultAgentId()): Result<Int> = withContext(Dispatchers.IO) {
        val base = hubBaseUrlProvider().trim().trimEnd('/')
        if (base.isEmpty()) return@withContext Result.failure(IllegalStateException("Hub URL is not configured"))
        runCatching {
            val pollReq = Request.Builder().url("$base/api/v1/switchcraft/windows-agent/tasks/${encodeSeg(agentId)}").get().applyHubAuth().build()
            val raw = http.newCall(pollReq).execute().use { resp ->
                if (!resp.isSuccessful) error("Hub HTTP ${resp.code}")
                resp.body?.string().orEmpty()
            }
            var handled = 0
            for (task in parsePolledTasks(raw)) {
                val taskId = task.optString("task_id").ifBlank { task.optString("id") }.trim()
                val action = task.optString("action").trim()
                if (taskId.isEmpty() || action.isEmpty()) continue
                val result = handleRelayAction(action, task.optJSONObject("payload") ?: task)
                    .put("agent_id", agentId).put("task_id", taskId)
                val resReq = Request.Builder()
                    .url("$base/api/v1/switchcraft/windows-agent/results/${encodeSeg(taskId)}")
                    .post(result.toString().toRequestBody(JSON_MEDIA_TYPE)).applyHubAuth().build()
                http.newCall(resReq).execute().use { resp -> if (!resp.isSuccessful) error("Result submit HTTP ${resp.code}") }
                handled++
            }
            if (handled > 0) _state.update { s -> s.copy(agentTasksHandled = s.agentTasksHandled + handled) }
            handled
        }
    }

    fun startAgentLoop(
        scope: CoroutineScope,
        agentId: String = defaultAgentId(),
        hostname: String = defaultHostname(),
        pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS,
        capabilities: List<String> = CANONICAL_RELAY_ACTIONS,
    ): Job {
        stopAgentLoop()
        _state.update { it.copy(agentRunning = true, agentId = agentId, lastError = null) }
        return scope.launch(Dispatchers.IO) {
            var registered = false
            try {
                while (isActive) {
                    if (!registered) {
                        registered = registerWindowsAgent(agentId, hostname, capabilities = capabilities).isSuccess
                        if (!registered) { delay(pollIntervalMs.coerceAtLeast(500L)); continue }
                    }
                    pollAndExecuteAgentTasks(agentId).onFailure { err ->
                        _state.update { it.copy(lastError = err.message ?: "Agent poll failed") }
                        if (err.message?.contains("404") == true) registered = false
                    }
                    delay(pollIntervalMs.coerceAtLeast(250L))
                }
            } finally {
                _state.update { it.copy(agentRunning = false) }
            }
        }.also { agentJob = it }
    }

    fun stopAgentLoop() {
        agentJob?.cancel()
        agentJob = null
        _state.update { it.copy(agentRunning = false) }
    }

    // --- Hub /api/v1/switchcraft/* cross-platform APIs ---

    suspend fun analyzeWithHub(file: File, checkVt: Boolean = false, recordHistory: Boolean = true): Result<JSONObject> =
        uploadFileMultipart("/api/v1/switchcraft/analyze", file) {
            addFormDataPart("check_vt", checkVt.toString())
            addFormDataPart("record_history", recordHistory.toString())
        }

    suspend fun buildIntunewinHub(file: File, setupFile: String? = null, packageName: String? = null, returnBase64: Boolean = true): Result<JSONObject> =
        uploadFileMultipart("/api/v1/switchcraft/intunewin", file) {
            addFormDataPart("return_base64", returnBase64.toString())
            if (!setupFile.isNullOrBlank()) addFormDataPart("setup_file", setupFile.trim())
            if (!packageName.isNullOrBlank()) addFormDataPart("package_name", packageName.trim())
        }

    suspend fun generateWithHub(generator: String, payload: JSONObject): Result<JSONObject> {
        val norm = generator.trim().lowercase()
        if (norm !in SUPPORTED_GENERATORS) {
            return Result.failure(IllegalArgumentException("Unsupported generator '$generator'; expected one of $SUPPORTED_GENERATORS"))
        }
        return hubPost("/api/v1/switchcraft/generate/${encodeSeg(norm)}", payload)
    }

    suspend fun fetchIntuneApps(filterQuery: String? = null): Result<JSONObject> =
        hubGet("/api/v1/switchcraft/intune/apps${querySuffix("filter_query", filterQuery)}")
            .onSuccess { j -> _state.update { it.copy(lastIntuneJson = j.toString(2)) } }

    suspend fun generateIntuneHub(payload: JSONObject): Result<JSONObject> =
        hubPost("/api/v1/switchcraft/intune/apps", payload)
            .onSuccess { j -> _state.update { it.copy(lastIntuneJson = j.toString(2)) } }

    suspend fun fetchEntraGroups(filterQuery: String? = null): Result<JSONObject> =
        hubGet("/api/v1/switchcraft/entra/groups${querySuffix("filter_query", filterQuery)}")
            .onSuccess { j -> _state.update { it.copy(lastIntuneJson = j.toString(2)) } }

    suspend fun searchCommunitySwitches(query: String): Result<JSONObject> =
        hubGet("/api/v1/switchcraft/community-switches?q=${encodeSeg(query)}")
            .onSuccess { j -> _state.update { it.copy(lastCommunityJson = j.toString(2)) } }

    suspend fun fetchHubHistory(): Result<JSONObject> =
        hubGet("/api/v1/switchcraft/history").onSuccess { j -> _state.update { it.copy(lastHistoryJson = j.toString(2)) } }

    suspend fun fetchLibrary(): Result<JSONObject> =
        hubGet("/api/v1/switchcraft/library").onSuccess { j -> _state.update { it.copy(lastLibraryJson = j.toString(2)) } }

    suspend fun fetchStacks(): Result<JSONObject> =
        hubGet("/api/v1/switchcraft/stacks").onSuccess { j -> _state.update { it.copy(lastStacksJson = j.toString(2)) } }

    suspend fun searchWingetHub(query: String): Result<JSONObject> =
        hubGet("/api/v1/switchcraft/winget/search?q=${encodeSeg(query)}")
            .onSuccess { j -> _state.update { it.copy(lastWingetSearchJson = j.toString(2)) } }

    // --- Relay Action Dispatch (all 8 canonical actions + aliases) ---

    fun handleRelayAction(action: String, payloadJson: JSONObject): JSONObject {
        val op = action.trim().lowercase()
        return runCatching {
            when (op) {
                "detect", "detection_rule", "evaluate_detection" -> {
                    val rule = DesktopSwitchCraftParsers.parseDetectionRule(payloadJson) ?: return errorJson(op, "Invalid detection rule payload")
                    packagingToJson(op, evaluateDetectionRule(rule)) { ev ->
                        JSONObject().put("detected", ev.detected).put("detail", ev.detail).put("observed_value", ev.observedValue ?: JSONObject.NULL)
                    }
                }
                "sign", "sign_script" -> {
                    val store = if (payloadJson.optString("cert_store").equals("local_machine", true)) CertStoreLocation.LOCAL_MACHINE else CertStoreLocation.CURRENT_USER
                    val req = AuthenticodeSignRequest(
                        scriptPath = payloadJson.optString("script_path").ifBlank { payloadJson.optString("path") },
                        certThumbprint = payloadJson.optString("cert_thumbprint").ifBlank { null },
                        certStoreLocation = store,
                        pfxPath = payloadJson.optString("pfx_path").ifBlank { null },
                        pfxPassword = payloadJson.optString("pfx_password").ifBlank { null },
                        timestampUrl = payloadJson.optString("timestamp_url").ifBlank { null },
                    )
                    packagingToJson(op, signScript(req), ::commandToJson)
                }
                "winget_install" -> {
                    val scope = when (payloadJson.optString("scope").lowercase()) {
                        "user" -> WingetScope.USER
                        "machine" -> WingetScope.MACHINE
                        else -> null
                    }
                    packagingToJson(op, wingetInstall(payloadJson.optString("id"), payloadJson.optBoolean("silent", true), scope), ::commandToJson)
                }
                "winget_list" -> packagingToJson(op, wingetList(payloadJson.optString("query").ifBlank { null }), ::commandToJson)
                "winget_validate" -> packagingToJson(op, wingetValidate(payloadJson.optString("manifest_dir").ifBlank { payloadJson.optString("path") }), ::commandToJson)
                "brute_force_help", "discover_help_switches" -> {
                    val timeout = payloadJson.optLong("per_flag_timeout_ms", WindowsPackagingBridge.DEFAULT_HELP_FLAG_TIMEOUT_MILLIS)
                    val exe = payloadJson.optString("executable_path").ifBlank { payloadJson.optString("path") }
                    packagingToJson(op, discoverHelpSwitches(exe, timeout)) { list ->
                        JSONObject().put("captures", JSONArray().apply {
                            list.forEach { c ->
                                put(JSONObject().put("flag", c.flag).put("exit_code", c.exitCode).put("stdout", c.stdout).put("stderr", c.stderr).put("timed_out", c.timedOut))
                            }
                        })
                    }
                }
                "build_wsb" -> JSONObject().put("ok", true).put("action", op).put("xml", buildWsbXml(DesktopSwitchCraftParsers.parseWsbConfig(payloadJson)))
                "write_wsb" -> {
                    val pathStr = payloadJson.optString("path").trim()
                    if (pathStr.isEmpty()) return errorJson(op, "Missing path")
                    writeWsbFile(Path.of(pathStr), DesktopSwitchCraftParsers.parseWsbConfig(payloadJson)).fold(
                        onSuccess = { p -> JSONObject().put("ok", true).put("action", op).put("path", p.toString()) },
                        onFailure = { e -> errorJson(op, e.message ?: "Write failed") },
                    )
                }
                "launch_sandbox" -> packagingToJson(op, launchSandbox(payloadJson.optString("path").ifBlank { payloadJson.optString("wsb_path") }), ::commandToJson)
                "sap_admin", "sap_args", "sap_run" -> {
                    val cmd = DesktopSwitchCraftParsers.parseSapCommand(payloadJson) ?: return errorJson(op, "Invalid SAP command payload")
                    val exe = payloadJson.optString("executable_path").ifBlank { WindowsPackagingBridge.DEFAULT_SAP_ADMIN_EXE }
                    if (op == "sap_args" || payloadJson.optBoolean("dry_run", false)) {
                        JSONObject().put("ok", true).put("action", op).put("args", JSONArray(buildSapArgs(cmd, exe)))
                    } else {
                        packagingToJson(op, runNwSapSetupAdmin(cmd, exe), ::commandToJson)
                    }
                }
                else -> errorJson(op, "Unknown switchcraft action: $op")
            }
        }.getOrElse { err -> errorJson(op, err.message ?: "Relay action failed") }
    }

    // --- HTTP & Formatting Helpers ---

    private suspend fun uploadFileMultipart(path: String, file: File, extra: MultipartBody.Builder.() -> Unit): Result<JSONObject> {
        if (!file.exists() || !file.isFile) {
            val msg = "Installer file not found: ${file.path}"
            _state.update { it.copy(lastError = msg) }
            return Result.failure(IllegalArgumentException(msg))
        }
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", file.name, file.asRequestBody(OCTET_MEDIA_TYPE))
            .apply(extra)
            .build()
        return executeHubRequest(path, updateBusy = true) { url -> Request.Builder().url(url).post(body).applyHubAuth().build() }
    }

    private suspend fun hubGet(path: String): Result<JSONObject> =
        executeHubRequest(path, updateBusy = true) { url -> Request.Builder().url(url).get().applyHubAuth().build() }

    private suspend fun hubPost(path: String, payload: JSONObject, updateBusy: Boolean = true): Result<JSONObject> =
        executeHubRequest(path, updateBusy = updateBusy) { url ->
            Request.Builder().url(url).post(payload.toString().toRequestBody(JSON_MEDIA_TYPE)).applyHubAuth().build()
        }

    private suspend fun executeHubRequest(path: String, updateBusy: Boolean, buildRequest: (String) -> Request): Result<JSONObject> =
        withContext(Dispatchers.IO) {
            val base = hubBaseUrlProvider().trim().trimEnd('/')
            if (base.isEmpty()) return@withContext Result.failure(IllegalStateException("Hub URL is not configured"))
            if (updateBusy) _state.update { it.copy(busy = true, lastError = null) }
            val res = runCatching {
                http.newCall(buildRequest("$base$path")).execute().use { resp ->
                    if (!resp.isSuccessful) error("Hub HTTP ${resp.code}")
                    val raw = resp.body?.string().orEmpty()
                    if (raw.isBlank()) JSONObject() else JSONObject(raw)
                }
            }
            if (updateBusy) {
                _state.update { s -> s.copy(busy = false, lastOutput = res.getOrNull()?.toString(2) ?: s.lastOutput, lastError = res.exceptionOrNull()?.message) }
            }
            res
        }

    private fun parsePolledTasks(raw: String): List<JSONObject> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        val arr = if (trimmed.startsWith("[")) JSONArray(trimmed) else {
            val obj = JSONObject(trimmed)
            obj.optJSONArray("tasks") ?: obj.optJSONObject("task")?.let { JSONArray().put(it) } ?: JSONArray()
        }
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    private fun Request.Builder.applyHubAuth(): Request.Builder = apply {
        hubTokenProvider().trim().takeIf { it.isNotEmpty() }?.let { header("Authorization", "Bearer $it") }
    }

    private fun <T> recordResult(op: String, result: PackagingResult<T>, formatOk: (T) -> String) {
        when (result) {
            is PackagingResult.Ok -> _state.update { it.copy(lastOutput = formatOk(result.value), lastError = null) }
            is PackagingResult.UnsupportedPlatform -> _state.update { it.copy(lastError = result.message, lastOutput = result.message) }
            is PackagingResult.Failure -> _state.update {
                val msg = "$op failed: ${result.message}${result.detail.takeIf(String::isNotBlank)?.let { d -> " ($d)" }.orEmpty()}"
                it.copy(lastError = msg, lastOutput = msg)
            }
        }
    }

    private fun <T> packagingToJson(op: String, result: PackagingResult<T>, encodeOk: (T) -> JSONObject): JSONObject = when (result) {
        is PackagingResult.Ok -> JSONObject().put("ok", true).put("action", op).put("result", encodeOk(result.value))
        is PackagingResult.UnsupportedPlatform -> JSONObject().put("ok", false).put("action", op).put("unsupported_platform", true).put("error", result.message)
        is PackagingResult.Failure -> JSONObject().put("ok", false).put("action", op).put("error", result.message).put("exit_code", result.exitCode ?: JSONObject.NULL).put("detail", result.detail)
    }

    private fun errorJson(op: String, message: String): JSONObject = JSONObject().put("ok", false).put("action", op).put("error", message)
    private fun commandToJson(res: CommandExecutionResult): JSONObject = JSONObject().put("exit_code", res.exitCode).put("stdout", res.stdout).put("stderr", res.stderr).put("timed_out", res.timedOut)
    private fun formatCommandResult(res: CommandExecutionResult): String = "exit=${res.exitCode} timedOut=${res.timedOut}\n${res.stdout}${if (res.stderr.isNotBlank()) "\n[stderr]\n${res.stderr}" else ""}".trim()
    private fun querySuffix(name: String, value: String?): String = value?.takeIf { it.isNotBlank() }?.let { "?$name=${encodeSeg(it)}" }.orEmpty()
    private fun defaultHostname(): String = runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("desktop")
    private fun defaultAgentId(): String = "win-${defaultHostname().lowercase().replace(Regex("[^a-z0-9-]"), "-")}"
    private fun encodeSeg(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

    companion object {
        const val DEFAULT_POLL_INTERVAL_MS = 3_000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val OCTET_MEDIA_TYPE = "application/octet-stream".toMediaType()
        val CANONICAL_RELAY_ACTIONS: List<String> = listOf("detect", "sign", "winget_install", "winget_list", "winget_validate", "brute_force_help", "launch_sandbox", "sap_admin")
        val SUPPORTED_GENERATORS: Set<String> = setOf("ps", "psadt", "macos", "winget-manifest", "wsb")
    }
}
