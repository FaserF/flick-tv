package de.faserf.mediahub.controller

import de.faserf.cinemaproto.api.MusicBitratePreset
import de.faserf.mediacore.sync.MediaHubTrack
import de.faserf.mediacore.sync.MusicSourceProvider
import de.faserf.mediacore.sync.PlaybackTrack

/**
 * Provider filter pills shown across both TV and Phone native Music Virtual App screens.
 */
enum class MusicProviderFilter(
    val label: String,
    val shortLabel: String,
    val apiProvider: MusicSourceProvider,
    val isMediaServerBacked: Boolean = false,
) {
    ALL("All", "All", MusicSourceProvider.ALL),
    SPOTIFY("Spotify", "Spotify", MusicSourceProvider.SPOTIFY),
    YOUTUBE_MUSIC("YouTube Music", "YT Music", MusicSourceProvider.YOUTUBE_MUSIC),
    JELLYFIN_EMBY("Jellyfin & Emby", "JF / Emby", MusicSourceProvider.JELLYFIN, isMediaServerBacked = true),
    SOUNDCLOUD("SoundCloud", "SoundCloud", MusicSourceProvider.SOUNDCLOUD),
    RADIO("Radio", "Radio", MusicSourceProvider.RADIO),
    ;

    fun matchesSource(rawSource: String?): Boolean {
        if (this == ALL) return true
        val parsed = MusicSourceProvider.fromRaw(rawSource)
        return when (this) {
            ALL -> true
            JELLYFIN_EMBY -> parsed == MusicSourceProvider.JELLYFIN || parsed == MusicSourceProvider.EMBY
            else -> parsed == apiProvider
        }
    }

    fun matchesTrack(track: PlaybackTrack): Boolean = matchesSource(track.source)

    companion object {
        fun fromSource(rawSource: String?): MusicProviderFilter {
            val parsed = MusicSourceProvider.fromRaw(rawSource)
            return when (parsed) {
                MusicSourceProvider.SPOTIFY -> SPOTIFY
                MusicSourceProvider.YOUTUBE_MUSIC -> YOUTUBE_MUSIC
                MusicSourceProvider.JELLYFIN, MusicSourceProvider.EMBY -> JELLYFIN_EMBY
                MusicSourceProvider.SOUNDCLOUD -> SOUNDCLOUD
                MusicSourceProvider.RADIO -> RADIO
                else -> ALL
            }
        }
    }
}

/**
 * Maps a [MusicBitratePreset] to an integer kbps value for Media Hub stream resolution.
 */
fun MusicBitratePreset.toKbpsOrDefault(defaultKbps: Int = 320): Int =
    bitrateBps?.let { (it / 1_000L).toInt() } ?: defaultKbps

/**
 * Converts a multi-provider [MediaHubTrack] into a [PlaybackTrack] preserving provider metadata.
 */
fun MediaHubTrack.toPlaybackTrack(): PlaybackTrack = PlaybackTrack(
    id = id,
    uri = streamHintUrl.ifBlank { id },
    title = title,
    artist = artist,
    album = album,
    artworkUrl = artworkUrl,
    durationMs = durationMs,
    source = provider.apiKey,
)

/**
 * Resolves a human-readable badge label for any provider source string.
 */
fun providerBadgeLabel(rawSource: String?): String = when (MusicSourceProvider.fromRaw(rawSource)) {
    MusicSourceProvider.SPOTIFY -> "SPOTIFY"
    MusicSourceProvider.YOUTUBE_MUSIC -> "YT MUSIC"
    MusicSourceProvider.SOUNDCLOUD -> "SOUNDCLOUD"
    MusicSourceProvider.JELLYFIN -> "JELLYFIN"
    MusicSourceProvider.EMBY -> "EMBY"
    MusicSourceProvider.RADIO -> "RADIO"
    MusicSourceProvider.LOCAL -> "LOCAL"
    MusicSourceProvider.ALL -> "MUSIC"
}
