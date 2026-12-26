// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.audio.DesktopAudioLabConfig
import org.json.JSONObject
import java.util.UUID

data class DesktopMiniBarTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val streamUrl: String = "",
    val artworkUrl: String = "",
    val durationSec: Double = 0.0,
    val provider: String = "media_hub",
    val videoId: String? = null,
)

data class DesktopMusicOutboxOp(
    val id: String = UUID.randomUUID().toString(),
    val opType: String,
    val trackId: String,
    val payload: JSONObject = JSONObject(),
    val createdAtMs: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("op_type", opType)
        .put("track_id", trackId)
        .put("payload", payload)
        .put("created_at_ms", createdAtMs)
}

data class DesktopMusicStatsSummary(
    val rangeKey: String = "30d",
    val totalMinutes: Int = 0,
    val totalPlays: Int = 0,
    val topArtists: List<Pair<String, Int>> = emptyList(),
    val topTracks: List<Pair<String, Int>> = emptyList(),
)

data class DesktopRadioStation(
    val id: String,
    val name: String,
    val genre: String,
    val streamUrl: String,
)

data class DesktopMusicUiState(
    val currentTrack: DesktopMiniBarTrack? = null,
    val queue: List<DesktopMiniBarTrack> = emptyList(),
    val queueIndex: Int = 0,
    val isPlaying: Boolean = false,
    val positionSec: Double = 0.0,
    val durationSec: Double = 0.0,
    val volume: Float = 0.85f,
    val shuffle: Boolean = false,
    val repeatMode: String = "off",
    val likedIds: Set<String> = emptySet(),
    val activeDeck: String = "A",
    val isCrossfading: Boolean = false,
    val transitionProgress: Float = 0f,
    val immersiveOpen: Boolean = false,
    val audioLabOpen: Boolean = false,
    val shortcutsOpen: Boolean = false,
    val statsModalOpen: Boolean = false,
    val audioLab: DesktopAudioLabConfig = DesktopAudioLabConfig(),
    val showRomanization: Boolean = false,
    val showTranslation: Boolean = false,
    val lyricsOffsetMs: Int = 0,
    val lyricsTranslations: List<String> = emptyList(),
    val songMeaning: String = "",
    val relatedCredits: DesktopRelatedCredits = DesktopRelatedCredits(),
    val selectedMood: String = "Focus",
    val localFolders: List<String> = emptyList(),
    val localTracks: List<DesktopMiniBarTrack> = emptyList(),
    val radioStations: List<DesktopRadioStation> = DEFAULT_RADIO_STATIONS,
    val togetherRoomCode: String = "",
    val togetherPeers: List<String> = emptyList(),
    val togetherStatus: String = "",
    val sleepTimerRemainingSec: Int = 0,
    val sleepTimerEndOfTrack: Boolean = false,
    val statsSummary: DesktopMusicStatsSummary = DesktopMusicStatsSummary(),
    val pendingOutbox: List<DesktopMusicOutboxOp> = emptyList(),
) {
    companion object {
        val AI_MOODS = listOf("Focus", "Chill", "Workout", "Late Night", "Party", "Acoustic")
        val DEFAULT_RADIO_STATIONS = listOf(
            DesktopRadioStation("lofi_beats", "Lo-Fi Study Beats", "Lo-Fi / Chill", "https://streams.ilovemusic.de/iloveradio17.mp3"),
            DesktopRadioStation("synthwave", "Nightdrive Synthwave", "Electronic", "https://streams.ilovemusic.de/iloveradio21.mp3"),
            DesktopRadioStation("deep_focus", "Ambient Deep Focus", "Ambient", "https://streams.ilovemusic.de/iloveradio10.mp3"),
            DesktopRadioStation("deutsch_pop", "Top Hits Radio", "Pop", "https://streams.ilovemusic.de/iloveradio1.mp3"),
        )
    }
}
