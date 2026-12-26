// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.tvremote.pc

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import de.faserf.common.FaserfLogger
import de.faserf.remotecontrol.RemoteDeviceEndpoint
import de.faserf.remotecontrol.RemoteDeviceInfo
import de.faserf.remotecontrol.RemoteError
import de.faserf.remotecontrol.RemoteFileEntry
import de.faserf.remotecontrol.RemoteProcessInfo
import de.faserf.remotecontrol.RemoteShellResult
import de.faserf.remotecontrol.RemoteVitals
import de.faserf.remotecontrol.RemoteWindowInfo
import org.json.JSONArray
import org.json.JSONObject

/** Navigation tabs for the adaptive Windows PC remote control UI. */
enum class PcRemoteTab(val label: String) {
    SCREEN("Screen & Mouse"),
    WINDOWS("Apps & Windows"),
    SHELL_FILES("Shell & Files"),
    SYSTEM("System & Vitals"),
}

/** Visual severity level for user-facing status and policy banners. */
enum class BannerSeverity {
    INFO,
    WARNING,
    ERROR,
}

/** Banner displayed when an action hits policy gates, auth issues, or network errors. */
data class PcRemoteBanner(
    val severity: BannerSeverity,
    val title: String,
    val message: String,
    val isApprovalRequired: Boolean = false,
    val isKillSwitch: Boolean = false,
    val isUnauthorized: Boolean = false,
)

/** Persisted Windows PC companion endpoint metadata (token never logged). */
data class PairedPcEndpoint(
    val id: String,
    val deviceName: String,
    val host: String,
    val port: Int = RemoteDeviceEndpoint.DEFAULT_PORT,
    val mcpPort: Int = RemoteDeviceEndpoint.DEFAULT_MCP_PORT,
    val useTls: Boolean = false,
    val bearerToken: String = "",
    val deviceId: String = "",
) {
    val isPaired: Boolean
        get() = host.isNotBlank() && bearerToken.isNotBlank()

    fun toRemoteDeviceEndpoint(): RemoteDeviceEndpoint = RemoteDeviceEndpoint(
        host = host.trim(),
        port = port,
        mcpPort = mcpPort,
        useTls = useTls,
        bearerToken = bearerToken.trim(),
        deviceId = deviceId.trim(),
        deviceName = deviceName.trim().ifBlank { host.trim() },
    )

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("device_name", deviceName)
        .put("host", host)
        .put("port", port)
        .put("mcp_port", mcpPort)
        .put("use_tls", useTls)
        .put("bearer_token", bearerToken)
        .put("device_id", deviceId)

    override fun toString(): String =
        "PairedPcEndpoint(id=$id, name=$deviceName, host=$host, port=$port, mcpPort=$mcpPort, paired=$isPaired)"

    companion object {
        fun fromJson(obj: JSONObject): PairedPcEndpoint? {
            val host = obj.optString("host", "").trim()
            if (host.isEmpty()) return null
            val port = obj.optInt("port", RemoteDeviceEndpoint.DEFAULT_PORT)
                .coerceIn(1, 65535)
            val mcpPort = obj.optInt("mcp_port", RemoteDeviceEndpoint.DEFAULT_MCP_PORT)
                .coerceIn(1, 65535)
            val id = obj.optString("id", "").trim()
                .ifEmpty { "${host.lowercase()}:$port" }
            return PairedPcEndpoint(
                id = id,
                deviceName = obj.optString("device_name", "").trim().ifEmpty { host },
                host = host,
                port = port,
                mcpPort = mcpPort,
                useTls = obj.optBoolean("use_tls", false),
                bearerToken = obj.optString("bearer_token", "").trim(),
                deviceId = obj.optString("device_id", "").trim(),
            )
        }
    }
}

/** Reactive UI state exposed by [WindowsPcRemoteController]. */
data class WindowsPcRemoteState(
    val endpoints: List<PairedPcEndpoint> = emptyList(),
    val selectedEndpointId: String? = null,
    val isPaired: Boolean = false,
    val pairingInProgress: Boolean = false,
    val pairingStatus: String = "",
    val activeTab: PcRemoteTab = PcRemoteTab.SCREEN,
    val isLoading: Boolean = false,
    val isLivePolling: Boolean = false,
    val lastError: RemoteError? = null,
    val banner: PcRemoteBanner? = null,
    val info: RemoteDeviceInfo? = null,
    val vitals: RemoteVitals? = null,
    val screenshotBytes: ByteArray? = null,
    val screenshotUpdatedMs: Long = 0L,
    val windows: List<RemoteWindowInfo> = emptyList(),
    val processes: List<RemoteProcessInfo> = emptyList(),
    val apps: List<String> = emptyList(),
    val currentPath: String = ".",
    val fileEntries: List<RemoteFileEntry> = emptyList(),
    val selectedFilePath: String? = null,
    val selectedFileContent: String? = null,
    val shellType: String = "powershell",
    val shellHistory: List<RemoteShellResult> = emptyList(),
    val lastShellResult: RemoteShellResult? = null,
    val remoteClipboard: String = "",
    val mcpStatusText: String = "Not checked",
    val actionFeedback: String = "",
) {
    val selectedEndpoint: PairedPcEndpoint?
        get() = endpoints.firstOrNull { it.id == selectedEndpointId } ?: endpoints.firstOrNull()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WindowsPcRemoteState) return false
        return endpoints == other.endpoints &&
            selectedEndpointId == other.selectedEndpointId &&
            isPaired == other.isPaired &&
            pairingInProgress == other.pairingInProgress &&
            pairingStatus == other.pairingStatus &&
            activeTab == other.activeTab &&
            isLoading == other.isLoading &&
            isLivePolling == other.isLivePolling &&
            lastError == other.lastError &&
            banner == other.banner &&
            info == other.info &&
            vitals == other.vitals &&
            screenshotBytes.contentEquals(other.screenshotBytes) &&
            screenshotUpdatedMs == other.screenshotUpdatedMs &&
            windows == other.windows &&
            processes == other.processes &&
            apps == other.apps &&
            currentPath == other.currentPath &&
            fileEntries == other.fileEntries &&
            selectedFilePath == other.selectedFilePath &&
            selectedFileContent == other.selectedFileContent &&
            shellType == other.shellType &&
            shellHistory == other.shellHistory &&
            lastShellResult == other.lastShellResult &&
            remoteClipboard == other.remoteClipboard &&
            mcpStatusText == other.mcpStatusText &&
            actionFeedback == other.actionFeedback
    }

    override fun hashCode(): Int {
        var result = endpoints.hashCode()
        result = 31 * result + (selectedEndpointId?.hashCode() ?: 0)
        result = 31 * result + isPaired.hashCode()
        result = 31 * result + activeTab.hashCode()
        result = 31 * result + isLoading.hashCode()
        result = 31 * result + isLivePolling.hashCode()
        result = 31 * result + (banner?.hashCode() ?: 0)
        result = 31 * result + (vitals?.hashCode() ?: 0)
        result = 31 * result + (screenshotBytes?.contentHashCode() ?: 0)
        result = 31 * result + screenshotUpdatedMs.hashCode()
        result = 31 * result + currentPath.hashCode()
        result = 31 * result + shellHistory.hashCode()
        result = 31 * result + mcpStatusText.hashCode()
        return result
    }
}

/** Persistence boundary for paired Windows PC endpoints. */
interface PcEndpointStore {
    fun loadEndpoints(): List<PairedPcEndpoint>
    fun saveEndpoints(endpoints: List<PairedPcEndpoint>)
    fun loadSelectedId(): String?
    fun saveSelectedId(id: String?)
}

/** EncryptedSharedPreferences-backed [PcEndpointStore] using app-private storage. */
class SharedPrefsPcEndpointStore(context: Context) : PcEndpointStore {
    private val prefs: SharedPreferences = createEncryptedPrefs(context.applicationContext)

    override fun loadEndpoints(): List<PairedPcEndpoint> {
        val raw = prefs.getString(KEY_ENDPOINTS, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx ->
                arr.optJSONObject(idx)?.let(PairedPcEndpoint::fromJson)
            }
        } catch (err: Exception) {
            FaserfLogger.w(TAG, "Failed to parse saved PC endpoints: ${err.message}")
            emptyList()
        }
    }

    override fun saveEndpoints(endpoints: List<PairedPcEndpoint>) {
        val arr = JSONArray()
        endpoints.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_ENDPOINTS, arr.toString()).apply()
    }

    override fun loadSelectedId(): String? = prefs.getString(KEY_SELECTED_ID, null)?.takeIf { it.isNotBlank() }

    override fun saveSelectedId(id: String?) {
        prefs.edit().apply {
            if (id.isNullOrBlank()) remove(KEY_SELECTED_ID) else putString(KEY_SELECTED_ID, id)
        }.apply()
    }

    companion object {
        private const val TAG = "PcEndpointStore"
        private const val PREFS_NAME = "faserf_pc_remote_store_enc"
        private const val LEGACY_PREFS_NAME = "faserf_pc_remote_store"
        private const val KEY_ENDPOINTS = "endpoints_json"
        private const val KEY_SELECTED_ID = "selected_endpoint_id"

        private fun createEncryptedPrefs(context: Context): SharedPreferences {
            val enc = runCatching {
                val masterKey = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
                EncryptedSharedPreferences.create(
                    context,
                    PREFS_NAME,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                )
            }.onFailure { err ->
                FaserfLogger.w(TAG, "EncryptedSharedPreferences unavailable; falling back to private prefs", err)
            }.getOrElse {
                return context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
            }
            val legacy = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
            if (legacy.all.isNotEmpty()) {
                val editor = enc.edit()
                legacy.getString(KEY_ENDPOINTS, null)?.let { editor.putString(KEY_ENDPOINTS, it) }
                legacy.getString(KEY_SELECTED_ID, null)?.let { editor.putString(KEY_SELECTED_ID, it) }
                editor.apply()
                legacy.edit().clear().apply()
            }
            return enc
        }
    }
}
