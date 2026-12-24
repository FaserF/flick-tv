package de.faserf.mediahub

import de.faserf.common.JellyfinRecItem

enum class MediaFilter(val labelEn: String, val labelDe: String) {
    ALL("All", "Alle"),
    MOVIES("Movies", "Filme"),
    SERIES("Series", "Serien"),
    LIVE_TV("Live TV", "Live-TV"),
}

enum class MediaProvider(val badge: String) {
    JELLYFIN("JELLYFIN"),
    SEERR("SEERR"),
    IPTV("LIVE TV"),
}

data class MediaDetailItem(
    val id: String,
    val title: String,
    val overview: String = "",
    val mediaType: String = "movie",
    val year: String = "",
    val runtimeMin: Int = 0,
    val imdb: String = "",
    val rottenTomatoes: String = "",
    val tmdb: String = "",
    val qualityTag: String = "",
    val genres: List<String> = emptyList(),
    val backdropUrl: String = "",
    val posterUrl: String = "",
    val streamUrl: String = "",
    val progress: Float = 0f,
    val seerrId: Int? = null,
    val seerrStatus: Int = 0,
    val providers: List<MediaProvider> = emptyList(),
    val source: String = "jellyfin",
    val subtitle: String = "",
    val jellyfinItemId: String = "",
) {
    val isSeries: Boolean
        get() = mediaType.equals("tv", ignoreCase = true) ||
            mediaType.equals("series", ignoreCase = true) ||
            mediaType.equals("episode", ignoreCase = true)

    val isLive: Boolean
        get() = source.equals("iptv", ignoreCase = true) || MediaProvider.IPTV in providers

    val isAvailableInJellyfin: Boolean
        get() = MediaProvider.JELLYFIN in providers || seerrStatus == 5

    val seerrStatusLabel: String
        get() = when (seerrStatus) {
            5 -> "AVAILABLE"
            2, 3 -> "REQUESTED"
            4 -> "PARTIAL"
            else -> "REQUEST"
        }

    val heroImageUrl: String
        get() = backdropUrl.ifBlank { posterUrl }
}

fun seerrStatusLabel(status: Int): String = when (status) {
    5 -> "AVAILABLE"
    2, 3 -> "REQUESTED"
    4 -> "PARTIAL"
    else -> "REQUEST"
}

fun fromEcosystemItem(item: EcosystemMediaItem): MediaDetailItem {
    val normalizedType = when {
        item.mediaType.isNotBlank() -> item.mediaType
        item.subtitle.contains("S", ignoreCase = true) && Regex("""S\d+E\d+""", RegexOption.IGNORE_CASE).containsMatchIn(item.subtitle) -> "series"
        else -> "movie"
    }
    return MediaDetailItem(
        id = item.id,
        title = item.title,
        overview = item.overview.ifBlank { item.subtitle },
        mediaType = normalizedType,
        year = item.year,
        runtimeMin = item.runtimeMin,
        imdb = item.rating,
        qualityTag = item.qualityTag,
        genres = item.genres,
        backdropUrl = item.backdropUrl.ifBlank { item.imageUrl },
        posterUrl = item.imageUrl,
        streamUrl = item.streamUrl,
        progress = item.progress,
        providers = listOf(MediaProvider.JELLYFIN),
        source = item.source,
        subtitle = item.subtitle,
        jellyfinItemId = if (item.source.equals("jellyfin", ignoreCase = true)) item.id.removePrefix("jf_") else "",
    )
}

fun fromJellyfinRec(item: JellyfinRecItem): MediaDetailItem = MediaDetailItem(
    id = "jf_${item.id}",
    title = item.title,
    overview = item.subtitle,
    mediaType = item.mediaType.lowercase(),
    year = item.year,
    imdb = item.imdb,
    rottenTomatoes = item.rottenTomatoes,
    qualityTag = item.qualityTag,
    genres = item.genres,
    backdropUrl = item.backdropUrl,
    posterUrl = item.backdropUrl,
    providers = listOf(MediaProvider.JELLYFIN),
    source = "jellyfin",
    subtitle = item.reasonTag,
    jellyfinItemId = item.id,
)

fun fromSeerrItem(item: SeerrDiscoverItem): MediaDetailItem {
    val providers = buildList {
        if (item.status == 5) add(MediaProvider.JELLYFIN)
        add(MediaProvider.SEERR)
    }
    return MediaDetailItem(
        id = "seerr_${item.mediaType}_${item.id}",
        title = item.title,
        overview = item.overview,
        mediaType = item.mediaType.ifBlank { "movie" },
        year = item.year,
        tmdb = item.rating,
        backdropUrl = item.backdropUrl.ifBlank { item.posterUrl },
        posterUrl = item.posterUrl,
        seerrId = item.id,
        seerrStatus = item.status,
        providers = providers,
        source = if (item.status == 5) "jellyfin" else "seerr",
        jellyfinItemId = if (item.status == 5) item.id.toString() else "",
    )
}

fun fromIptvChannel(ch: IptvChannelItem): MediaDetailItem = MediaDetailItem(
    id = "iptv_${ch.id}",
    title = "${ch.number} ${ch.name}".trim(),
    overview = ch.currentProgram.ifBlank { "Live TV channel" },
    mediaType = "live",
    backdropUrl = ch.logoUrl,
    posterUrl = ch.logoUrl,
    streamUrl = ch.streamUrl,
    providers = listOf(MediaProvider.IPTV),
    source = "iptv",
    subtitle = ch.currentProgram,
)

fun matchesMediaFilter(filter: MediaFilter, mediaType: String, isLive: Boolean = false): Boolean = when (filter) {
    MediaFilter.ALL -> true
    MediaFilter.MOVIES -> !isLive && (
        mediaType.equals("movie", ignoreCase = true) ||
            mediaType.isBlank()
        )
    MediaFilter.SERIES -> !isLive && (
        mediaType.equals("tv", ignoreCase = true) ||
            mediaType.equals("series", ignoreCase = true) ||
            mediaType.equals("episode", ignoreCase = true)
        )
    MediaFilter.LIVE_TV -> isLive || mediaType.equals("live", ignoreCase = true)
}

fun filterMediaItems(items: List<MediaDetailItem>, filter: MediaFilter): List<MediaDetailItem> =
    items.filter { matchesMediaFilter(filter, it.mediaType, it.isLive) }
