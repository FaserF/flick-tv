package app.flick.tv.home

import android.graphics.Bitmap
import android.util.LruCache
import app.flick.tv.hometext.HomeTextSetup
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Cached QR bitmap helper reused by both [SmartFeedHero] (inline preview),
 * [SmartFeedQrDialog] (full scannable modal), and [QrSsoLoginDialog].
 * Generates bitmaps off the UI thread and never returns recycled bitmaps.
 */
internal object QrBitmap {
    private const val TAG = "QrBitmap"
    private val cache = object : LruCache<String, Bitmap>(24) {}

    fun peek(url: String): Bitmap? {
        if (url.isBlank()) return null
        return synchronized(cache) {
            cache.get(url)?.takeUnless { it.isRecycled }
        }
    }

    fun generate(url: String): Bitmap? {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return null
        peek(trimmed)?.let { return it }
        val bmp = runCatching {
            val px = HomeTextSetup.qrPixels(trimmed)
            Bitmap.createBitmap(px, HomeTextSetup.QR_SIZE, HomeTextSetup.QR_SIZE, Bitmap.Config.ARGB_8888)
        }.onFailure { err ->
            FaserfLogger.w(TAG, "QR generation failed for length=${trimmed.length}: ${err.message}", err)
        }.getOrNull() ?: return null
        synchronized(cache) { cache.put(trimmed, bmp) }
        return bmp
    }

    suspend fun generateAsync(url: String): Bitmap? = withContext(Dispatchers.Default) {
        generate(url)
    }
}
