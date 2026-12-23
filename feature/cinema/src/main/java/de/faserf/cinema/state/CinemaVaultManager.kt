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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap

/**
 * Encrypted multi-server Jellyfin & Emby vault wrapper with one-time migration
 * from [EcosystemConfigStore] (`jellyfinUrl` / `jellyfinApiKey`).
 */
class CinemaVaultManager(
    context: Context,
    private val httpClient: OkHttpClient = OkHttpClient(),
) {
    private val appContext = context.applicationContext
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
            clientVersion = "8.6.0",
        ).also { clients[config.id] = it }
    }

    fun clientForServerId(serverId: String?): MediaServerApiClient? {
        if (serverId.isNullOrBlank()) return activeClient()
        return _vault.value.findById(serverId)?.let(::clientFor) ?: activeClient()
    }

    fun upsertServer(config: MediaServerConfig, setActive: Boolean = false) {
        updateVault(_vault.value.upsert(config, setActive = setActive))
    }

    fun removeServer(serverId: String) {
        clients.remove(serverId)?.close()
        updateVault(_vault.value.remove(serverId))
    }

    fun selectActiveServer(serverId: String): Boolean {
        val target = _vault.value.findById(serverId) ?: return false
        updateVault(_vault.value.withActiveServer(target.id))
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
        upsertServer(server.copy(pinHash = hash))
    }

    suspend fun refreshFastestEndpoint(serverId: String): String? {
        val server = _vault.value.findById(serverId) ?: return null
        val selected = failoverSelector.selectFastestHealthy(server.normalizedBaseUrls)?.baseUrl ?: return null
        if (selected != server.preferredUrl) {
            upsertServer(server.copy(preferredUrl = selected))
        }
        return selected
    }

    fun resolveProfile(profile: String?, serverId: String?): MediaServerConfig? {
        val current = _vault.value
        if (!serverId.isNullOrBlank()) current.findById(serverId)?.let { return it }
        if (!profile.isNullOrBlank()) current.findByProfile(profile)?.let { return it }
        return current.activeServer
    }

    fun close() {
        clients.values.forEach { it.close() }
        clients.clear()
    }

    private fun updateVault(next: MediaServerVault) {
        _vault.value = next
        persist(next)
    }

    private fun loadOrMigrate(): MediaServerVault {
        val raw = prefs.getString(KEY_VAULT_JSON, null)
        if (!raw.isNullOrBlank()) {
            val loaded = runCatching { MediaServerVault.fromJsonString(raw) }
                .onFailure { FaserfLogger.w(TAG, "Failed to parse stored vault JSON; resetting", it) }
                .getOrNull()
            if (loaded != null && loaded.servers.isNotEmpty()) return loaded
        }
        if (prefs.getBoolean(KEY_LEGACY_MIGRATED, false)) return MediaServerVault()
        val migrated = migrateFromEcosystemConfig()
        prefs.edit().putBoolean(KEY_LEGACY_MIGRATED, true).apply()
        if (migrated.servers.isNotEmpty()) persist(migrated)
        return migrated
    }

    private fun migrateFromEcosystemConfig(): MediaServerVault {
        return runCatching {
            val legacy = EcosystemConfigStore(appContext).current
            if (legacy.jellyfinUrl.isBlank()) return MediaServerVault()
            val baseVault = MediaServerVault.migrateLegacySingleUrl(
                baseUrl = legacy.jellyfinUrl,
                token = legacy.jellyfinApiKey.takeIf { it.isNotBlank() },
                userId = null,
                userName = null,
                name = "Migrated Jellyfin",
                kind = MediaServerKind.JELLYFIN,
                id = "legacy-jellyfin",
            )
            val server = baseVault.activeServer ?: return MediaServerVault()
            val enriched = server.copy(
                seerrUrl = legacy.seerrUrl.takeIf { it.isNotBlank() },
                seerrApiKey = legacy.seerrApiKey.takeIf { it.isNotBlank() },
            )
            FaserfLogger.i(TAG, "Migrated legacy single-server Jellyfin config into Cinema vault")
            baseVault.upsert(enriched, setActive = true)
        }.onFailure {
            FaserfLogger.w(TAG, "Legacy EcosystemConfigStore migration skipped", it)
        }.getOrDefault(MediaServerVault())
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
        private const val PREFS_NAME = "cinema_server_vault_secure"
        private const val PREFS_FALLBACK_NAME = "cinema_server_vault_fallback"
        private const val KEY_VAULT_JSON = "vault_json"
        private const val KEY_LEGACY_MIGRATED = "legacy_migrated"
    }
}
