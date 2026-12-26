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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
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
    val helpCaptures: List<HelpSwitchCapture> = emptyList(),
)

/**
 * Controller for the SwitchCraft Desktop `.exe` packaging Virtual App.
 * Wraps local [WindowsPackagingBridge] operations, optional Hub `/api/v1/switchcraft/`
 * cross-platform APIs, and Companion WS `switchcraft_relay` action dispatch.
 */
class DesktopSwitchCraftController(
    val bridge: WindowsPackagingBridge = WindowsPackagingBridge(),
    private val http: OkHttpClient = OkHttpClient(),
    private val hubBaseUrlProvider: () -> String = { "" },
    private val hubTokenProvider: () -> String = { "" },
) {
    private val _state = MutableStateFlow(SwitchCraftUiState())
    val state: StateFlow<SwitchCraftUiState> = _state.asStateFlow()

    fun evaluateDetectionRule(rule: DetectionRule): PackagingResult<DetectionEvaluation> {
        val result = bridge.evaluateDetectionRule(rule)
        recordResult("evaluateDetectionRule", result) { ev ->
            "detected=${ev.detected} · ${ev.detail}${ev.observedValue?.let { " (observed=$it)" }.orEmpty()}"
        }
        return result
    }

    fun signScript(request: AuthenticodeSignRequest): PackagingResult<CommandExecutionResult> {
        val result = bridge.signScript(request)
        recordResult("signScript", result, ::formatCommandResult)
        return result
    }

    fun wingetInstall(
        id: String,
        silent: Boolean = true,
        scope: WingetScope? = null,
    ): PackagingResult<CommandExecutionResult> {
        val result = bridge.wingetInstall(id = id, silent = silent, scope = scope)
        recordResult("wingetInstall", result, ::formatCommandResult)
        return result
    }

    fun wingetList(query: String? = null): PackagingResult<CommandExecutionResult> {
        val result = bridge.wingetList(query = query)
        recordResult("wingetList", result, ::formatCommandResult)
        return result
    }

    fun wingetValidate(manifestDir: String): PackagingResult<CommandExecutionResult> {
        val result = bridge.wingetValidate(manifestDir = manifestDir)
        recordResult("wingetValidate", result, ::formatCommandResult)
        return result
    }

    fun discoverHelpSwitches(
        executablePath: String,
        perFlagTimeoutMillis: Long = WindowsPackagingBridge.DEFAULT_HELP_FLAG_TIMEOUT_MILLIS,
    ): PackagingResult<List<HelpSwitchCapture>> {
        val result = bridge.discoverHelpSwitches(executablePath, perFlagTimeoutMillis)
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
        return result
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

    fun launchSandbox(wsbPath: String): PackagingResult<CommandExecutionResult> {
        val result = bridge.launchSandbox(wsbPath)
        recordResult("launchSandbox", result, ::formatCommandResult)
        return result
    }

    fun buildSapArgs(
        command: SapPackageCommand,
        executablePath: String = WindowsPackagingBridge.DEFAULT_SAP_ADMIN_EXE,
    ): List<String> = WindowsPackagingBridge.buildNwSapSetupAdminArgs(executablePath, command).also { args ->
        _state.update { it.copy(lastOutput = args.joinToString(" "), lastError = null) }
    }

    fun runNwSapSetupAdmin(
        command: SapPackageCommand,
        executablePath: String = WindowsPackagingBridge.DEFAULT_SAP_ADMIN_EXE,
    ): PackagingResult<CommandExecutionResult> {
        val result = bridge.runNwSapSetupAdmin(command, executablePath)
        recordResult("runNwSapSetupAdmin", result, ::formatCommandResult)
        return result
    }

    // --- Hub /api/v1/switchcraft/* cross-platform APIs ---

    suspend fun analyzeWithHub(payload: JSONObject): Result<JSONObject> =
        hubPost("/api/v1/switchcraft/analyze", payload)

    suspend fun generateWithHub(generator: String, payload: JSONObject): Result<JSONObject> =
        hubPost("/api/v1/switchcraft/generate/${encodeSeg(generator)}", payload)

    suspend fun generateIntuneHub(payload: JSONObject): Result<JSONObject> =
        hubPost("/api/v1/switchcraft/intune", payload)

    suspend fun fetchHubHistory(): Result<JSONObject> =
        hubGet("/api/v1/switchcraft/history").onSuccess { json ->
            _state.update { it.copy(lastHistoryJson = json.toString(2), lastOutput = json.toString(2), lastError = null) }
        }

    suspend fun searchWingetHub(query: String): Result<JSONObject> =
        hubGet("/api/v1/switchcraft/winget/search?q=${encodeSeg(query)}").onSuccess { json ->
            _state.update { it.copy(lastWingetSearchJson = json.toString(2), lastOutput = json.toString(2), lastError = null) }
        }

    /**
     * Executes an incoming Companion WS `switchcraft_relay` request locally and returns a
     * structured JSON response safe to send back over the relay channel.
     */
    fun handleRelayAction(action: String, payloadJson: JSONObject): JSONObject {
        val op = action.trim().lowercase()
        return runCatching {
            when (op) {
                "detection_rule", "evaluate_detection" -> {
                    val rule = DesktopSwitchCraftParsers.parseDetectionRule(payloadJson)
                        ?: return JSONObject().put("ok", false).put("action", op).put("error", "Invalid detection rule payload")
                    packagingToJson(op, evaluateDetectionRule(rule)) { ev ->
                        JSONObject()
                            .put("detected", ev.detected)
                            .put("detail", ev.detail)
                            .put("observed_value", ev.observedValue ?: JSONObject.NULL)
                    }
                }
                "sign_script" -> {
                    val store = if (payloadJson.optString("cert_store").equals("local_machine", true)) {
                        CertStoreLocation.LOCAL_MACHINE
                    } else {
                        CertStoreLocation.CURRENT_USER
                    }
                    val req = AuthenticodeSignRequest(
                        scriptPath = payloadJson.optString("script_path"),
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
                    packagingToJson(
                        op,
                        wingetInstall(payloadJson.optString("id"), payloadJson.optBoolean("silent", true), scope),
                        ::commandToJson,
                    )
                }
                "winget_list" -> packagingToJson(
                    op,
                    wingetList(payloadJson.optString("query").ifBlank { null }),
                    ::commandToJson,
                )
                "winget_validate" -> packagingToJson(
                    op,
                    wingetValidate(payloadJson.optString("manifest_dir")),
                    ::commandToJson,
                )
                "discover_help_switches" -> {
                    val timeout = payloadJson.optLong("per_flag_timeout_ms", WindowsPackagingBridge.DEFAULT_HELP_FLAG_TIMEOUT_MILLIS)
                    packagingToJson(op, discoverHelpSwitches(payloadJson.optString("executable_path"), timeout)) { list ->
                        JSONObject().put(
                            "captures",
                            JSONArray().apply {
                                list.forEach { c ->
                                    put(
                                        JSONObject()
                                            .put("flag", c.flag)
                                            .put("exit_code", c.exitCode)
                                            .put("stdout", c.stdout)
                                            .put("stderr", c.stderr)
                                            .put("timed_out", c.timedOut),
                                    )
                                }
                            },
                        )
                    }
                }
                "build_wsb" -> {
                    val xml = buildWsbXml(DesktopSwitchCraftParsers.parseWsbConfig(payloadJson))
                    JSONObject().put("ok", true).put("action", op).put("xml", xml)
                }
                "write_wsb" -> {
                    val pathStr = payloadJson.optString("path").trim()
                    if (pathStr.isEmpty()) {
                        return JSONObject().put("ok", false).put("action", op).put("error", "Missing path")
                    }
                    writeWsbFile(Path.of(pathStr), DesktopSwitchCraftParsers.parseWsbConfig(payloadJson)).fold(
                        onSuccess = { p -> JSONObject().put("ok", true).put("action", op).put("path", p.toString()) },
                        onFailure = { e -> JSONObject().put("ok", false).put("action", op).put("error", e.message ?: "Write failed") },
                    )
                }
                "launch_sandbox" -> packagingToJson(op, launchSandbox(payloadJson.optString("path")), ::commandToJson)
                "sap_args" -> {
                    val cmd = DesktopSwitchCraftParsers.parseSapCommand(payloadJson)
                        ?: return JSONObject().put("ok", false).put("action", op).put("error", "Invalid SAP command payload")
                    val exe = payloadJson.optString("executable_path").ifBlank { WindowsPackagingBridge.DEFAULT_SAP_ADMIN_EXE }
                    val args = buildSapArgs(cmd, exe)
                    JSONObject().put("ok", true).put("action", op).put("args", JSONArray(args))
                }
                "sap_run" -> {
                    val cmd = DesktopSwitchCraftParsers.parseSapCommand(payloadJson)
                        ?: return JSONObject().put("ok", false).put("action", op).put("error", "Invalid SAP command payload")
                    val exe = payloadJson.optString("executable_path").ifBlank { WindowsPackagingBridge.DEFAULT_SAP_ADMIN_EXE }
                    packagingToJson(op, runNwSapSetupAdmin(cmd, exe), ::commandToJson)
                }
                else -> JSONObject().put("ok", false).put("action", op).put("error", "Unknown switchcraft action: $op")
            }
        }.getOrElse { err ->
            JSONObject().put("ok", false).put("action", op).put("error", err.message ?: "Relay action failed")
        }
    }

    private suspend fun hubGet(path: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        val base = hubBaseUrlProvider().trim().trimEnd('/')
        if (base.isEmpty()) return@withContext Result.failure(IllegalStateException("Hub URL is not configured"))
        _state.update { it.copy(busy = true, lastError = null) }
        val res = runCatching {
            val req = Request.Builder().url("$base$path").get().applyHubAuth().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Hub HTTP ${resp.code}")
                val raw = resp.body?.string().orEmpty()
                if (raw.isBlank()) JSONObject() else JSONObject(raw)
            }
        }
        _state.update { s ->
            s.copy(
                busy = false,
                lastOutput = res.getOrNull()?.toString(2) ?: s.lastOutput,
                lastError = res.exceptionOrNull()?.message,
            )
        }
        res
    }

    private suspend fun hubPost(path: String, payload: JSONObject): Result<JSONObject> = withContext(Dispatchers.IO) {
        val base = hubBaseUrlProvider().trim().trimEnd('/')
        if (base.isEmpty()) return@withContext Result.failure(IllegalStateException("Hub URL is not configured"))
        _state.update { it.copy(busy = true, lastError = null) }
        val res = runCatching {
            val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url("$base$path").post(body).applyHubAuth().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Hub HTTP ${resp.code}")
                val raw = resp.body?.string().orEmpty()
                if (raw.isBlank()) JSONObject() else JSONObject(raw)
            }
        }
        _state.update { s ->
            s.copy(
                busy = false,
                lastOutput = res.getOrNull()?.toString(2) ?: s.lastOutput,
                lastError = res.exceptionOrNull()?.message,
            )
        }
        res
    }

    private fun Request.Builder.applyHubAuth(): Request.Builder {
        val tok = hubTokenProvider().trim()
        if (tok.isNotEmpty()) header("Authorization", "Bearer $tok")
        return this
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

    private fun <T> packagingToJson(op: String, result: PackagingResult<T>, encodeOk: (T) -> JSONObject): JSONObject =
        when (result) {
            is PackagingResult.Ok -> JSONObject().put("ok", true).put("action", op).put("result", encodeOk(result.value))
            is PackagingResult.UnsupportedPlatform -> JSONObject()
                .put("ok", false)
                .put("action", op)
                .put("unsupported_platform", true)
                .put("error", result.message)
            is PackagingResult.Failure -> JSONObject()
                .put("ok", false)
                .put("action", op)
                .put("error", result.message)
                .put("exit_code", result.exitCode ?: JSONObject.NULL)
                .put("detail", result.detail)
        }

    private fun commandToJson(res: CommandExecutionResult): JSONObject = JSONObject()
        .put("exit_code", res.exitCode)
        .put("stdout", res.stdout)
        .put("stderr", res.stderr)
        .put("timed_out", res.timedOut)

    private fun formatCommandResult(res: CommandExecutionResult): String =
        "exit=${res.exitCode} timedOut=${res.timedOut}\n${res.stdout}${if (res.stderr.isNotBlank()) "\n[stderr]\n${res.stderr}" else ""}".trim()

    private fun encodeSeg(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)
}
