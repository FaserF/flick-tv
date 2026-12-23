package de.faserf.mediahub.tv

import java.util.Locale

enum class VideoRouteTarget { NATIVE_MEDIA3, JELLYFIN_CLIENT, EXTERNAL_FALLBACK }

fun isDirectMediaUrl(url: String): Boolean {
    val trimmed = url.trim().lowercase(Locale.ROOT)
    if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://") && !trimmed.startsWith("rtsp://")) {
        return false
    }
    val path = trimmed.substringBefore('?').substringBefore('#')
    return listOf(".m3u8", ".mpd", ".mp4", ".mkv", ".webm", ".ts", ".mp3", ".flac", ".aac", ".ogg").any(path::endsWith) ||
        listOf("/live", "/stream", "master.m3u8", "iptv").any(trimmed::contains)
}

fun resolveVideoRoute(
    source: String,
    url: String,
    videoPlayerMode: String = "auto",
    hasController: Boolean = false,
    jellyfinClientInstalled: Boolean = false,
): VideoRouteTarget {
    val mode = videoPlayerMode.trim().lowercase(Locale.ROOT)
    val canNative = url.isNotBlank() && (hasController || isDirectMediaUrl(url))
    if (source.equals("jellyfin", ignoreCase = true)) {
        return when (mode) {
            "native_media3" -> if (url.isNotBlank()) VideoRouteTarget.NATIVE_MEDIA3 else VideoRouteTarget.EXTERNAL_FALLBACK
            "jellyfin_client" -> when {
                jellyfinClientInstalled -> VideoRouteTarget.JELLYFIN_CLIENT
                canNative -> VideoRouteTarget.NATIVE_MEDIA3
                else -> VideoRouteTarget.EXTERNAL_FALLBACK
            }
            else -> when {
                canNative -> VideoRouteTarget.NATIVE_MEDIA3
                jellyfinClientInstalled -> VideoRouteTarget.JELLYFIN_CLIENT
                else -> VideoRouteTarget.EXTERNAL_FALLBACK
            }
        }
    }
    return if (canNative) VideoRouteTarget.NATIVE_MEDIA3 else VideoRouteTarget.EXTERNAL_FALLBACK
}
