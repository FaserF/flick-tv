// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import android.content.Context
import de.faserf.designsystem.lyrics.LyricLine
import de.faserf.designsystem.lyrics.LyricWord
import de.faserf.mediacore.cache.LibraryMutationOutbox
import de.faserf.mediacore.cache.OfflineSyncCoordinator
import de.faserf.mediacore.cache.OfflineSyncVault
import de.faserf.mediacore.cache.OfflineVaultSnapshot
import de.faserf.mediacore.cache.SyncCycleResult
import de.faserf.mediacore.engine.SpatialAudioProbeResult
import de.faserf.mediacore.engine.TvSpatialAudioBridge
import de.faserf.mediacore.extensions.ExtensionModuleSpec
import de.faserf.mediacore.extensions.QuickJsExtensionRuntime
import de.faserf.mediacore.lyrics.AdvancedLyricsCodec
import de.faserf.mediacore.lyrics.LrcCodec
import de.faserf.mediacore.lyrics.SyncedLyricLine
import de.faserf.mediacore.queue.ContentFilterEngine
import de.faserf.mediacore.queue.QueueHistoryStore
import de.faserf.mediacore.queue.SavedQueueSnapshot
import de.faserf.mediacore.resolvers.FuzzyTitleMatcher
import de.faserf.mediacore.resolvers.TitleMatchVerdict
import de.faserf.mediacore.sync.MediaHubApi
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediacore.transfer.M3uCodec
import de.faserf.mediacore.transfer.M3uTrack
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Integrates unused `media-core` capabilities cleanly inside `feature/media-hub-ecosystem`:
 * - [QueueHistoryStore] (replaced queue snapshots + undo stack)
 * - [ContentFilterEngine] (Pure Music mode + blocked words)
 * - [OfflineSyncCoordinator] + [OfflineSyncVault]
 * - [QuickJsExtensionRuntime] bounded sandbox bridge for `plugins/audio-extensions/scripts/` JS modules
 * - [M3uCodec] playlist export/import
 * - [FuzzyTitleMatcher] track matching
 * - [LrcCodec] + [AdvancedLyricsCodec] (TTML, duets, furigana/ruby tokens, pause dots)
 */
class MediaCoreCapabilitiesHost(
    context: Context,
    private val api: MediaHubApi,
    private val outbox: LibraryMutationOutbox,
) {
    private val appContext = context.applicationContext
    private val vaultFile = File(appContext.filesDir, "music_offline_vault.json")
    val vault = OfflineSyncVault(vaultFile)
    val queueHistory = QueueHistoryStore(maxSaved = 20, minTracks = 2, maxUndoDepth = 15)
    private var quickJsRuntime: QuickJsExtensionRuntime? = null

    val syncCoordinator = OfflineSyncCoordinator(
        vault = vault,
        outbox = outbox,
        fetchServerRevision = {
            val res = api.home()
            if (res.ok) runCatching { JSONObject(res.body).optLong("revision", 1L) }.getOrDefault(1L) else 0L
        },
        pushOutboxBatch = { pending ->
            if (pending.isEmpty()) emptyList()
            else {
                val res = api.syncOutbox(outbox.toBatchRequestJson())
                if (res.ok) pending.map { it.clientMutationId } else emptyList()
            }
        },
        fetchSnapshot = {
            val libRes = api.library()
            val tracks = if (libRes.ok) MediaHubCatalogParser.parseLibraryTracks(libRes.body) else emptyList()
            val json = JSONArray().apply { tracks.forEach { put(JSONObject().put("id", it.id).put("title", it.title).put("artist", it.artist)) } }
            OfflineVaultSnapshot(
                revision = System.currentTimeMillis(),
                lastSyncAtMs = System.currentTimeMillis(),
                payloadJson = JSONObject().put("tracks", json).toString(),
            )
        },
    )

    suspend fun runOfflineSync(force: Boolean = false): SyncCycleResult =
        syncCoordinator.fullSync(force = force)

    fun recordQueueSnapshot(contextTitle: String, tracks: List<PlaybackTrack>) {
        if (tracks.size < 2) return
        queueHistory.pushUndo(tracks.map { it.id })
        queueHistory.recordReplacedQueue(
            SavedQueueSnapshot(
                id = "q_${System.currentTimeMillis()}",
                contextTitle = contextTitle,
                trackIds = tracks.map { it.id },
                savedAtMs = System.currentTimeMillis(),
            ),
        )
    }

    fun filterTracks(
        tracks: List<PlaybackTrack>,
        pureMusicMode: Boolean,
        blockedWords: Collection<String> = emptyList(),
    ): List<PlaybackTrack> {
        if (!pureMusicMode && blockedWords.isEmpty()) return tracks
        val engine = ContentFilterEngine(filteredWords = blockedWords, pureMusicMode = pureMusicMode)
        return tracks.filterNot { engine.shouldBlock(it.title, it.artist, it.album) }
    }

    fun exportQueueToM3u(tracks: List<PlaybackTrack>): String = M3uCodec.export(
        tracks.map {
            M3uTrack(
                title = it.title,
                artist = it.artist,
                durationSec = if (it.durationMs > 0L) (it.durationMs / 1000L).toInt() else -1,
                location = it.uri.ifBlank { it.id },
            )
        },
    )

    fun importM3uToTracks(m3uContent: String): List<PlaybackTrack> =
        M3uCodec.parse(m3uContent).mapIndexed { idx, entry ->
            PlaybackTrack(
                id = "m3u:$idx:${entry.location.hashCode()}",
                uri = entry.location,
                title = entry.title,
                artist = entry.artist,
                durationMs = if (entry.durationSec > 0) entry.durationSec * 1000L else 0L,
                source = "m3u",
            )
        }

    fun matchTrackTitles(
        targetTitle: String,
        targetArtist: String,
        targetDurationSec: Double?,
        candidateTitle: String,
        candidateArtist: String,
        candidateDurationSec: Double?,
    ): TitleMatchVerdict = FuzzyTitleMatcher.evaluate(
        targetTitle = targetTitle,
        targetArtist = targetArtist,
        targetDurationSec = targetDurationSec,
        candidateTitle = candidateTitle,
        candidateArtist = candidateArtist,
        candidateDurationSec = candidateDurationSec,
    )

    fun parseRichLyrics(rawContent: String, offsetMs: Long = 0L): List<LyricLine> {
        val trimmed = rawContent.trim()
        if (trimmed.isEmpty()) return emptyList()
        val synced: List<SyncedLyricLine> = when {
            trimmed.startsWith("<") && trimmed.contains("tt", ignoreCase = true) ->
                AdvancedLyricsCodec.parseTtml(trimmed, offsetMs)
            trimmed.contains("[") && trimmed.contains("]") ->
                LrcCodec.parseLrc(trimmed, offsetMs)
            else ->
                AdvancedLyricsCodec.parseEmbeddedTagPayload(trimmed, offsetMs)
        }
        return synced.map { line ->
            val (cleanText, _) = AdvancedLyricsCodec.extractRubyTokens(line.text)
            LyricLine(
                startMs = line.startMs,
                endMs = line.endMs.coerceAtLeast(line.startMs + 250L),
                text = cleanText.ifBlank { line.text },
                words = line.words.map { LyricWord(text = it.text, startMs = it.startMs, endMs = it.endMs) },
                romanization = line.romanization.ifBlank { null },
            )
        }
    }

    suspend fun evaluateExtensionScript(
        extensionId: String,
        version: String,
        script: String,
        expectedSha256: String? = null,
    ): Result<String> {
        val runtime = quickJsRuntime ?: QuickJsExtensionRuntime().also { quickJsRuntime = it }
        return runtime.execute(
            ExtensionModuleSpec(
                id = extensionId,
                version = version,
                script = script,
                expectedSha256 = expectedSha256,
            ),
        )
    }

    /** Probes TV 16 IAMF/Eclipsa, Spatializer, HDMI Atmos/DTS-HD, or DSP virtual spatial fallback. */
    fun probeSpatialAudio(preferredDspFallbackId: String = "wide_stereo"): SpatialAudioProbeResult =
        TvSpatialAudioBridge.probe(appContext, preferredDspFallbackId)

    fun close() {
        quickJsRuntime?.close()
        quickJsRuntime = null
    }
}
