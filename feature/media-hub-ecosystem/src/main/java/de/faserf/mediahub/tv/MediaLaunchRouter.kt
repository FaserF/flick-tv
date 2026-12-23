package de.faserf.mediahub.tv

import android.content.Context
import de.faserf.common.EcosystemConfigStore

/**
 * 100% native playback targets for the Core-6 Music & Media Hub module.
 * External third-party media client launches are intentionally disabled.
 */
enum class MediaPlaybackTarget {
    NATIVE_MEDIA3,
    NATIVE_MUSIC,
    NATIVE_CINEMA,
    CAST_RECEIVER,
}

/**
 * Pure priority resolver enforcing 100% native playback across Music, Media Hub, and Cinema.
 * Never routes to external Spotify, YouTube Music, or third-party media client packages.
 */
fun resolvePreferredMediaTarget(
    isLive: Boolean,
    hasStreamUrl: Boolean,
    hasNativeController: Boolean,
    videoPlayerMode: String = "auto",
    isAudioTrack: Boolean = false,
    preferCast: Boolean = false,
): MediaPlaybackTarget {
    if (preferCast) return MediaPlaybackTarget.CAST_RECEIVER
    if (isAudioTrack) return MediaPlaybackTarget.NATIVE_MUSIC
    val mode = videoPlayerMode.trim().lowercase()
    return when {
        isLive && hasStreamUrl -> MediaPlaybackTarget.NATIVE_MEDIA3
        mode == "native_music" -> MediaPlaybackTarget.NATIVE_MUSIC
        mode == "native_cinema" -> MediaPlaybackTarget.NATIVE_CINEMA
        hasStreamUrl && hasNativeController -> MediaPlaybackTarget.NATIVE_MEDIA3
        hasStreamUrl -> MediaPlaybackTarget.NATIVE_MEDIA3
        else -> MediaPlaybackTarget.NATIVE_CINEMA
    }
}

fun isAppInstalled(context: Context, pkg: String): Boolean {
    if (pkg.isBlank()) return false
    return context.packageManager.getLeanbackLaunchIntentForPackage(pkg) != null ||
        context.packageManager.getLaunchIntentForPackage(pkg) != null
}

/**
 * Routes playback strictly inside native surfaces (Music, Media3, Cinema, or Cast receiver).
 * External app callbacks are kept only as no-stream fallbacks to internal players.
 */
fun launchMediaTarget(
    @Suppress("UNUSED_PARAMETER") context: Context,
    target: MediaPlaybackTarget,
    @Suppress("UNUSED_PARAMETER") configStore: EcosystemConfigStore,
    streamUrl: String,
    title: String,
    onNativePlay: () -> Unit,
    onExternalPlay: (String, String) -> Unit = { _, _ -> },
    onCastPlay: () -> Unit = onNativePlay,
) {
    when (target) {
        MediaPlaybackTarget.NATIVE_MEDIA3,
        MediaPlaybackTarget.NATIVE_MUSIC,
        -> onNativePlay()
        MediaPlaybackTarget.NATIVE_CINEMA -> {
            if (streamUrl.isNotBlank()) onNativePlay() else onExternalPlay(title, streamUrl)
        }
        MediaPlaybackTarget.CAST_RECEIVER -> onCastPlay()
    }
}
