package de.faserf.mediahub.tv

import android.content.Context
import android.content.Intent
import android.net.Uri
import de.faserf.common.EcosystemConfigStore

enum class MediaPlaybackTarget {
    PLEZY,
    JELLYFIN_APP,
    NATIVE_MEDIA3,
    EXTERNAL,
}

const val DEFAULT_PLEZY_PKG = "com.edde746.plezy"
const val DEFAULT_JELLYFIN_TV_PKG = "org.jellyfin.androidtv"

/**
 * Pure priority resolver for Jellyfin-available items:
 * Plezy first (configured override or default package) -> Jellyfin Android TV -> Native Media3 -> External.
 */
fun resolvePreferredMediaTarget(
    isLive: Boolean,
    plezyInstalled: Boolean,
    jellyfinInstalled: Boolean,
    hasStreamUrl: Boolean,
    hasNativeController: Boolean,
    videoPlayerMode: String = "auto",
): MediaPlaybackTarget {
    if (isLive) {
        return if (hasStreamUrl && (hasNativeController || isDirectMediaUrl("http://live.m3u8"))) {
            MediaPlaybackTarget.NATIVE_MEDIA3
        } else {
            MediaPlaybackTarget.EXTERNAL
        }
    }
    val mode = videoPlayerMode.trim().lowercase()
    if (mode == "native_media3" && hasStreamUrl) return MediaPlaybackTarget.NATIVE_MEDIA3
    if (mode == "jellyfin_client" && jellyfinInstalled) return MediaPlaybackTarget.JELLYFIN_APP
    return when {
        plezyInstalled -> MediaPlaybackTarget.PLEZY
        jellyfinInstalled -> MediaPlaybackTarget.JELLYFIN_APP
        hasStreamUrl && (hasNativeController || true) -> MediaPlaybackTarget.NATIVE_MEDIA3
        else -> MediaPlaybackTarget.EXTERNAL
    }
}

fun resolvePlezyPackage(configStore: EcosystemConfigStore): String {
    val cfg = configStore.current
    return cfg.jellyfinClientPackage.trim().ifBlank {
        cfg.plezyPackage.trim().ifBlank { DEFAULT_PLEZY_PKG }
    }
}

fun isAppInstalled(context: Context, pkg: String): Boolean {
    if (pkg.isBlank()) return false
    return context.packageManager.getLeanbackLaunchIntentForPackage(pkg) != null ||
        context.packageManager.getLaunchIntentForPackage(pkg) != null
}

fun launchMediaTarget(
    context: Context,
    target: MediaPlaybackTarget,
    configStore: EcosystemConfigStore,
    streamUrl: String,
    title: String,
    onNativePlay: () -> Unit,
    onExternalPlay: (String, String) -> Unit,
) {
    val plezyPkg = resolvePlezyPackage(configStore)
    when (target) {
        MediaPlaybackTarget.PLEZY -> {
            if (!launchPackageWithOptionalStream(context, plezyPkg, streamUrl)) {
                if (!launchPackageWithOptionalStream(context, DEFAULT_JELLYFIN_TV_PKG, streamUrl)) {
                    if (streamUrl.isNotBlank()) onNativePlay() else onExternalPlay(title, streamUrl)
                }
            }
        }
        MediaPlaybackTarget.JELLYFIN_APP -> {
            if (!launchPackageWithOptionalStream(context, DEFAULT_JELLYFIN_TV_PKG, streamUrl)) {
                if (streamUrl.isNotBlank()) onNativePlay() else onExternalPlay(title, streamUrl)
            }
        }
        MediaPlaybackTarget.NATIVE_MEDIA3 -> onNativePlay()
        MediaPlaybackTarget.EXTERNAL -> onExternalPlay(title, streamUrl)
    }
}

private fun launchPackageWithOptionalStream(context: Context, pkg: String, streamUrl: String): Boolean {
    if (pkg.isBlank()) return false
    if (streamUrl.isNotBlank()) {
        val viewIntent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(Uri.parse(streamUrl), "video/*")
            .setPackage(pkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(viewIntent) }.isSuccess) return true
    }
    val launch = context.packageManager.getLeanbackLaunchIntentForPackage(pkg)
        ?: context.packageManager.getLaunchIntentForPackage(pkg)
        ?: return false
    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching { context.startActivity(launch) }.isSuccess
}
