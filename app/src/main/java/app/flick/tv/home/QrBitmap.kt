package app.flick.tv.home

import android.graphics.Bitmap
import android.util.LruCache
import app.flick.tv.hometext.HomeTextSetup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Cached QR bitmap helper reused by both [SmartFeedHero] (inline preview)
 * and [SmartFeedQrDialog] (full scannable modal). Generates bitmaps off the UI thread.
 */
internal object QrBitmap {
    private val cache = object : LruCache<String, Bitmap>(24) {}

    fun peek(url: String): Bitmap? {
        if (url.isBlank()) return null
        return synchronized(cache) { cache.get(url) }
    }

    fun generate(url: String): Bitmap? {
        if (url.isBlank()) return null
        synchronized(cache) { cache.get(url)?.let { return it } }
        val bmp = runCatching {
            val px = HomeTextSetup.qrPixels(url)
            Bitmap.createBitmap(px, HomeTextSetup.QR_SIZE, HomeTextSetup.QR_SIZE, Bitmap.Config.ARGB_8888)
        }.getOrNull() ?: return null
        synchronized(cache) { cache.put(url, bmp) }
        return bmp
    }

    suspend fun generateAsync(url: String): Bitmap? = withContext(Dispatchers.Default) {
        generate(url)
    }
}
