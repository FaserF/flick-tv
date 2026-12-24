package de.faserf.cinema.state

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.vault.LanServerDiscovery
import de.faserf.cinemaproto.vault.MediaServerAuthClient
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import de.faserf.cinemaproto.vault.MediaServerVault
import de.faserf.cinemaproto.vault.PinHasher
import de.faserf.cinemaproto.vault.ServerFailoverSelector
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Encrypted multi-server Jellyfin & Emby vault wrapper with bidirectional sync
 * against [EcosystemConfigStore] (`jellyfinUrl` / `jellyfinApiKey`) and automatic
 * `Users/Me` -> `/Users` `userId` resolution for API-key/token sessions.
 */
class CinemaVaultManager(
    context: Context,
    private val httpClient: OkHttpClient = CinemaHttpClients.base,
) {
    private val appContext = context.applicationContext
    private val ecosystemConfigStore: EcosystemConfigStore by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        EcosystemConfigStore.get(appContext)
    }
    private val prefs: SharedPreferences = createEncryptedPrefs(appContext)
    private val clients = ConcurrentHashMap<String, MediaServerApiClient>()

    val authClient = MediaServerAuthClient(httpClient = httpClient)
    val failoverSelector = ServerFailoverSelector(httpClient = httpClient)
    val lanDiscovery = LanServerDiscovery()

    private val _vault = MutableStateFlow(loadOrMigrate())
    val vault: StateFlow<MediaServerVault> = _vault.asStateFlow()

    val activeServer: MediaServerConfig?
        get() = _vault.value.activeServer

    fun activeClient(): MediaServerApiClient? =
        activeServer?.let(::clientFor)

    fun allClients(): List<MediaServerApiClient> =
        _vault.value.servers.filter { it.isAuthenticated }.map(::clientFor)

    fun clientFor(config: MediaServerConfig): MediaServerApiClient {
        val existing = clients[config.id]
        if (existing != null && existing.config == config) return existing
        existing?.close()
        return MediaServerApiClient(
            config = config,
            httpClient = httpClient,
            clientName = "SmartHome Cinema",
            deviceName = android.os.Build.MODEL.orEmpty().ifBlank { "Android" },
            clientVersion = "8.10.0",
        ).also { clients[config.id] = it }
    }

    fun clientForServerId(serverId: String?): MediaServerApiClient? {
        if (serverId.isNullOrBlank()) return activeClient()
        return _vault.value.findById(serverId)?.let(::clientFor) ?: activeClient()
    }

    fun upsertServer(config: MediaServerConfig, setActive: Boolean = false, syncToEcosystem: Boolean = setActive) {
        updateVault(_vault.value.upsert(config, setActive = setActive))
        if (syncToEcosystem) writeBackToEcosystemConfig(config)
    }

    fun removeServer(serverId: String) {
        clients.remove(serverId)?.close()
        updateVault(_vault.value.remove(serverId))
    }

    fun selectActiveServer(serverId: String): Boolean {
        val target = _vault.value.findById(serverId) ?: return false
        updateVault(_vault.value.withActiveServer(target.id))
        writeBackToEcosystemConfig(target)
        return true
    }

    fun verifyProfilePin(serverId: String, pin: String): Boolean {
        val server = _vault.value.findById(serverId) ?: return false
        if (!server.hasPin) return true
        return PinHasher.verifyPin(pin, server.pinHash)
    }

    fun setProfilePin(serverId: String, rawPin: String?) {
        val server = _vault.value.findById(serverId) ?: return
        val hash = rawPin?.takeIf { it.isNotBlank() }?.let(PinHasher::hashPin)
        upsertServer(server.copy(pinHash = hash), syncToEcosystem = false)
    }

    /** Re-reads [EcosystemConfigStore] and upserts/refreshes the legacy Jellyfin entry if configured. */
    fun syncFromEcosystemConfig(): Boolean {
        val legacy = runCatching { ecosystemConfigStore.current }.getOrNull() ?: return false
        if (legacy.jellyfinUrl.isBlank()) return false
        val normalizedUrl = legacy.jellyfinUrl.trim().trimEnd('/')
        val existing = _vault.value.servers.firstOrNull {
            it.id == LEGACY_SERVER_ID || it.normalizedBaseUrls.any { u -> u.equals(normalizedUrl, ignoreCase = true) }
        }
        val token = legacy.jellyfinApiKey.takeIf { it.isNotBlank() }
        val seerrUrl = legacy.seerrUrl.takeIf { it.isNotBlank() }
        val seerrKey = legacy.seerrApiKey.takeIf { it.isNotBlank() }
        if (existing != null) {
            val mergedUrls = (listOf(normalizedUrl) + existing.normalizedBaseUrls).distinct()
            val updated = existing.copy(
                baseUrls = mergedUrls,
                token = token ?: existing.token,
                seerrUrl = seerrUrl ?: existing.seerrUrl,
                seerrApiKey = seerrKey ?: existing.seerrApiKey,
            )
            if (updated != existing) {
                upsertServer(updated, setActive = _vault.value.activeServerId == null, syncToEcosystem = false)
                return true
            }
            return false
        }
        val migrated = buildLegacyServerVault(legacy.jellyfinUrl, token, seerrUrl, seerrKey)
        val server = migrated.activeServer ?: return false
        upsertServer(server, setActive = _vault.value.activeServerId == null, syncToEcosystem = false)
        prefs.edit().putBoolean(KEY_LEGACY_MIGRATED, true).apply()
        return true
    }

    /** Writes active Cinema server credentials back to [EcosystemConfigStore] for bidirectional sync. */
    fun writeBackToEcosystemConfig(server: MediaServerConfig) {
        if (server.kind != MediaServerKind.JELLYFIN && server.kind != MediaServerKind.EMBY) return
        val primaryUrl = server.primaryBaseUrl.trim()
        if (primaryUrl.isBlank()) return
        runCatching {
            val store = ecosystemConfigStore
            store.update { current ->
                current.copy(
                    jellyfinUrl = primaryUrl,
                    jellyfinApiKey = server.token?.takeIf { it.isNotBlank() } ?: current.jellyfinApiKey,
                    seerrUrl = server.seerrUrl?.takeIf { it.isNotBlank() } ?: current.seerrUrl,
                    seerrApiKey = server.seerrApiKey?.takeIf { it.isNotBlank() } ?: current.seerrApiKey,
                )
            }
        }.onFailure {
            FaserfLogger.w(TAG, "Failed writing server config back to EcosystemConfigStore", it)
        }
    }

    /**
     * Resolves a missing `userId` whenever a server has a `token` via `Users/Me` -> `/Users`
     * fallback, persisting the resolved UUID so `isAuthenticated == true` and `transport.userId` succeed.
     */
    suspend fun ensureUserIdResolved(serverId: String? = activeServer?.id): MediaServerConfig? {
        val current = if (serverId.isNullOrBlank()) activeServer else _vault.value.findById(serverId)
        if (current == null) return null
        if (!current.userId.isNullOrBlank()) return current
        val token = current.token?.takeIf { it.isNotBlank() } ?: return current
        val resolved = resolveUserIdFromServer(current, token) ?: return current
        val updated = current.copy(
            userId = resolved.first,
            userName = resolved.second ?: current.userName,
        )
        upsertServer(updated, setActive = _vault.value.activeServerId == current.id, syncToEcosystem = false)
        return updated
    }

    /** Resolves missing `userId` for all token-bearing servers currently in the vault. */
    suspend fun ensureAllUserIdsResolved() {
        for (server in _vault.value.servers.toList()) {
            if (!server.token.isNullOrBlank() && server.userId.isNullOrBlank()) {
                ensureUserIdResolved(server.id)
            }
        }
    }

    /** Applies a transient server snapshot (e.g., from `:player` launch extras) without clobbering EcosystemConfig. */
    fun applyServerSnapshot(config: MediaServerConfig, setActive: Boolean = true) {
        updateVault(_vault.value.upsert(config, setActive = setActive))
    }

    suspend fun refreshFastestEndpoint(serverId: String): String? {
        val server = _vault.value.findById(serverId) ?: return null
        val selected = failoverSelector.selectFastestHealthy(server.normalizedBaseUrls)?.baseUrl ?: return null
        if (selected != server.preferredUrl) {
            upsertServer(server.copy(preferredUrl = selected), syncToEcosystem = false)
        }
        return selected
    }

    fun resolveProfile(profile: String?, serverId: String?): MediaServerConfig? {
        val current = _vault.value
        if (!serverId.isNullOrBlank()) current.findById(serverId)?.let { return it }
        if (!profile.isNullOrBlank()) current.findByProfile(profile)?.let { return it }
        return current.activeServer
    }

    fun reloadFromDisk() {
        val loaded = loadFromPrefsOnly()
        if (loaded.servers.isNotEmpty()) _vault.value = loaded
        syncFromEcosystemConfig()
    }

    fun close() {
        clients.values.forEach { it.close() }
        clients.clear()
    }

    private suspend fun resolveUserIdFromServer(server: MediaServerConfig, token: String): Pair<String, String?>? =
        withContext(Dispatchers.IO) {
            val baseUrls = server.normalizedBaseUrls
            for (base in baseUrls) {
                val meResult = fetchUserObject("$base/${"Users"}/Me", token, server.deviceId)
                if (meResult != null) return@withContext meResult
                val listResult = fetchFirstUserFromList("$base/Users", token, server.deviceId)
                if (listResult != null) return@withContext listResult
            }
            null
        }

    private fun fetchUserObject(url: String, token: String, deviceId: String): Pair<String, String?>? = try {
        val req = buildUserRequest(url, token, deviceId)
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val obj = JSONObject(resp.body?.string().orEmpty())
            val id = obj.optString("Id").takeIf { it.isNotBlank() } ?: return null
            val name = obj.optString("Name").takeIf { it.isNotBlank() }
            id to name
        }
    } catch (ex: CancellationException) {
        throw ex
    } catch (ex: Exception) {
        FaserfLogger.d(TAG, "Users/Me lookup failed for $url: ${ex.message}")
        null
    }

    private fun fetchFirstUserFromList(url: String, token: String, deviceId: String): Pair<String, String?>? = try {
        val req = buildUserRequest(url, token, deviceId)
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val arr = JSONArray(resp.body?.string().orEmpty())
            var fallback: Pair<String, String?>? = null
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("Id").takeIf { it.isNotBlank() } ?: continue
                val name = obj.optString("Name").takeIf { it.isNotBlank() }
                val isAdmin = obj.optJSONObject("Policy")?.optBoolean("IsAdministrator", false) == true
                if (isAdmin) return id to name
                if (fallback == null) fallback = id to name
            }
            fallback
        }
    } catch (ex: CancellationException) {
        throw ex
    } catch (ex: Exception) {
        FaserfLogger.d(TAG, "/Users fallback lookup failed for $url: ${ex.message}")
        null
    }

    private fun buildUserRequest(url: String, token: String, deviceId: String): Request {
        val auth = "MediaBrowser Client=\"SmartHome Cinema\", Device=\"Android\", DeviceId=\"$deviceId\", Version=\"8.10.0\", Token=\"$token\""
        return Request.Builder()
            .url(url)
            .header("Authorization", auth)
            .header("X-Emby-Token", token)
            .header("X-MediaBrowser-Token", token)
            .get()
            .build()
    }

    private fun updateVault(next: MediaServerVault) {
        _vault.value = next
        persist(next)
    }

    private fun loadFromPrefsOnly(): MediaServerVault {
        val raw = prefs.getString(KEY_VAULT_JSON, null) ?: return MediaServerVault()
        return runCatching { MediaServerVault.fromJsonString(raw) }
            .onFailure { FaserfLogger.w(TAG, "Failed to parse stored vault JSON; resetting", it) }
            .getOrDefault(MediaServerVault())
    }

    private fun loadOrMigrate(): MediaServerVault {
        val existing = loadFromPrefsOnly()
        val legacyVault = migrateFromEcosystemConfig()
        if (existing.servers.isNotEmpty()) {
            // Merge any newly configured EcosystemConfig Jellyfin/Seerr values without clobbering vault.
            val legacyServer = legacyVault.activeServer ?: return existing
            val match = existing.servers.firstOrNull {
                it.id == LEGACY_SERVER_ID || it.normalizedBaseUrls.any { u -> u.equals(legacyServer.primaryBaseUrl, ignoreCase = true) }
            }
            return if (match != null) {
                val merged = match.copy(
                    token = match.token?.takeIf { it.isNotBlank() } ?: legacyServer.token,
                    seerrUrl = legacyServer.seerrUrl ?: match.seerrUrl,
                    seerrApiKey = legacyServer.seerrApiKey ?: match.seerrApiKey,
                )
                if (merged != match) existing.upsert(merged, setActive = false).also(::persist) else existing
            } else {
                existing
            }
        }
        if (legacyVault.servers.isNotEmpty()) {
            // Only mark legacy migrated once a real non-blank URL was actually migrated.
            prefs.edit().putBoolean(KEY_LEGACY_MIGRATED, true).apply()
            persist(legacyVault)
            return legacyVault
        }
        return MediaServerVault()
    }

    private fun migrateFromEcosystemConfig(): MediaServerVault {
        return runCatching {
            val legacy = ecosystemConfigStore.current
            if (legacy.jellyfinUrl.isBlank()) return MediaServerVault()
            buildLegacyServerVault(
                jellyfinUrl = legacy.jellyfinUrl,
                token = legacy.jellyfinApiKey.takeIf { it.isNotBlank() },
                seerrUrl = legacy.seerrUrl.takeIf { it.isNotBlank() },
                seerrApiKey = legacy.seerrApiKey.takeIf { it.isNotBlank() },
            )
        }.onFailure {
            FaserfLogger.w(TAG, "Legacy EcosystemConfigStore migration skipped", it)
        }.getOrDefault(MediaServerVault())
    }

    private fun buildLegacyServerVault(
        jellyfinUrl: String,
        token: String?,
        seerrUrl: String?,
        seerrApiKey: String?,
    ): MediaServerVault {
        val baseVault = MediaServerVault.migrateLegacySingleUrl(
            baseUrl = jellyfinUrl,
            token = token,
            userId = null,
            userName = null,
            name = "Jellyfin",
            kind = MediaServerKind.JELLYFIN,
            id = LEGACY_SERVER_ID,
        )
        val server = baseVault.activeServer ?: return MediaServerVault()
        val enriched = server.copy(seerrUrl = seerrUrl, seerrApiKey = seerrApiKey)
        FaserfLogger.i(TAG, "Synced Jellyfin server config from EcosystemConfigStore into Cinema vault")
        return baseVault.upsert(enriched, setActive = true)
    }

    private fun persist(vault: MediaServerVault) {
        prefs.edit().putString(KEY_VAULT_JSON, vault.toJsonString(0)).apply()
    }

    private fun createEncryptedPrefs(ctx: Context): SharedPreferences = runCatching {
        val masterKey = MasterKey.Builder(ctx)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            ctx,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }.onFailure {
        FaserfLogger.w(TAG, "Falling back to private SharedPreferences for Cinema vault", it)
    }.getOrElse {
        ctx.getSharedPreferences(PREFS_FALLBACK_NAME, Context.MODE_PRIVATE)
    }

    companion object {
        private const val TAG = "CinemaVaultManager"
        private const val LEGACY_SERVER_ID = "legacy-jellyfin"
        private const val PREFS_NAME = "cinema_server_vault_secure"
        private const val PREFS_FALLBACK_NAME = "cinema_server_vault_fallback"
        private const val KEY_VAULT_JSON = "vault_json"
        private const val KEY_LEGACY_MIGRATED = "legacy_migrated"
    }
}
