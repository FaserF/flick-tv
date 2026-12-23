// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import de.faserf.launcherux.VirtualApps
import java.util.concurrent.ConcurrentHashMap

data class PhoneIconKey(
    val packageName: String,
    val shape: PhoneIconShape,
    val themed: Boolean,
    val bgTint: Int,
    val fgTint: Int,
)

/**
 * High-speed off-thread rasterizer & in-memory cache of adaptive, shape-masked,
 * and Android 13+ Monochrome Themed app icons so 120Hz grids & drawers never jank.
 */
object PhoneIconCache {
    private const val ICON_PX = 168
    private val cache = ConcurrentHashMap<PhoneIconKey, ImageBitmap>()

    fun peek(key: PhoneIconKey): ImageBitmap? = cache[key]

    fun getOrRender(
        context: Context,
        entry: AppEntry,
        shape: PhoneIconShape,
        themed: Boolean,
        bgTint: Int,
        fgTint: Int,
    ): ImageBitmap {
        val key = PhoneIconKey(entry.packageName, shape, themed, bgTint, fgTint)
        cache[key]?.let { return it }
        val drawable = resolvePhoneDrawable(context, entry)
        val bitmap = renderMasked(drawable, shape, themed, bgTint, fgTint).asImageBitmap()
        cache[key] = bitmap
        return bitmap
    }

    fun clear() = cache.clear()

    private fun resolvePhoneDrawable(context: Context, entry: AppEntry): Drawable? {
        val virtualRes = when (entry.packageName) {
            VirtualApps.LAUNCHER_PKG, VirtualApps.SETTINGS_PKG -> R.drawable.ic_virtual_settings
            VirtualApps.CINEMA_PKG -> R.drawable.ic_virtual_cinema
            VirtualApps.MUSIC_PKG, VirtualApps.MEDIA_HUB_PKG -> R.drawable.ic_virtual_music
            VirtualApps.VIDEO_PKG -> R.drawable.ic_virtual_video
            VirtualApps.HERMES_PKG -> R.drawable.ic_virtual_hermes
            VirtualApps.TV_REMOTE_PKG -> R.drawable.ic_virtual_remote
            VirtualApps.PLAY_STORE_PKG -> R.drawable.flick_icon
            else -> null
        }
        if (virtualRes != null) {
            return ContextCompat.getDrawable(context, virtualRes)
        }
        return entry.icon ?: entry.artwork
    }

    fun buildShapePath(shape: PhoneIconShape, size: Float): Path {
        val path = Path()
        val rect = RectF(0f, 0f, size, size)
        when (shape) {
            PhoneIconShape.CIRCLE -> path.addOval(rect, Path.Direction.CW)
            PhoneIconShape.ROUNDED_SQUARE -> {
                val r = size * 0.28f
                path.addRoundRect(rect, r, r, Path.Direction.CW)
            }
            PhoneIconShape.TEARDROP -> {
                val r = size * 0.5f
                val corner = size * 0.14f
                path.addRoundRect(rect, floatArrayOf(r, r, r, r, corner, corner, r, r), Path.Direction.CW)
            }
            PhoneIconShape.SQUIRCLE -> {
                val m = size / 2f
                val k = size * 0.08f
                path.moveTo(m, 0f)
                path.cubicTo(size - k, 0f, size, k, size, m)
                path.cubicTo(size, size - k, size - k, size, m, size)
                path.cubicTo(k, size, 0f, size - k, 0f, m)
                path.cubicTo(0f, k, k, 0f, m, 0f)
                path.close()
            }
        }
        return path
    }

    private fun renderMasked(
        drawable: Drawable?,
        shape: PhoneIconShape,
        themed: Boolean,
        bgTint: Int,
        fgTint: Int,
    ): Bitmap {
        val bmp = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val clipPath = buildShapePath(shape, ICON_PX.toFloat())
        canvas.save()
        canvas.clipPath(clipPath)

        if (themed) {
            canvas.drawColor(bgTint)
            val mono = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && drawable is AdaptiveIconDrawable) {
                drawable.monochrome?.mutate()
            } else {
                null
            }
            if (mono != null) {
                val pad = (ICON_PX * -0.22f).toInt()
                mono.setBounds(pad, pad, ICON_PX - pad, ICON_PX - pad)
                mono.colorFilter = PorterDuffColorFilter(fgTint, PorterDuff.Mode.SRC_IN)
                mono.draw(canvas)
            } else if (drawable != null) {
                val d = drawable.mutate()
                val pad = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && d is AdaptiveIconDrawable) {
                    (ICON_PX * -0.18f).toInt()
                } else {
                    (ICON_PX * 0.14f).toInt()
                }
                val target = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && d is AdaptiveIconDrawable) {
                    d.foreground ?: d
                } else {
                    d
                }
                target.setBounds(pad, pad, ICON_PX - pad, ICON_PX - pad)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
                    alpha = 235
                }
                canvas.saveLayer(0f, 0f, ICON_PX.toFloat(), ICON_PX.toFloat(), paint)
                target.draw(canvas)
                canvas.restore()
            }
        } else {
            canvas.drawColor(0xFF1E293B.toInt())
            if (drawable != null) {
                val d = drawable.mutate()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && d is AdaptiveIconDrawable) {
                    val inset = (ICON_PX * -0.25f).toInt()
                    d.background?.apply {
                        setBounds(inset, inset, ICON_PX - inset, ICON_PX - inset)
                        draw(canvas)
                    }
                    d.foreground?.apply {
                        setBounds(inset, inset, ICON_PX - inset, ICON_PX - inset)
                        draw(canvas)
                    }
                } else {
                    val aspect = if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                        d.intrinsicWidth.toFloat() / d.intrinsicHeight.toFloat()
                    } else 1f
                    if (aspect > 1.3f) {
                        // Wide banner fallback: center-crop cleanly inside the shape.
                        val h = ICON_PX
                        val w = (ICON_PX * aspect).toInt()
                        val ox = (ICON_PX - w) / 2
                        d.setBounds(ox, 0, ox + w, h)
                    } else {
                        val pad = (ICON_PX * 0.04f).toInt()
                        d.setBounds(pad, pad, ICON_PX - pad, ICON_PX - pad)
                    }
                    d.draw(canvas)
                }
            }
        }
        canvas.restore()
        return bmp
    }
}
