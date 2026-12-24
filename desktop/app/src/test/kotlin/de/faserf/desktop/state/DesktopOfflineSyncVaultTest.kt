// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.audio.DesktopAudioLabConfig
import de.faserf.desktop.audio.MpvAudioLabBuilder
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class DesktopOfflineSyncVaultTest {
    @Test
    fun mpvBuilderIncludesSoftKneeLimiterByDefault() {
        val af = MpvAudioLabBuilder.buildLavfiFilter(DesktopAudioLabConfig())
        assertTrue(af.contains("alimiter="))
        val noLim = MpvAudioLabBuilder.buildLavfiFilter(DesktopAudioLabConfig(softLimiterEnabled = false))
        assertFalse(noLim.contains("alimiter="))
    }

    @Test
    fun desktopOfflineVaultPersistsFlushesAndFallsBack() = runTest {
        val dir = Files.createTempDirectory("desktop-vault-test").toFile()
        val vault = DesktopOfflineSyncVault(dir)
        vault.enqueueOutboxOp("lyrics_offset", JSONObject().put("track_id", "t1").put("offset_ms", 150), opId = "op-1")
        assertEquals(1, vault.readOutbox().length())

        var fetches = 0
        val res1 = vault.fullSync(
            fetchServerRevision = { 4L },
            pushOutbox = { batch -> List(batch.length()) { idx -> batch.getJSONObject(idx).getString("op_id") } },
            fetchSnapshot = {
                fetches++
                JSONObject().put("revision", 4L).put("likes", "[]")
            },
            clockMs = { 5_000L },
        )
        assertEquals(DesktopSyncStatus.SYNCED, res1.status)
        assertTrue(res1.updated)
        assertEquals(1, res1.flushedOps)
        assertEquals(0, vault.readOutbox().length())
        assertEquals(1, fetches)

        val res2 = vault.fullSync(
            fetchServerRevision = { 4L },
            pushOutbox = { emptyList() },
            fetchSnapshot = {
                fetches++
                JSONObject().put("revision", 4L)
            },
        )
        assertFalse(res2.updated)
        assertEquals(1, fetches)

        val offline = vault.fullSync(
            fetchServerRevision = { error("network down") },
            pushOutbox = { error("network down") },
            fetchSnapshot = { error("network down") },
        )
        assertEquals(DesktopSyncStatus.OFFLINE_CACHED, offline.status)
        assertEquals(4L, vault.readSnapshot().optLong("revision"))
    }
}
