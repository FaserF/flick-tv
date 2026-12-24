package app.flick.tv.ambilight

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import androidx.palette.graphics.Palette
import app.flick.tv.home.DeniedArtworkAuthorities
import de.faserf.common.FaserfLogger

/**
 * Extracts a cached dominant/vibrant RGB color from the currently playing media session's
 * artwork so Ambilight falls back smoothly on DRM/black frames.
 */
internal class MediaArtworkColorResolver(private val appContext: Context) {
    @Volatile private var lastArtworkKey = ""
    @Volatile private var lastArtworkColor: RgbColor? = null

    fun resolve(): RgbColor? = runCatching {
        val msm = appContext.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return null
        val cn = ComponentName(appContext.packageName, "de.faserf.hamqtt.LauncherNotificationListenerService")
        val controllers = msm.getActiveSessions(cn)
        val playing = controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: return null
        val md = playing.metadata ?: return null
        val key = "${playing.packageName}:${md.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()}"
        if (key == lastArtworkKey && lastArtworkColor != null) return lastArtworkColor
        val bmp: Bitmap = md.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            ?: run {
                val uriStr = md.getString(MediaMetadata.METADATA_KEY_ART_URI)
                    ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
                    ?: return null
                if (!DeniedArtworkAuthorities.isAllowed(uriStr)) return null
                val uri = Uri.parse(uriStr)
                if (uri.scheme == "content" || uri.scheme == "file") {
                    try {
                        appContext.contentResolver.openInputStream(uri)?.use(BitmapFactory::decodeStream)
                    } catch (err: Exception) {
                        DeniedArtworkAuthorities.recordDeniedIfPermissionError(uriStr, err) { auth ->
                            FaserfLogger.d("MediaArtworkColor", "Skipped non-exported artwork provider '$auth'")
                        }
                        null
                    }
                } else null
            } ?: return null
        val swatch = Palette.from(bmp).maximumColorCount(8).generate().let { it.vibrantSwatch ?: it.dominantSwatch }
            ?: return null
        val rgb = RgbColor(
            (swatch.rgb shr 16) and 0xFF,
            (swatch.rgb shr 8) and 0xFF,
            swatch.rgb and 0xFF,
        )
        lastArtworkKey = key
        lastArtworkColor = rgb
        rgb
    }.getOrNull()
}
