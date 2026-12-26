package de.faserf.launcherux

import android.content.Context
import android.content.SharedPreferences
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class DiscoveredTv(
    val name: String,
    val host: String,
    val port: Int,
) {
    val baseUrl: String get() = "http://$host:$port"
}

/**
 * Direct LAN / Tailscale companion client for the TV remote server (`:8765`).
 * Uses mDNS (`_faserf-tv._tcp.`) for zero-config discovery and WebSocket for sub-5ms remote keys.
 */
class TvCompanionClient(
    private val context: Context,
) {
    private val prefs: SharedPreferences = createEncryptedPrefs(context.applicationContext)
    private val http = de.faserf.ecosystem.http.FaserfHttpPool.client(connectTimeoutMs = 4_000, readTimeoutMs = 12_000)

    private val _tvs = MutableStateFlow<List<DiscoveredTv>>(emptyList())
    val discoveredTvs: StateFlow<List<DiscoveredTv>> = _tvs

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected

    private val _vitals = MutableStateFlow<JSONObject?>(null)
    val vitals: StateFlow<JSONObject?> = _vitals

    private var nsdManager: NsdManager? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val autoStopDiscoveryRunnable = Runnable { stopDiscovery() }
    private var ws: WebSocket? = null
    private var activeBaseUrl: String = ""
    private var activeToken: String = ""

    fun startDiscovery(timeoutMs: Long = DISCOVERY_TIMEOUT_MS) {
        stopDiscovery()
        runCatching {
            val mgr = context.getSystemService(Context.NSD_SERVICE) as NsdManager
            nsdManager = mgr
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) = Unit
                override fun onDiscoveryStopped(serviceType: String) = Unit
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                override fun onServiceLost(service: NsdServiceInfo) {
                    _tvs.value = _tvs.value.filterNot { it.name == service.serviceName }
                }
                override fun onServiceFound(service: NsdServiceInfo) {
                    if (!service.serviceType.contains("_faserf-tv")) return
                    @Suppress("DEPRECATION")
                    mgr.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(si: NsdServiceInfo, code: Int) = Unit
                        override fun onServiceResolved(si: NsdServiceInfo) {
                            @Suppress("DEPRECATION")
                            val host = si.host?.hostAddress ?: return
                            val tv = DiscoveredTv(si.serviceName, host, si.port)
                            _tvs.value = (_tvs.value.filterNot { it.host == host && it.port == si.port } + tv)
                        }
                    })
                }
            }
            discoveryListener = listener
            mgr.discoverServices("_faserf-tv._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
            mainHandler.postDelayed(autoStopDiscoveryRunnable, timeoutMs.coerceAtLeast(1_000L))
        }
    }

    fun stopDiscovery() {
        mainHandler.removeCallbacks(autoStopDiscoveryRunnable)
        runCatching { discoveryListener?.let { nsdManager?.stopServiceDiscovery(it) } }
        discoveryListener = null
    }

    fun savedTokenFor(baseUrl: String): String = prefs.getString("tok_$baseUrl", "").orEmpty()

    fun connect(baseUrl: String, token: String = savedTokenFor(baseUrl)): Boolean {
        val clean = baseUrl.trimEnd('/')
        if (clean.isBlank() || token.isBlank()) return false
        disconnect()
        activeBaseUrl = clean
        activeToken = token
        val wsUrl = clean.replaceFirst("http://", "ws://").replaceFirst("https://", "wss://") + "/ws?token=$token"
        val req = Request.Builder().url(wsUrl).build()
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                _connected.value = true
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val obj = JSONObject(text)
                    if (obj.optString("type") == "vitals") _vitals.value = obj.optJSONObject("data")
                }
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _connected.value = false
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _connected.value = false
            }
        })
        return true
    }

    suspend fun pair(baseUrl: String, pin: String, deviceName: String): Result<String> = withContext(Dispatchers.IO) {
        val clean = baseUrl.trimEnd('/')
        runCatching {
            val body = JSONObject().put("pin", pin.trim()).put("device_name", deviceName).toString()
                .toRequestBody("application/json".toMediaType())
            val req = Request.Builder().url("$clean/api/v1/pair").post(body).build()
            http.newCall(req).execute().use { resp ->
                val obj = JSONObject(resp.body?.string().orEmpty())
                if (!resp.isSuccessful || !obj.optBoolean("ok")) error(obj.optString("error", "Pairing failed"))
                val token = obj.getString("token")
                prefs.edit().putString("tok_$clean", token).apply()
                connect(clean, token)
                token
            }
        }
    }

    fun sendKey(key: String): Boolean =
        ws?.send(JSONObject().put("type", "key").put("key", key).toString()) == true

    fun sendText(text: String): Boolean =
        ws?.send(JSONObject().put("type", "text").put("text", text).toString()) == true

    suspend fun fetchProcesses(): JSONArray = withContext(Dispatchers.IO) {
        if (activeBaseUrl.isBlank() || activeToken.isBlank()) return@withContext JSONArray()
        runCatching {
            val req = Request.Builder()
                .url("$activeBaseUrl/api/v1/processes")
                .header("Authorization", "Bearer $activeToken")
                .build()
            http.newCall(req).execute().use { resp ->
                JSONObject(resp.body?.string().orEmpty()).optJSONArray("processes") ?: JSONArray()
            }
        }.getOrDefault(JSONArray())
    }

    suspend fun stopProcess(pkg: String): Boolean = withContext(Dispatchers.IO) {
        if (activeBaseUrl.isBlank() || activeToken.isBlank()) return@withContext false
        runCatching {
            val body = JSONObject().put("package", pkg).toString().toRequestBody("application/json".toMediaType())
            val req = Request.Builder()
                .url("$activeBaseUrl/api/v1/processes/stop")
                .header("Authorization", "Bearer $activeToken")
                .post(body)
                .build()
            http.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    suspend fun applyTweak(key: String, value: String): Boolean = withContext(Dispatchers.IO) {
        if (activeBaseUrl.isBlank() || activeToken.isBlank()) return@withContext false
        runCatching {
            val body = JSONObject().put("key", key).put("value", value).toString().toRequestBody("application/json".toMediaType())
            val req = Request.Builder()
                .url("$activeBaseUrl/api/v1/tweaks")
                .header("Authorization", "Bearer $activeToken")
                .post(body)
                .build()
            http.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    fun disconnect() {
        stopDiscovery()
        runCatching { ws?.close(1000, "closed") }
        ws = null
        _connected.value = false
    }

    companion object {
        private const val TAG = "TvCompanionClient"
        private const val PREFS_NAME = "faserf_companion_client_enc"
        private const val LEGACY_PREFS_NAME = "faserf_companion_client"
        const val DISCOVERY_TIMEOUT_MS = 15_000L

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
                legacy.all.forEach { (k, v) -> if (v is String) editor.putString(k, v) }
                editor.apply()
                legacy.edit().clear().apply()
            }
            return enc
        }
    }
}
