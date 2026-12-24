// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopCache
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

enum class DesktopSyncStatus { IDLE, SYNCED, OFFLINE_CACHED, ERROR }

data class DesktopSyncResult(
    val status: DesktopSyncStatus,
    val revision: Long,
    val updated: Boolean,
    val flushedOps: Int,
)

/**
 * Bitwarden-grade atomic offline vault & single-flight sync coordinator for Windows Desktop.
 * Mirrors the `de.faserf.mediacore.cache.OfflineSyncVault` contract on pure JVM.
 */
class DesktopOfflineSyncVault(
    private val vaultDir: File = DesktopCache.dataDirectory().resolve("offline_vault").toFile(),
) {
    private val snapshotFile = File(vaultDir, "sync_vault.json")
    private val outboxFile = File(vaultDir, "sync_outbox.json")
    private val mutex = Mutex()
    private var inFlight: Deferred<DesktopSyncResult>? = null

    @Synchronized
    fun readSnapshot(): JSONObject {
        if (!snapshotFile.isFile) return JSONObject().put("revision", 0L).put("last_sync_at_ms", 0L)
        return runCatching { JSONObject(snapshotFile.readText(StandardCharsets.UTF_8)) }
            .getOrDefault(JSONObject().put("revision", 0L).put("last_sync_at_ms", 0L))
    }

    @Synchronized
    fun writeSnapshotAtomic(snapshot: JSONObject) {
        writeAtomic(snapshotFile, snapshot.toString())
    }

    @Synchronized
    fun readOutbox(): JSONArray {
        if (!outboxFile.isFile) return JSONArray()
        return runCatching { JSONArray(outboxFile.readText(StandardCharsets.UTF_8)) }.getOrDefault(JSONArray())
    }

    @Synchronized
    fun enqueueOutboxOp(kind: String, payload: JSONObject = JSONObject(), opId: String = UUID.randomUUID().toString()): JSONObject {
        val op = JSONObject(payload.toString()).put("op_id", opId).put("kind", kind)
        val arr = readOutbox()
        for (i in 0 until arr.length()) {
            if (arr.optJSONObject(i)?.optString("op_id") == opId) return op
        }
        arr.put(op)
        writeAtomic(outboxFile, arr.toString())
        return op
    }

    @Synchronized
    fun acknowledgeOutbox(ackedIds: Set<String>) {
        if (ackedIds.isEmpty()) return
        val existing = readOutbox()
        val remaining = JSONArray()
        for (i in 0 until existing.length()) {
            val item = existing.optJSONObject(i) ?: continue
            if (item.optString("op_id") !in ackedIds) remaining.put(item)
        }
        writeAtomic(outboxFile, remaining.toString())
    }

    suspend fun fullSync(
        force: Boolean = false,
        fetchServerRevision: suspend () -> Long,
        pushOutbox: suspend (JSONArray) -> List<String>,
        fetchSnapshot: suspend () -> JSONObject,
        clockMs: () -> Long = { System.currentTimeMillis() },
    ): DesktopSyncResult = coroutineScope {
        val job = mutex.withLock {
            inFlight?.takeIf { it.isActive } ?: async {
                runCycle(force, fetchServerRevision, pushOutbox, fetchSnapshot, clockMs)
            }.also { inFlight = it }
        }
        try {
            job.await()
        } finally {
            mutex.withLock { if (inFlight === job) inFlight = null }
        }
    }

    private suspend fun runCycle(
        force: Boolean,
        fetchServerRevision: suspend () -> Long,
        pushOutbox: suspend (JSONArray) -> List<String>,
        fetchSnapshot: suspend () -> JSONObject,
        clockMs: () -> Long,
    ): DesktopSyncResult {
        val local = readSnapshot()
        val localRev = local.optLong("revision", 0L)
        val lastSync = local.optLong("last_sync_at_ms", 0L)
        var flushed = 0
        return try {
            val pending = readOutbox()
            if (pending.length() > 0) {
                val acked = pushOutbox(pending).toSet()
                acknowledgeOutbox(acked)
                flushed = acked.size
            }
            val serverRev = fetchServerRevision()
            if (!force && flushed == 0 && serverRev <= localRev && lastSync > 0L) {
                return DesktopSyncResult(DesktopSyncStatus.SYNCED, localRev, updated = false, flushedOps = 0)
            }
            val fresh = fetchSnapshot().put("last_sync_at_ms", clockMs())
            writeSnapshotAtomic(fresh)
            DesktopSyncResult(DesktopSyncStatus.SYNCED, fresh.optLong("revision", serverRev), updated = true, flushedOps = flushed)
        } catch (_: Exception) {
            DesktopSyncResult(DesktopSyncStatus.OFFLINE_CACHED, localRev, updated = false, flushedOps = flushed)
        }
    }

    private fun writeAtomic(target: File, content: String) {
        if (!vaultDir.exists()) vaultDir.mkdirs()
        val tmp = File(vaultDir, "${target.name}.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(content.toByteArray(StandardCharsets.UTF_8))
            fos.flush()
            runCatching { fos.fd.sync() }
        }
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
