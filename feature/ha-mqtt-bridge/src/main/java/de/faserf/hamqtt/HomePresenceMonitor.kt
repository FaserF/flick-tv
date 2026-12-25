// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import de.faserf.automation.AutomationEngine
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.Request
import org.json.JSONObject

/**
 * Hybrid zero-polling Home/Away presence resolver:
 * 1. Instant local Wi-Fi SSID matching (0% battery polling).
 * 2. Optional Home Assistant `person.*` / `zone.*` fallback when Wi-Fi disconnects or SSID is hidden.
 */
object HomePresenceMonitor {
    private const val TAG = "HomePresence"
    private const val PREFS = "faserf_automation_presence"
    private const val KEY_HOME_SSID = "home_wifi_ssid"
    private const val KEY_PERSON_ENTITY = "ha_person_entity"
    private val httpClient = FaserfHttpPool.client(connectTimeoutMs = 4_000, readTimeoutMs = 8_000)

    @Volatile var lastSsid: String = ""
        private set
    private val _atHomeFlow = MutableStateFlow(false)
    val atHomeFlow: StateFlow<Boolean> = _atHomeFlow.asStateFlow()
    var lastAtHome: Boolean
        get() = _atHomeFlow.value
        private set(value) { _atHomeFlow.value = value }
    @Volatile var lastTransport: String = ""
        private set

    fun getHomeSsidPattern(ctx: Context): String =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_HOME_SSID, "").orEmpty()

    fun getPersonEntityId(ctx: Context): String =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PERSON_ENTITY, "").orEmpty()

    fun saveConfig(ctx: Context, homeSsidPattern: String, personEntityId: String = getPersonEntityId(ctx)) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_HOME_SSID, homeSsidPattern.trim())
            .putString(KEY_PERSON_ENTITY, personEntityId.trim())
            .apply()
    }

    fun currentWifiSsid(ctx: Context): String {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val active = cm?.activeNetwork
        val caps = active?.let { cm.getNetworkCapabilities(it) }
        val fromCaps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            (caps?.transportInfo as? WifiInfo)?.ssid
        } else null
        val cleaned = cleanSsid(fromCaps)
        if (cleaned.isNotBlank()) return cleaned
        return runCatching {
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            cleanSsid(wm?.connectionInfo?.ssid)
        }.getOrDefault("")
    }

    fun cleanSsid(raw: String?): String {
        val trimmed = raw?.trim()?.removeSurrounding("\"")?.trim().orEmpty()
        return if (trimmed.equals("<unknown ssid>", ignoreCase = true)) "" else trimmed
    }

    fun ssidMatchesHome(ssid: String, patternSpec: String): Boolean {
        if (ssid.isBlank() || patternSpec.isBlank()) return false
        val normalizedPattern = patternSpec.replace(",", "/")
        return AutomationEngine.matchesGlob(ssid, normalizedPattern)
    }

    fun evaluateCurrentState(ctx: Context, cfg: FaserfRuntimeConfig?, scope: CoroutineScope) {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        onNetworkChanged(ctx, cm, cm.activeNetwork, cfg, scope)
    }

    fun onNetworkChanged(
        ctx: Context,
        cm: ConnectivityManager?,
        network: Network?,
        cfg: FaserfRuntimeConfig?,
        scope: CoroutineScope,
    ) {
        val caps = network?.let { cm?.getNetworkCapabilities(it) }
        val transport = when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "wifi"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "cellular"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "ethernet"
            else -> "other"
        }
        val ssid = if (transport == "wifi") {
            val fromCaps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                cleanSsid((caps?.transportInfo as? WifiInfo)?.ssid)
            } else ""
            fromCaps.ifBlank { currentWifiSsid(ctx) }
        } else ""
        val pattern = getHomeSsidPattern(ctx)
        val wifiHome = transport == "wifi" && ssidMatchesHome(ssid, pattern)
        lastTransport = transport
        lastSsid = ssid
        if (wifiHome || pattern.isBlank()) {
            val resolvedHome = wifiHome
            lastAtHome = resolvedHome
            AutomationRuntimeBridge.dispatchNetworkTransport(transport, ssid, resolvedHome)
            return
        }
        val personEntity = getPersonEntityId(ctx)
        if (personEntity.isNotBlank() && cfg != null && cfg.haUrl.isNotBlank() && cfg.haToken.isNotBlank()) {
            scope.launch(Dispatchers.IO) {
                val haHome = queryHaPersonIsHome(cfg, personEntity)
                val finalHome = haHome ?: false
                lastAtHome = finalHome
                FaserfLogger.d(TAG, "Presence fallback person=$personEntity haHome=$haHome")
                AutomationRuntimeBridge.dispatchHaEntityState(personEntity, if (finalHome) "home" else "not_home")
                AutomationRuntimeBridge.dispatchNetworkTransport(transport, ssid, finalHome)
            }
        } else {
            lastAtHome = false
            AutomationRuntimeBridge.dispatchNetworkTransport(transport, ssid, false)
        }
    }

    private fun queryHaPersonIsHome(cfg: FaserfRuntimeConfig, entityId: String): Boolean? = runCatching {
        val url = "${cfg.haUrl.trimEnd('/')}/api/states/$entityId"
        val req = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer ${cfg.haToken}")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string().orEmpty()
            val state = JSONObject(body).optString("state")
            state.equals("home", ignoreCase = true)
        }
    }.getOrNull()
}
