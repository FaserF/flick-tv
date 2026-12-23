package app.flick.tv.home

import android.graphics.Bitmap
import app.flick.tv.hometext.HomeTextSetup

/**
 * Shared local QR bitmap helper reused by both [SmartFeedHero] (inline preview)
 * and [SmartFeedQrDialog] (full scannable modal).
 */
internal object QrBitmap {
    fun generate(url: String): Bitmap? {
        if (url.isBlank()) return null
        return runCatching {
            val px = HomeTextSetup.qrPixels(url)
            Bitmap.createBitmap(px, HomeTextSetup.QR_SIZE, HomeTextSetup.QR_SIZE, Bitmap.Config.ARGB_8888)
        }.getOrNull()
    }
}
