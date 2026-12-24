// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginSecretVault
import de.faserf.plugin.sync.PluginFleetSyncEngine
import de.faserf.plugin.sync.PluginSyncKind
import de.faserf.plugin.sync.PluginSyncLedger
import de.faserf.plugin.sync.PluginSyncRecord
import de.faserf.plugin.sync.SyncActionType
import de.faserf.plugin.sync.SyncDecision
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM E2EE cipher for plugin secret blobs exchanged via `/api/v1/launcher/plugins/sync`.
 */
object DesktopPluginSecretsCipher {
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    fun deriveKey(accountBearerToken: String): SecretKeySpec {
        val digest = MessageDigest.getInstance("SHA-256").digest("shl-plugin-e2ee:$accountBearerToken".toByteArray(Charsets.UTF_8))
        return SecretKeySpec(digest, "AES")
    }

    fun encryptSecrets(secrets: Map<String, String>, bearerToken: String): String {
        if (secrets.isEmpty() || bearerToken.isBlank()) return ""
        val key = deriveKey(bearerToken)
        val iv = ByteArray(GCM_IV_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val json = JSONObject().apply { secrets.forEach { (k, v) -> put(k, v) } }.toString()
        val encrypted = cipher.doFinal(json.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + encrypted.size).apply {
            System.arraycopy(iv, 0, this, 0, iv.size)
            System.arraycopy(encrypted, 0, this, iv.size, encrypted.size)
        }
        return Base64.getEncoder().encodeToString(combined)
    }

    fun decryptSecrets(blobBase64: String, bearerToken: String): Map<String, String> {
        if (blobBase64.isBlank() || bearerToken.isBlank()) return emptyMap()
        val raw = Base64.getDecoder().decode(blobBase64)
        require(raw.size > GCM_IV_BYTES) { "Encrypted secrets blob is truncated" }
        val key = deriveKey(bearerToken)
        val iv = raw.copyOfRange(0, GCM_IV_BYTES)
        val ct = raw.copyOfRange(GCM_IV_BYTES, raw.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val obj = JSONObject(cipher.doFinal(ct).toString(Charsets.UTF_8))
        return buildMap { obj.keys().forEach { k -> put(k, obj.optString(k, "")) } }
    }
}

/**
 * Helper building & reconciling [PluginSyncLedger] snapshots for [DesktopPluginHost].
 */
class DesktopPluginSyncHelper(
    private val engine: PluginFleetSyncEngine = PluginFleetSyncEngine(),
) {
    fun buildLocalLedger(
        manifests: List<PluginManifest>,
        enabledBySlug: Map<String, Boolean>,
        sourceUrls: Map<String, String>,
        tombstones: Map<String, Long>,
        secretVault: PluginSecretVault,
        bearerToken: String,
        deviceId: String = "windows-desktop",
    ): PluginSyncLedger {
        val records = LinkedHashMap<String, PluginSyncRecord>()
        val now = System.currentTimeMillis()
        for (m in manifests) {
            val secrets = secretVault.listSecretKeys(m.slug).mapNotNull { k ->
                secretVault.getSecret(m.slug, k)?.let { k to it }
            }.toMap()
            val enc = DesktopPluginSecretsCipher.encryptSecrets(secrets, bearerToken).ifBlank { null }
            records[m.slug] = PluginSyncRecord(
                slug = m.slug,
                kind = if (m.builtin) PluginSyncKind.BUILTIN else PluginSyncKind.GITHUB,
                version = m.version,
                installed = true,
                enabled = enabledBySlug[m.slug] ?: true,
                sourceUrl = sourceUrls[m.slug].orEmpty(),
                approvedDomains = m.allowedDomains.toSet(),
                requestedDomains = m.allowedDomains.toSet(),
                encryptedSecrets = enc,
                updatedAtEpochMs = now,
                deviceId = deviceId,
            )
        }
        for ((slug, deletedAt) in tombstones) {
            if (slug in records) continue
            records[slug] = PluginSyncRecord(
                slug = slug,
                kind = PluginSyncKind.GITHUB,
                version = "0.0.0",
                installed = false,
                enabled = false,
                updatedAtEpochMs = deletedAt,
                deletedAtEpochMs = deletedAt,
                deviceId = deviceId,
            )
        }
        return PluginSyncLedger(updatedAtEpochMs = now, records = records)
    }

    suspend fun sync(
        baseUrl: String,
        bearerToken: String,
        local: PluginSyncLedger,
    ): Result<Pair<List<SyncDecision>, PluginSyncLedger>> = runCatching {
        val remote = engine.fetchRemoteLedger(baseUrl, bearerToken).getOrElse { PluginSyncLedger() }
        val decisions = engine.reconcile(local, remote)
        val mergedRecords = LinkedHashMap<String, PluginSyncRecord>(local.records)
        for (d in decisions) {
            when (d.action) {
                SyncActionType.INSTALL_FROM_REMOTE,
                SyncActionType.UPGRADE_FROM_REMOTE,
                SyncActionType.UNINSTALL_FROM_REMOTE,
                SyncActionType.PROPAGATE_APPROVAL,
                -> d.targetRecord?.let { mergedRecords[d.slug] = it }
                else -> Unit
            }
        }
        val merged = PluginSyncLedger(updatedAtEpochMs = System.currentTimeMillis(), records = mergedRecords)
        val pushed = engine.pushLedger(baseUrl, bearerToken, merged).getOrDefault(merged)
        decisions to pushed
    }
}
