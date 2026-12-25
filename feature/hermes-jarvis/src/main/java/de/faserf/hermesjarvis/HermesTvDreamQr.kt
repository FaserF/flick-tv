// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import de.faserf.common.FaserfLogger

/**
 * Offline ZXing QR bitmap cache for the native TV DreamService insight cards.
 * Keeps `HermesTvDreamViews.kt` compact and avoids network calls for QR rendering.
 */
internal object HermesTvDreamQr {
    private const val TAG = "DreamQr"
    private const val QR_PX = 160
    private val cache = object : LruCache<String, Bitmap>(16) {}

    fun bitmapFor(url: String): Bitmap? {
        val trimmed = url.trim()
        if (trimmed.isBlank() || trimmed.length > 2200) return null
        if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
            return null
        }
        synchronized(cache) {
            cache.get(trimmed)?.takeUnless { it.isRecycled }?.let { return it }
        }
        return runCatching {
            val hints = mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 1,
                EncodeHintType.CHARACTER_SET to "UTF-8",
            )
            val matrix = QRCodeWriter().encode(trimmed, BarcodeFormat.QR_CODE, QR_PX, QR_PX, hints)
            val pixels = IntArray(QR_PX * QR_PX) { idx ->
                if (matrix[idx % QR_PX, idx / QR_PX]) Color.BLACK else Color.WHITE
            }
            val bmp = Bitmap.createBitmap(pixels, QR_PX, QR_PX, Bitmap.Config.ARGB_8888)
            synchronized(cache) { cache.put(trimmed, bmp) }
            bmp
        }.onFailure { err ->
            FaserfLogger.w(TAG, "DreamService QR generation failed: ${err.message}", err)
        }.getOrNull()
    }

    fun buildQrBox(context: Context, qrUrl: String, caption: String = ""): View? {
        val bmp = bitmapFor(qrUrl) ?: return null
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = context.dreamDp(8).toFloat()
            }
            setPadding(context.dreamDp(4), context.dreamDp(4), context.dreamDp(4), context.dreamDp(3))
        }
        box.addView(
            ImageView(context).apply {
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = caption.ifBlank { "QR code" }
            },
            LinearLayout.LayoutParams(context.dreamDp(58), context.dreamDp(58)),
        )
        box.addView(
            TextView(context).apply {
                text = caption.ifBlank { "Scan" }.take(10)
                textSize = 7.5f
                setTextColor(Color.parseColor("#0F172A"))
                gravity = Gravity.CENTER
            },
        )
        return box
    }
}
