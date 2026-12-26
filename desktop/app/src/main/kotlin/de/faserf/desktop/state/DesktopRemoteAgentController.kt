// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.companion.DesktopCompanionServer
import de.faserf.desktop.remote.ApprovalMode
import de.faserf.desktop.remote.RemoteAuditEntry
import de.faserf.desktop.remote.RemoteCompanionBridge
import de.faserf.desktop.remote.RemotePlatformHooks
import de.faserf.desktop.remote.RemotePolicyConfig
import de.faserf.desktop.remote.RemotePolicyEngine
import de.faserf.desktop.remote.RemoteTier
import de.faserf.desktop.remote.RemoteToolExecutor
import de.faserf.desktop.remote.TierPolicy
import de.faserf.desktop.remote.WindowsMcpServer
import de.faserf.desktop.windows.LauncherWindowsSupport
import de.faserf.desktop.windows.WindowsAccessibility
import de.faserf.desktop.windows.WindowsInputInjector
import de.faserf.desktop.windows.WindowsSystemControl
import de.faserf.desktop.windows.WindowsToastBridge
import de.faserf.remotecontrol.RemoteActionResult
import de.faserf.remotecontrol.RemoteDeviceClient
import de.faserf.remotecontrol.RemoteDeviceEndpoint
import de.faserf.remotecontrol.RemoteDeviceInfo
import de.faserf.remotecontrol.RemoteInputEvent
import de.faserf.remotecontrol.RemotePolicySnapshot
import de.faserf.remotecontrol.RemoteProcessInfo
import de.faserf.remotecontrol.RemoteShellResult
import de.faserf.remotecontrol.RemoteVitals
import de.faserf.remotecontrol.RemoteWindowInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.Closeable
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Pending local confirmation prompt triggered when a tier uses [ApprovalMode.LOCAL_PROMPT]. */
data class PendingRemoteApproval(
    val id: String,
    val caller: String,
    val tier: RemoteTier,
    val action: String,
    val requestedAtIso: String,
)

/** Observable Settings UI / Tray snapshot of the desktop Remote Agent + MCP runtime. */
data class DesktopRemoteAgentSnapshot(
    val enabled: Boolean = false,
    val running: Boolean = false,
    val preset: String = "default",
    val host: String = DesktopRemoteAgentController.DEFAULT_HOST,
    val mcpPort: Int = DesktopRemoteAgentController.DEFAULT_MCP_PORT,
    val companionPort: Int = DesktopCompanionServer.DEFAULT_PORT,
    val mcpBound: Boolean = false,
    val mcpBoundPort: Int = -1,
    val mcpBindError: String? = null,
    val mcpUrl: String = "",
    val companionMcpUrl: String = "",
    val policy: RemotePolicyConfig = RemotePolicyConfig(),
    val tokenFingerprint: String = "",
    val auditEntries: List<RemoteAuditEntry> = emptyList(),
    val pendingApproval: PendingRemoteApproval? = null,
    val toolCount: Int = 0,
)

private data class PersistedRemoteAgentConfig(
    val preset: String,
    val host: String,
    val mcpPort: Int,
    val token: String,
    val policy: RemotePolicyConfig,
)

/**
 * Lifecycle, policy, token, and audit coordinator for `de.faserf:desktop-remote-agent`
 * (`WindowsMcpServer` on `:8000` + `RemoteCompanionBridge` on Companion `:8765`).
 */
class DesktopRemoteAgentController(
    private val dataDir: Path = DesktopCache.dataDirectory(),
    private val initialPreset: String = "default",
    private val companionPort: Int = DesktopCompanionServer.DEFAULT_PORT,
    private val host: String = DEFAULT_HOST,
    private val requestedPortOverride: Int? = null,
    private val approvalTimeoutMs: Long = DEFAULT_APPROVAL_TIMEOUT_MS,
    private val platformHooksOverride: RemotePlatformHooks? = null,
    private val onLocalPromptShown: ((PendingRemoteApproval) -> Unit)? = null,
    private val onSnapshotChanged: ((DesktopRemoteAgentSnapshot) -> Unit)? = null,
) : Closeable {
    private val configFile: Path = dataDir.resolve(CONFIG_FILE_NAME)
    private val secureRandom = SecureRandom()
    private val lifecycleLock = Any()
    private val promptLock = Any()
    private val pendingFutureRef = AtomicReference<Pair<PendingRemoteApproval, CompletableFuture<Boolean>>?>(null)
    private var persisted: PersistedRemoteAgentConfig = loadOrInitConfig()

    val policyEngine: RemotePolicyEngine = RemotePolicyEngine(persisted.policy)
    val executor: RemoteToolExecutor = RemoteToolExecutor(policyEngine, platformHooksOverride ?: buildDefaultPlatformHooks())
    val companionBridge: RemoteCompanionBridge = RemoteCompanionBridge(
        executor = executor,
        telegramApprovalVerifier = { _, body -> body.optBoolean("telegram_approved", false) },
    )
    val androidRemoteHost: DesktopAndroidRemoteHost = DesktopAndroidRemoteHost()

    @Volatile private var _mcpServer: WindowsMcpServer = createMcpServer(persisted.token, persisted.host, persisted.mcpPort)
    val mcpServer: WindowsMcpServer get() = _mcpServer

    @Volatile private var running: Boolean = false
    @Volatile private var mcpBound: Boolean = false
    @Volatile private var mcpBoundPort: Int = -1
    @Volatile private var mcpBindError: String? = null

    private val _state = MutableStateFlow(buildSnapshot())
    val state: StateFlow<DesktopRemoteAgentSnapshot> = _state.asStateFlow()

    fun start(): DesktopRemoteAgentSnapshot = synchronized(lifecycleLock) {
        if (running) return@synchronized refreshSnapshotLocked()
        running = true
        if (policyEngine.config.enabled) bindMcpLocked() else clearBindStateLocked(null)
        refreshSnapshotLocked()
    }

    fun stop() = synchronized(lifecycleLock) {
        denyPending()
        runCatching { _mcpServer.close() }
        running = false
        clearBindStateLocked(null)
        refreshSnapshotLocked()
    }

    override fun close() {
        stop()
        if (activeInstance === this) activeInstance = null
    }

    fun toggleEnabled(): DesktopRemoteAgentSnapshot = setEnabled(!policyEngine.config.enabled)

    fun setEnabled(enabled: Boolean): DesktopRemoteAgentSnapshot = synchronized(lifecycleLock) {
        val nextPolicy = policyEngine.config.copy(enabled = enabled)
        policyEngine.updateConfig(nextPolicy)
        persisted = persisted.copy(policy = nextPolicy)
        saveConfigLocked(persisted)
        if (running) {
            if (enabled) rebindMcpLocked() else {
                denyPending()
                runCatching { _mcpServer.close() }
                clearBindStateLocked(null)
            }
        }
        refreshSnapshotLocked()
    }

    fun setTierMode(tier: RemoteTier, mode: ApprovalMode): DesktopRemoteAgentSnapshot = synchronized(lifecycleLock) {
        val cur = policyEngine.config
        applyPolicyLocked(
            when (tier) {
                RemoteTier.TIER_0_READ -> cur.copy(tier0 = cur.tier0.copy(approvalMode = mode))
                RemoteTier.TIER_1_INTERACTIVE -> cur.copy(tier1 = cur.tier1.copy(approvalMode = mode))
                RemoteTier.TIER_2_PRIVILEGED -> cur.copy(tier2 = cur.tier2.copy(approvalMode = mode))
            },
        )
    }

    fun setTierEnabled(tier: RemoteTier, enabled: Boolean): DesktopRemoteAgentSnapshot = synchronized(lifecycleLock) {
        val cur = policyEngine.config
        applyPolicyLocked(
            when (tier) {
                RemoteTier.TIER_0_READ -> cur.copy(tier0 = cur.tier0.copy(enabled = enabled))
                RemoteTier.TIER_1_INTERACTIVE -> cur.copy(tier1 = cur.tier1.copy(enabled = enabled))
                RemoteTier.TIER_2_PRIVILEGED -> cur.copy(tier2 = cur.tier2.copy(enabled = enabled))
            },
        )
    }

    fun setMcpPort(port: Int): DesktopRemoteAgentSnapshot = synchronized(lifecycleLock) {
        val safePort = port.coerceIn(1, 65535)
        val nextPolicy = policyEngine.config.copy(defaultMcpPort = safePort)
        policyEngine.updateConfig(nextPolicy)
        persisted = persisted.copy(mcpPort = safePort, policy = nextPolicy)
        saveConfigLocked(persisted)
        if (running && nextPolicy.enabled) rebindMcpLocked() else _mcpServer = createMcpServer(persisted.token, persisted.host, safePort)
        refreshSnapshotLocked()
    }

    fun applyPreset(preset: String): DesktopRemoteAgentSnapshot = synchronized(lifecycleLock) {
        val norm = normalizePreset(preset)
        val nextPolicy = presetPolicy(norm, persisted.mcpPort)
        policyEngine.updateConfig(nextPolicy)
        persisted = persisted.copy(preset = norm, policy = nextPolicy)
        saveConfigLocked(persisted)
        if (running) {
            if (nextPolicy.enabled) rebindMcpLocked() else {
                denyPending()
                runCatching { _mcpServer.close() }
                clearBindStateLocked(null)
            }
        }
        refreshSnapshotLocked()
    }

    fun rotateToken(): DesktopRemoteAgentSnapshot = synchronized(lifecycleLock) {
        val newToken = generateTokenHex()
        persisted = persisted.copy(token = newToken)
        saveConfigLocked(persisted)
        DesktopLog.i(TAG) { "Rotated remote-agent token (fingerprint=${tokenFingerprint(newToken)})" }
        if (running && policyEngine.config.enabled) rebindMcpLocked() else _mcpServer = createMcpServer(newToken, persisted.host, persisted.mcpPort)
        refreshSnapshotLocked()
    }

    /** Copies the raw Bearer token to the system clipboard without logging it. Returns its fingerprint or null. */
    fun copyMcpToken(): String? = runCatching {
        val token = persisted.token
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(token), null)
        tokenFingerprint(token)
    }.onFailure { err -> DesktopLog.w(TAG, err) { "Failed to copy MCP token to clipboard" } }.getOrNull()

    fun verifyBearerToken(candidate: String): Boolean {
        val expected = persisted.token
        if (expected.isEmpty() || candidate.isEmpty()) return false
        return MessageDigest.isEqual(expected.toByteArray(StandardCharsets.UTF_8), candidate.trim().toByteArray(StandardCharsets.UTF_8))
    }

    internal fun bearerTokenForDelegation(): String = persisted.token

    /** Persists policy edits made via Companion REST `/api/v1/remote/policy` and refreshes the StateFlow. */
    fun persistAndRefreshFromBridge(): DesktopRemoteAgentSnapshot = synchronized(lifecycleLock) {
        val latest = policyEngine.config
        persisted = persisted.copy(mcpPort = latest.defaultMcpPort, policy = latest)
        saveConfigLocked(persisted)
        refreshSnapshotLocked()
    }

    fun approvePending(): Boolean = resolvePending(approved = true)
    fun denyPending(): Boolean = resolvePending(approved = false)
    fun clearAuditLog() { policyEngine.clearAuditLog(); refreshSnapshot() }
    fun refreshSnapshot(): DesktopRemoteAgentSnapshot = synchronized(lifecycleLock) { refreshSnapshotLocked() }

    private fun resolvePending(approved: Boolean): Boolean {
        val pair = pendingFutureRef.getAndSet(null) ?: return false
        pair.second.complete(approved)
        refreshSnapshot()
        return true
    }

    private fun requestLocalApproval(caller: String, tier: RemoteTier, action: String): Boolean = synchronized(promptLock) {
        val prompt = PendingRemoteApproval(UUID.randomUUID().toString(), caller, tier, action, Instant.now().toString())
        val future = CompletableFuture<Boolean>()
        pendingFutureRef.set(prompt to future)
        refreshSnapshot()
        onLocalPromptShown?.invoke(prompt)
        try {
            future.get(approvalTimeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            false
        } finally {
            val cur = pendingFutureRef.get()
            if (cur?.first?.id == prompt.id) pendingFutureRef.compareAndSet(cur, null)
            refreshSnapshot()
        }
    }

    private fun applyPolicyLocked(updated: RemotePolicyConfig): DesktopRemoteAgentSnapshot {
        policyEngine.updateConfig(updated)
        persisted = persisted.copy(policy = updated)
        saveConfigLocked(persisted)
        return refreshSnapshotLocked()
    }

    private fun rebindMcpLocked() {
        runCatching { _mcpServer.close() }
        _mcpServer = createMcpServer(persisted.token, persisted.host, persisted.mcpPort)
        bindMcpLocked()
    }

    private fun bindMcpLocked() {
        try {
            val actualPort = _mcpServer.start()
            mcpBound = true
            mcpBoundPort = actualPort
            mcpBindError = null
            DesktopLog.i(TAG) { "WindowsMcpServer bound on ${persisted.host}:$actualPort (token=${tokenFingerprint(persisted.token)}, tools=${executor.tools.size})" }
        } catch (err: IOException) {
            clearBindStateLocked(err.message ?: "Port ${persisted.mcpPort} unavailable")
            DesktopLog.w(TAG, err) { "WindowsMcpServer could not bind :${persisted.mcpPort} ($mcpBindError); falling back to :$companionPort/mcp" }
        }
    }

    private fun clearBindStateLocked(error: String?) {
        mcpBound = false
        mcpBoundPort = -1
        mcpBindError = error
    }

    private fun createMcpServer(token: String, bindHost: String, port: Int): WindowsMcpServer = WindowsMcpServer(
        executor = executor,
        bearerToken = token,
        host = bindHost,
        port = port,
        serverName = "smarthome-launcher-desktop-mcp",
        telegramApprovalVerifier = { _, args -> args.optBoolean("telegram_approved", false) },
    )

    private fun buildDefaultPlatformHooks(): RemotePlatformHooks = RemotePlatformHooks(
        screenshotProvider = { format ->
            if (format.equals("jpeg", true) || format.equals("jpg", true)) {
                WindowsInputInjector.captureScreenJpeg()?.let { JSONObject().put("format", "jpeg").put("dataBase64", Base64.getEncoder().encodeToString(it)) }
            } else null
        },
        uiStateProvider = { includeScreenshot ->
            val tree = runCatching { JSONObject(WindowsAccessibility.captureUiTreeJson()) }
                .getOrElse { JSONObject().put("window_title", "").put("elements", emptyList<Any>()) }
            tree.put("activeWindow", WindowsSystemControl.readVitals().activeWindowTitle)
            if (includeScreenshot) {
                WindowsInputInjector.captureScreenJpeg()?.let {
                    tree.put("screenshot", JSONObject().put("format", "jpeg").put("dataBase64", Base64.getEncoder().encodeToString(it)))
                }
            }
            tree
        },
        inputHandler = { cmd ->
            if (!System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)) null
            else mapMcpInputToInjector(cmd)?.let { (action, params) ->
                JSONObject().put("ok", WindowsInputInjector.inject(action, params)).put("action", action)
            }
        },
        toastNotifier = { title, body, appLabel ->
            WindowsToastBridge.showToast(title = title, body = body, appUserModelId = LauncherWindowsSupport.APP_USER_MODEL_ID, appLabel = appLabel.ifBlank { LauncherWindowsSupport.APP_LABEL })
        },
        systemActionHandler = { action, args ->
            val res = WindowsSystemControl.executeAction(action, args)
            if (!res.optBoolean("ok", false) && res.optString("error").startsWith("Unknown system action")) null else res
        },
        localApprovalHook = { caller, tier, action -> requestLocalApproval(caller, tier, action) },
    )

    private fun refreshSnapshotLocked(): DesktopRemoteAgentSnapshot = buildSnapshot().also {
        _state.value = it
        onSnapshotChanged?.invoke(it)
    }

    private fun buildSnapshot(): DesktopRemoteAgentSnapshot {
        val cfg = policyEngine.config
        val urlHost = if (persisted.host == "0.0.0.0" || persisted.host == "::") "127.0.0.1" else persisted.host
        return DesktopRemoteAgentSnapshot(
            enabled = cfg.enabled,
            running = running,
            preset = persisted.preset,
            host = persisted.host,
            mcpPort = persisted.mcpPort,
            companionPort = companionPort,
            mcpBound = mcpBound,
            mcpBoundPort = mcpBoundPort,
            mcpBindError = mcpBindError,
            mcpUrl = if (mcpBound && mcpBoundPort > 0) "http://$urlHost:$mcpBoundPort/mcp" else "",
            companionMcpUrl = "http://127.0.0.1:$companionPort/mcp",
            policy = cfg,
            tokenFingerprint = tokenFingerprint(persisted.token),
            auditEntries = policyEngine.auditLog(limit = MAX_UI_AUDIT_ENTRIES),
            pendingApproval = pendingFutureRef.get()?.first,
            toolCount = executor.tools.size,
        )
    }

    private fun loadOrInitConfig(): PersistedRemoteAgentConfig {
        val normPreset = normalizePreset(initialPreset)
        if (Files.exists(configFile)) {
            val loaded = runCatching {
                val obj = JSONObject(Files.readString(configFile, StandardCharsets.UTF_8))
                val preset = normalizePreset(obj.optString("preset", normPreset))
                val fileHost = obj.optString("host", host).ifBlank { host }
                val filePort = requestedPortOverride ?: obj.optInt("mcpPort", DEFAULT_MCP_PORT).coerceIn(1, 65535)
                val token = obj.optString("token", "").trim().ifEmpty { generateTokenHex() }
                val defaultPol = presetPolicy(preset, filePort)
                val pol = obj.optJSONObject("policy")?.let { RemotePolicyConfig.fromJson(it, defaultPol) } ?: defaultPol
                PersistedRemoteAgentConfig(preset, fileHost, filePort, token, pol.copy(defaultMcpPort = filePort))
            }.onFailure { err -> DesktopLog.w(TAG, err) { "Failed to read $CONFIG_FILE_NAME; regenerating defaults" } }.getOrNull()
            if (loaded != null) return loaded
        }
        val port = (requestedPortOverride ?: DEFAULT_MCP_PORT).coerceIn(1, 65535)
        return PersistedRemoteAgentConfig(normPreset, host, port, generateTokenHex(), presetPolicy(normPreset, port)).also(::saveConfigLocked)
    }

    private fun saveConfigLocked(cfg: PersistedRemoteAgentConfig) {
        runCatching {
            Files.createDirectories(dataDir)
            val json = JSONObject().put("schemaVersion", 1).put("preset", cfg.preset).put("host", cfg.host)
                .put("mcpPort", cfg.mcpPort).put("token", cfg.token).put("policy", cfg.policy.toJson())
            Files.writeString(configFile, json.toString(2), StandardCharsets.UTF_8)
            runCatching { Files.setPosixFilePermissions(configFile, PosixFilePermissions.fromString("rw-------")) }
        }.onFailure { err -> DesktopLog.w(TAG, err) { "Failed to persist $CONFIG_FILE_NAME" } }
    }

    private fun generateTokenHex(): String = ByteArray(32).also(secureRandom::nextBytes).joinToString("") { "%02x".format(it) }

    companion object {
        const val DEFAULT_HOST = "0.0.0.0"
        const val DEFAULT_MCP_PORT = 8000
        const val CONFIG_FILE_NAME = "remote-agent.json"
        private const val DEFAULT_APPROVAL_TIMEOUT_MS = 30_000L
        private const val MAX_UI_AUDIT_ENTRIES = 50
        private const val TAG = "DesktopRemoteAgent"

        @Volatile var activeInstance: DesktopRemoteAgentController? = null

        fun normalizePreset(preset: String): String = when (preset.trim().lowercase()) {
            "minimal_standalone" -> "minimal_standalone"
            "faserf_default" -> "faserf_default"
            else -> "default"
        }

        /** Preset-aware policy defaults for `minimal_standalone`, `default`, and `faserf_default`. */
        fun presetPolicy(preset: String, port: Int = DEFAULT_MCP_PORT): RemotePolicyConfig = when (normalizePreset(preset)) {
            "minimal_standalone" -> RemotePolicyConfig(false, TierPolicy(true, ApprovalMode.PAIRED_TOKEN), TierPolicy(true, ApprovalMode.LOCAL_PROMPT), TierPolicy(false, ApprovalMode.DISABLED), defaultMcpPort = port)
            "faserf_default" -> RemotePolicyConfig(true, TierPolicy(true, ApprovalMode.PAIRED_TOKEN), TierPolicy(true, ApprovalMode.PAIRED_TOKEN), TierPolicy(true, ApprovalMode.PAIRED_TOKEN), defaultMcpPort = port)
            else -> RemotePolicyConfig(true, TierPolicy(true, ApprovalMode.PAIRED_TOKEN), TierPolicy(true, ApprovalMode.PAIRED_TOKEN), TierPolicy(true, ApprovalMode.LOCAL_PROMPT), defaultMcpPort = port)
        }

        fun tokenFingerprint(token: String): String {
            if (token.isEmpty()) return ""
            val digest = MessageDigest.getInstance("SHA-256").digest(token.toByteArray(StandardCharsets.UTF_8))
            return digest.take(4).joinToString("") { "%02x".format(it) }
        }

        internal fun mapMcpInputToInjector(cmd: JSONObject): Pair<String, JSONObject>? = when (cmd.optString("kind").lowercase()) {
            "click" -> "mouse_click" to JSONObject().put("button", cmd.optString("button", "left"))
            "move" -> "mouse_move_delta" to JSONObject().put("dx", cmd.optDouble("dx", 0.0)).put("dy", cmd.optDouble("dy", 0.0))
            "scroll" -> "mouse_wheel" to JSONObject().put("delta", cmd.optInt("deltaY", -120))
            "type" -> "type_text" to JSONObject().put("text", cmd.optString("text", ""))
            "key" -> "key_press" to JSONObject().put("key", cmd.optString("key", ""))
            else -> null
        }
    }
}

/** Desktop-side client wrapper around [RemoteDeviceClient] for controlling Android Phone / TV Companion v2 hosts. */
class DesktopAndroidRemoteHost(private val httpClient: OkHttpClient? = null) {
    private val _activeEndpoint = MutableStateFlow<RemoteDeviceEndpoint?>(null)
    val activeEndpoint: StateFlow<RemoteDeviceEndpoint?> = _activeEndpoint.asStateFlow()
    @Volatile private var activeClient: RemoteDeviceClient? = null

    fun connect(endpoint: RemoteDeviceEndpoint): RemoteDeviceClient =
        (if (httpClient != null) RemoteDeviceClient(endpoint, httpClient) else RemoteDeviceClient(endpoint)).also {
            activeClient = it
            _activeEndpoint.value = endpoint
        }

    fun disconnect() {
        activeClient = null
        _activeEndpoint.value = null
    }

    fun client(): RemoteDeviceClient? = activeClient

    suspend fun fetchInfo(): Result<RemoteDeviceInfo> = requireClient().fetchInfo()
    suspend fun pair(pin: String): Result<String> = requireClient().pair(pin)
    suspend fun fetchVitals(): Result<RemoteVitals> = requireClient().fetchVitals()
    suspend fun fetchScreenshotJpeg(telegramApproved: Boolean = true): Result<ByteArray> = requireClient().fetchScreenshotJpeg(telegramApproved)
    suspend fun sendInput(event: RemoteInputEvent, telegramApproved: Boolean = false): Result<RemoteActionResult> = requireClient().sendInput(event, telegramApproved)
    suspend fun listWindows(): Result<List<RemoteWindowInfo>> = requireClient().listWindows()
    suspend fun listProcesses(): Result<List<RemoteProcessInfo>> = requireClient().listProcesses()
    suspend fun runShell(command: String, shell: String = "sh", timeoutSeconds: Int = 30, telegramApproved: Boolean = false): Result<RemoteShellResult> =
        requireClient().runShell(command, shell, timeoutSeconds, telegramApproved)
    suspend fun systemAction(action: String, params: JSONObject = JSONObject(), telegramApproved: Boolean = false): Result<RemoteActionResult> =
        requireClient().systemAction(action, params, telegramApproved)
    suspend fun fetchPolicy(): Result<RemotePolicySnapshot> = requireClient().fetchPolicy()
    suspend fun updatePolicy(patch: JSONObject): Result<RemotePolicySnapshot> = requireClient().updatePolicy(patch)

    private fun requireClient(): RemoteDeviceClient = activeClient ?: throw IllegalStateException("No Android Companion v2 host connected")
}
