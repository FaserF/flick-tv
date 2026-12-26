// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import app.flick.tv.apps.AppEntry
import de.faserf.common.DreamNowPlayingSnapshot
import de.faserf.common.NowPlayingDreamBus
import de.faserf.pwaengine.PwaHostActivity
import de.faserf.pwaengine.PwaMediaBus
import de.faserf.pwaengine.PwaRegistryStore
import de.faserf.wallpaperstyle.MediaPlaybackStatus
import de.faserf.wallpaperstyle.MediaWallpaperSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File

/**
 * Bridges installed native PWAs (`de.faserf:pwa-engine-core`) into the launcher app grid,
 * Universal Search, separate Recents task launches, and Now Playing / Dynamic Wallpaper bus.
 */
object PwaLauncherBridge {
    const val PKG_PREFIX = "pwa."

    fun isPwaPackage(packageName: String): Boolean = packageName.startsWith(PKG_PREFIX)

    fun pwaIdFromPackage(packageName: String): String = packageName.removePrefix(PKG_PREFIX)

    fun buildAppEntries(context: Context): List<AppEntry> {
        if (!de.faserf.common.minios.MiniOsProviderBridge.isPluginActive("pwa-apps")) return emptyList()
        PwaRegistryStore.ensureLoaded(context)
        return PwaRegistryStore.apps.value.map { pwa ->
            val iconDrawable = pwa.iconPath
                ?.takeIf { it.isNotBlank() && File(it).exists() }
                ?.let { path -> runCatching { BitmapFactory.decodeFile(path)?.let { BitmapDrawable(context.resources, it) } }.getOrNull() }
            AppEntry(
                packageName = "$PKG_PREFIX${pwa.id}",
                name = pwa.shortName.ifBlank { pwa.name },
                artwork = iconDrawable,
                icon = iconDrawable,
                system = false,
                canUninstall = true,
                componentName = PwaHostActivity::class.java.name,
            )
        }
    }

    fun tryLaunch(context: Context, packageName: String): Boolean {
        if (!isPwaPackage(packageName)) return false
        val id = pwaIdFromPackage(packageName)
        PwaRegistryStore.ensureLoaded(context)
        val startUrl = PwaRegistryStore.apps.value.firstOrNull { it.id == id }?.startUrl.orEmpty()
        if (startUrl.isNotBlank()) {
            de.faserf.hamqtt.AutomationRuntimeBridge.dispatchUrlDomain(startUrl)
        }
        de.faserf.hamqtt.AutomationRuntimeBridge.dispatchForegroundApp(packageName)
        val intent = Intent(context, PwaHostActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("${PwaHostActivity.DEEP_LINK_SCHEME}://${PwaHostActivity.DEEP_LINK_HOST}?id=$id")
            putExtra(PwaHostActivity.EXTRA_PWA_ID, id)
            addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun startMediaBridge(scope: CoroutineScope) {
        scope.launch {
            PwaMediaBus.activeMedia.collectLatest { media ->
                if (!de.faserf.common.minios.MiniOsProviderBridge.isPluginActive("pwa-apps")) return@collectLatest
                if (media == null || media.title.isBlank()) {
                    NowPlayingDreamBus.markSourceStopped(MediaWallpaperSource.LOCAL_MEDIA_SESSION)
                    return@collectLatest
                }
                NowPlayingDreamBus.updateSource(
                    MediaWallpaperSource.LOCAL_MEDIA_SESSION,
                    DreamNowPlayingSnapshot(
                        title = media.title,
                        artist = media.artist,
                        album = media.album,
                        artworkUrl = media.artworkUrl.orEmpty(),
                        positionMs = media.positionMs,
                        durationMs = media.durationMs,
                        isPlaying = media.isPlaying,
                        source = MediaWallpaperSource.LOCAL_MEDIA_SESSION,
                        packageName = "$PKG_PREFIX${media.pwaId}",
                        playbackStatus = if (media.isPlaying) MediaPlaybackStatus.PLAYING else MediaPlaybackStatus.PAUSED,
                    ),
                )
            }
        }
    }
}
