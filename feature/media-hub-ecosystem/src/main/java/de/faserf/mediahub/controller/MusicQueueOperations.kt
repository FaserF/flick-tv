package de.faserf.mediahub.controller

import de.faserf.designsystem.lyrics.LyricLine
import de.faserf.designsystem.lyrics.LyricWord
import de.faserf.mediacore.sync.MediaHubLyrics
import de.faserf.mediacore.sync.PlaybackTrack

/**
 * Pure, unit-testable queue mutations and lyrics mapping helpers for native Music playback.
 */
object MusicQueueOperations {
    fun playNext(
        queue: List<PlaybackTrack>,
        activeTrackId: String?,
        track: PlaybackTrack,
    ): List<PlaybackTrack> {
        val without = queue.filterNot { it.id == track.id && track.id.isNotBlank() }
        if (without.isEmpty()) return listOf(track)
        val activeIdx = activeTrackId
            ?.let { id -> without.indexOfFirst { it.id == id } }
            ?.takeIf { it >= 0 }
            ?: -1
        val insertIdx = (activeIdx + 1).coerceIn(0, without.size)
        return without.toMutableList().apply { add(insertIdx, track) }
    }

    fun addToQueue(
        queue: List<PlaybackTrack>,
        track: PlaybackTrack,
    ): List<PlaybackTrack> =
        if (track.id.isNotBlank() && queue.any { it.id == track.id }) queue else queue + track

    fun removeAt(
        queue: List<PlaybackTrack>,
        index: Int,
    ): List<PlaybackTrack> {
        if (index !in queue.indices) return queue
        return queue.toMutableList().apply { removeAt(index) }
    }

    fun move(
        queue: List<PlaybackTrack>,
        fromIndex: Int,
        toIndex: Int,
    ): List<PlaybackTrack> {
        if (fromIndex !in queue.indices || toIndex !in queue.indices || fromIndex == toIndex) return queue
        val mutable = queue.toMutableList()
        val item = mutable.removeAt(fromIndex)
        mutable.add(toIndex, item)
        return mutable
    }

    fun trackAt(queue: List<PlaybackTrack>, index: Int): PlaybackTrack? =
        queue.getOrNull(index)

    fun toDesignSystemLyrics(lyrics: MediaHubLyrics?): List<LyricLine> {
        if (lyrics == null) return emptyList()
        if (lyrics.lines.isNotEmpty()) {
            return lyrics.lines.mapIndexed { idx, line ->
                val start = (line.startMs + lyrics.offsetMs).coerceAtLeast(0L)
                val nextStart = lyrics.lines.getOrNull(idx + 1)?.let { (it.startMs + lyrics.offsetMs).coerceAtLeast(start + 500L) }
                    ?: (start + 4_000L)
                val end = if (line.endMs > line.startMs) (line.endMs + lyrics.offsetMs).coerceAtLeast(start + 250L) else nextStart
                LyricLine(
                    startMs = start,
                    endMs = end,
                    text = line.text,
                    words = line.syllables.map {
                        LyricWord(
                            text = it.text,
                            startMs = (it.startMs + lyrics.offsetMs).coerceAtLeast(0L),
                            endMs = (it.endMs + lyrics.offsetMs).coerceAtLeast(0L),
                        )
                    },
                    romanization = line.romanization.ifBlank { null },
                    translation = line.translation.ifBlank { null },
                )
            }
        }
        return lyrics.plainText
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapIndexed { idx, text ->
                LyricLine(
                    startMs = idx * 3_500L,
                    endMs = (idx + 1) * 3_500L,
                    text = text,
                )
            }
            .toList()
    }
}
