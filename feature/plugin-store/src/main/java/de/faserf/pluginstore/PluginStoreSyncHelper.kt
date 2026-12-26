package de.faserf.pluginstore

import de.faserf.common.FaserfLogger
import de.faserf.plugin.GitHubPluginRepositoryClient
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginRegistry
import de.faserf.plugin.sync.PluginFleetSyncEngine
import de.faserf.plugin.sync.PluginSecretCrypto
import de.faserf.plugin.sync.PluginSyncKind
import de.faserf.plugin.sync.PluginSyncLedger
import de.faserf.plugin.sync.PluginSyncRecord
import de.faserf.plugin.sync.SyncActionType
import de.faserf.plugin.sync.SyncDecision
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Persists uninstall tombstones and executes bidirectional fleet plugin sync
 * against `/api/v1/launcher/plugins/sync` via [PluginFleetSyncEngine] and [PluginSecretCrypto].
 */
internal object PluginStoreSyncHelper {
    private const val TAG = "PluginStoreSync"
    private const val TOMBSTONES_FILE = "tombstones.json"

    fun recordTombstone(storageDir: File, slug: String, kind: PluginSyncKind, version: String, deviceId: String) {
        val current = loadTombstones(storageDir).toMutableMap()
        val now = System.currentTimeMillis()
        current[slug] = PluginSyncRecord(
            slug = slug,
            kind = kind,
            version = version,
            installed = false,
            enabled = false,
            updatedAtEpochMs = now,
            deletedAtEpochMs = now,
            deviceId = deviceId,
        )
        saveTombstones(storageDir, current)
    }

    fun clearTombstone(storageDir: File, slug: String) {
        val current = loadTombstones(storageDir).toMutableMap()
        if (current.remove(slug) != null) saveTombstones(storageDir, current)
    }

    fun loadTombstones(storageDir: File): Map<String, PluginSyncRecord> {
        val file = File(storageDir, TOMBSTONES_FILE)
        if (!file.isFile) return emptyMap()
        return runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            buildMap {
                for (i in 0 until arr.length()) {
                    val rec = arr.optJSONObject(i)?.let(PluginSyncRecord::fromJson) ?: continue
                    put(rec.slug, rec)
                }
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed reading plugin sync tombstones", err)
        }.getOrDefault(emptyMap())
    }

    private fun saveTombstones(storageDir: File, tombstones: Map<String, PluginSyncRecord>) {
        runCatching {
            storageDir.mkdirs()
            val arr = JSONArray(tombstones.values.sortedBy { it.slug }.map { it.toJson() })
            File(storageDir, TOMBSTONES_FILE).writeText(arr.toString(2), Charsets.UTF_8)
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed saving plugin sync tombstones", err)
        }
    }

    fun buildLocalLedger(
        registry: PluginRegistry,
        configStore: PluginConfigStore,
        storageDir: File,
        audioExtensions: List<LiveAudioExtension>,
        loginToken: String,
        deviceId: String,
    ): PluginSyncLedger {
        val metaMap = PluginStoreRemoteAndAi.loadMetaMap(storageDir)
        val records = LinkedHashMap<String, PluginSyncRecord>()
        val now = System.currentTimeMillis()

        registry.list().forEach { plugin ->
            val manifest = plugin.manifest
            val cfg = configStore.load(manifest)
            val meta = metaMap[manifest.slug]
            val kind = when {
                manifest.builtin -> PluginSyncKind.BUILTIN
                meta != null -> meta.kind
                else -> PluginSyncKind.GITHUB
            }
            val secretMap = manifest.allSecretKeys().mapNotNull { key ->
                configStore.getSecret(manifest.slug, key)?.takeIf { it.isNotEmpty() }?.let { key to it }
            }.toMap()
            val encryptedSecrets = if (secretMap.isNotEmpty() && loginToken.isNotBlank()) {
                runCatching { PluginSecretCrypto.encryptCompact(loginToken, manifest.slug, secretMap) }
                    .onFailure { err -> FaserfLogger.w(TAG, "Failed encrypting secrets for '${manifest.slug}'", err) }
                    .getOrNull()
            } else {
                null
            }
            val approved = meta?.approvedDomains ?: manifest.allowedDomains.map { it.lowercase() }.toSet()
            records[manifest.slug] = PluginSyncRecord(
                slug = manifest.slug,
                kind = kind,
                version = manifest.version,
                installed = cfg.installed,
                enabled = cfg.enabled,
                platformOverrides = cfg.platformOverrides,
                sourceUrl = meta?.sourceUrl.orEmpty(),
                approvedDomains = approved,
                requestedDomains = manifest.allowedDomains.map { it.lowercase() }.toSet(),
                permissionApprovalToken = meta?.permissionApprovalToken,
                encryptedSecrets = encryptedSecrets,
                updatedAtEpochMs = if (cfg.updatedAtEpochMs > 0L) cfg.updatedAtEpochMs else (meta?.installedAtEpochMs ?: now),
                deletedAtEpochMs = if (!cfg.installed) cfg.updatedAtEpochMs.takeIf { it > 0L } ?: now else null,
                deviceId = deviceId,
            )
        }

        audioExtensions.forEach { ext ->
            val slug = "audio:${ext.id}"
            records[slug] = PluginSyncRecord(
                slug = slug,
                kind = PluginSyncKind.AUDIO_EXTENSION,
                version = ext.version.ifBlank { "1.0.0" },
                installed = true,
                enabled = ext.enabled,
                updatedAtEpochMs = now,
                deviceId = deviceId,
            )
        }

        loadTombstones(storageDir).forEach { (slug, tombstone) ->
            if (!records.containsKey(slug)) records[slug] = tombstone
        }

        return PluginSyncLedger(updatedAtEpochMs = now, records = records)
    }

    suspend fun applyRemoteSecrets(
        configStore: PluginConfigStore,
        loginToken: String,
        record: PluginSyncRecord,
    ) {
        val blob = record.encryptedSecrets ?: return
        if (loginToken.isBlank()) return
        runCatching {
            val decrypted = PluginSecretCrypto.decryptCompact(loginToken, record.slug, blob)
            decrypted.forEach { (key, value) ->
                if (value.isNotEmpty()) configStore.putSecret(record.slug, key, value)
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed decrypting synced secrets for '${record.slug}'", err)
        }
    }

    suspend fun syncWithMediaHub(
        mediaHubUrl: String,
        loginToken: String,
        deviceId: String,
        syncEngine: PluginFleetSyncEngine,
        repoClient: GitHubPluginRepositoryClient,
        registry: PluginRegistry,
        configStore: PluginConfigStore,
        storageDir: File,
        liveAudioExtensions: List<LiveAudioExtension>,
        onInstallRemote: (sourceUrl: String, manifest: PluginManifest, kind: PluginSyncKind, record: PluginSyncRecord, requireApproval: Boolean) -> Unit,
        onUninstallRemote: (slug: String) -> Unit,
        onToggleAudio: suspend (extId: String, enabled: Boolean) -> Boolean,
        onFetchRemotePackage: suspend (sourceUrl: String, slug: String) -> de.faserf.plugin.RemotePluginPackage?,
    ): Result<Int> {
        if (mediaHubUrl.isBlank() || loginToken.isBlank()) {
            return Result.failure(IllegalStateException("Media Hub URL and login token required for plugin sync."))
        }
        val local = buildLocalLedger(registry, configStore, storageDir, liveAudioExtensions, loginToken, deviceId)
        val remote = syncEngine.fetchRemoteLedger(mediaHubUrl, loginToken).getOrElse { err ->
            FaserfLogger.w(TAG, "Plugin sync GET failed: ${err.message}", err)
            return Result.failure(err)
        }
        val decisions = syncEngine.reconcile(local, remote)
        val merged = LinkedHashMap<String, PluginSyncRecord>(local.records)
        var appliedCount = 0

        for (decision in decisions) {
            val target = decision.targetRecord ?: continue
            if (target.kind == PluginSyncKind.AUDIO_EXTENSION) {
                val extId = target.slug.removePrefix("audio:")
                val localExt = liveAudioExtensions.firstOrNull { it.id == extId }
                if (decision.action != SyncActionType.NO_OP && decision.action != SyncActionType.PUSH_LOCAL &&
                    (localExt == null || localExt.enabled != target.enabled)
                ) {
                    if (onToggleAudio(extId, target.enabled)) appliedCount++
                }
                merged[target.slug] = if (decision.action == SyncActionType.PUSH_LOCAL) local.records[target.slug] ?: target else target
                continue
            }
            when (decision.action) {
                SyncActionType.INSTALL_FROM_REMOTE,
                SyncActionType.UPGRADE_FROM_REMOTE,
                -> {
                    if (target.kind == PluginSyncKind.BUILTIN) {
                        val existing = registry.get(target.slug)
                        if (existing != null) {
                            configStore.setEnabled(existing.manifest, target.enabled)
                            applyRemoteSecrets(configStore, loginToken, target)
                            appliedCount++
                        }
                    } else if (target.sourceUrl.isNotBlank()) {
                        val pkg = onFetchRemotePackage(target.sourceUrl, target.slug)
                        if (pkg != null) {
                            onInstallRemote(target.sourceUrl, pkg.manifest, target.kind, target, false)
                            applyRemoteSecrets(configStore, loginToken, target)
                            appliedCount++
                        }
                    }
                    merged[target.slug] = target
                }
                SyncActionType.AWAIT_PERMISSION_APPROVAL -> {
                    if (target.sourceUrl.isNotBlank()) {
                        val pkg = onFetchRemotePackage(target.sourceUrl, target.slug)
                        if (pkg != null) {
                            onInstallRemote(target.sourceUrl, pkg.manifest, target.kind, target, true)
                        }
                    }
                }
                SyncActionType.UNINSTALL_FROM_REMOTE -> {
                    val existing = registry.get(target.slug)
                    if (existing != null && existing.manifest.builtin && !existing.manifest.isProtected) {
                        configStore.softUninstall(existing.manifest)
                        recordTombstone(storageDir, target.slug, PluginSyncKind.BUILTIN, target.version, target.deviceId)
                        merged[target.slug] = target
                        appliedCount++
                    } else if (target.kind != PluginSyncKind.BUILTIN) {
                        onUninstallRemote(target.slug)
                        recordTombstone(storageDir, target.slug, target.kind, target.version, target.deviceId)
                        merged[target.slug] = target
                        appliedCount++
                    }
                }
                SyncActionType.UPDATE_STATE_FROM_REMOTE -> {
                    val existing = registry.get(target.slug)
                    if (existing != null && !existing.manifest.coreProtected) {
                        val cur = configStore.load(existing.manifest)
                        configStore.save(
                            manifest = existing.manifest,
                            enabled = target.enabled,
                            options = cur.options,
                            personalization = cur.personalization,
                            legacyMigrated = cur.legacyMigrated,
                            installed = target.installed,
                            platformOverrides = target.platformOverrides.ifEmpty { cur.platformOverrides },
                        )
                        applyRemoteSecrets(configStore, loginToken, target)
                        appliedCount++
                    }
                    merged[target.slug] = target
                }
                SyncActionType.PROPAGATE_APPROVAL -> {
                    applyRemoteSecrets(configStore, loginToken, target)
                    merged[target.slug] = target
                    appliedCount++
                }
                SyncActionType.PUSH_LOCAL -> {
                    local.records[decision.slug]?.let { merged[decision.slug] = it }
                }
                SyncActionType.NO_OP -> {
                    merged[decision.slug] = target
                }
            }
        }

        val pushed = syncEngine.pushLedger(
            mediaHubUrl,
            loginToken,
            PluginSyncLedger(updatedAtEpochMs = System.currentTimeMillis(), records = merged),
        )
        return pushed.map { appliedCount }
    }
}
