package de.faserf.mediahub.controller

import de.faserf.cinemaproto.api.MusicBitratePreset
import de.faserf.designsystem.lyrics.LyricLine
import de.faserf.designsystem.palette.FaserfArtworkPalette
import de.faserf.mediacore.engine.BiquadFilterMath
import de.faserf.mediacore.engine.EqPreset
import de.faserf.mediacore.engine.TransitionStyle
import de.faserf.mediacore.resolvers.SponsorBlockSegment
import de.faserf.mediacore.sync.MediaHubShelf
import de.faserf.mediacore.sync.PlaybackTrack

enum class PlayerVisualMode { AUDIO, VIDEO, CANVAS }
enum class LyricsDisplayStyle { CLASSIC, SPICY, KARAOKE }

data class NativePlayerUiState(
    val track: PlaybackTrack? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val queue: List<PlaybackTrack> = emptyList(),
    val lyrics: List<LyricLine> = emptyList(),
    val palette: FaserfArtworkPalette = FaserfArtworkPalette.Default,
    val visualMode: PlayerVisualMode = PlayerVisualMode.AUDIO,
    val outputMode: PlaybackOutputMode = PlaybackOutputMode.LOCAL_MEDIA3,
    val transitionStyle: TransitionStyle = TransitionStyle.SMART,
    val eqPreset: EqPreset = BiquadFilterMath.flat10Band(),
    val playbackSpeed: Float = 1.0f,
    val playbackPitch: Float = 1.0f,
    val skipSilence: Boolean = false,
    val sleepTimerMinutes: Int = 0,
    val sleepTimerRemainingSec: Int = 0,
    val sleepTimerEndOfTrack: Boolean = false,
    val softLimiterEnabled: Boolean = true,
    val lyricsStyle: LyricsDisplayStyle = LyricsDisplayStyle.SPICY,
    val pureMusicMode: Boolean = false,
    val queueHistoryCount: Int = 0,
    val syncStatusLabel: String = "synced",
    val shuffle: Boolean = false,
    val repeatMode: String = "off",
    val likedTrackIds: Set<String> = emptySet(),
    val codecBadge: String = "",
    val togetherRoomCode: String = "",
    val togetherConnected: Boolean = false,
    val togetherLastReaction: String = "",
    val sponsorSegments: List<SponsorBlockSegment> = emptyList(),
    val activeProviderFilter: MusicProviderFilter = MusicProviderFilter.ALL,
    val musicBitratePreset: MusicBitratePreset = MusicBitratePreset.ORIGINAL,
    val homeShelves: List<MediaShelf> = emptyList(),
    val providerShelves: List<MediaHubShelf> = emptyList(),
    val serverMusic: ServerMusicSnapshot = ServerMusicSnapshot(),
    val libraryTracks: List<PlaybackTrack> = emptyList(),
    val searchResults: List<PlaybackTrack> = emptyList(),
    val extensions: List<MediaExtensionInfo> = emptyList(),
    val togetherRooms: List<TogetherRoomInfo> = emptyList(),
    val castDevices: List<CastDeviceInfo> = emptyList(),
    val isLoadingCatalog: Boolean = false,
    val catalogError: String = "",
    val statusMessage: String = "",
    val audioLab: AudioLabDspConfig = AudioLabDspConfig(),
    val lookMode: MediaLookMode = MediaLookMode.IMMERSIVE_MESH,
    val amoledBlack: Boolean = false,
    val spectralReport: SpectralReport = SpectralReport(0, SpectralVerdict.UNKNOWN),
    val songMeaning: String = "",
    val lyricsOffsetMs: Long = 0L,
    val lyricsTranslations: List<String> = emptyList(),
    val relatedTracks: List<PlaybackTrack> = emptyList(),
    val relatedCredits: String = "",
    val samplesFeed: List<PlaybackTrack> = emptyList(),
    val podcastEpisodes: List<de.faserf.mediacore.podcast.PodcastEpisode> = emptyList(),
    val replaySummary: String = "",
    val aiDjCommentary: String = "",
    val askMusicAnswer: String = "",
    val extensionConsoleLogs: List<String> = emptyList(),
    val activeAudioRoute: AudioOutputRoute = AudioOutputRoute.SPEAKER,
    val showRomanization: Boolean = true,
    val showTranslation: Boolean = true,
    val radioStations: List<RadioStationItem> = emptyList(),
    val localTracks: List<LocalAudioItem> = emptyList(),
    val recentSearches: List<String> = emptyList(),
)
