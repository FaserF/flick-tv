// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import de.faserf.common.DreamNowPlayingSnapshot
import de.faserf.common.FaserfLogger
import de.faserf.common.NowPlayingDreamBus
import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.wallpaperstyle.MediaWallpaperPolicy
import de.faserf.wallpaperstyle.WallpaperCompositionMode
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.min

/** Result of resolving and rendering a media-adaptive wallpaper for TV or Phone. */
data class ResolvedMediaWallpaper(
    val bitmap: Bitmap,
    val credit: String,
    val accentArgb: Int,
    val mode: WallpaperCompositionMode,
)

/**
 * Multi-tier media artwork resolver & compositor shared by Android TV DreamService,
 * Smartphone Lockscreen (`FLAG_LOCK`), and `MediaAdaptiveLiveWallpaperService`.
 *
 * Resolution order:
 * 1. Direct HD backdrop hint (Jellyfin `Backdrop/0`, YouTube `maxresdefault.jpg`)
 * 2. Hermes Hub `/api/v1/media/backdrop` (TheAudioDB fanart, Deezer XL, iTunes 1200px, cached)
 * 3. On-device fallback (Deezer artist XL / iTunes 1200px)
 * 4. Snapshot `artworkUrl`
 * 5. In-memory MediaSession artwork bitmap (`NowPlayingDreamBus.latestSessionArtworkBitmap`)
 */
object MediaAmbientBackdropRenderer {
    private val httpClient = FaserfHttpPool.client(connectTimeoutMs = 4_000, readTimeoutMs = 6_000, followRedirects = true)
    private val renderedCache = object : LruCache<String, ResolvedMediaWallpaper>(6) {}

    fun resolveAndRender(
        context: Context,
        snapshot: DreamNowPlayingSnapshot,
        targetWidth: Int,
        targetHeight: Int,
        isPortrait: Boolean,
        hermesUrl: String,
        hermesToken: String = "",
        drawCenterCoverCard: Boolean = true,
    ): ResolvedMediaWallpaper? {
        val safeW = targetWidth.coerceIn(320, 2560)
        val safeH = targetHeight.coerceIn(320, 2560)
        val cacheKey = "${snapshot.toCandidate().identityKey}|${safeW}x$safeH|$isPortrait|$drawCenterCoverCard"
        renderedCache.get(cacheKey)?.let { if (!it.bitmap.isRecycled) return it }

        val (rawBmp, creditLabel, hasDedicatedBackdrop) = fetchBestSourceBitmap(
            context = context,
            snapshot = snapshot,
            hermesUrl = hermesUrl,
            hermesToken = hermesToken,
        ) ?: return null

        val mode = MediaWallpaperPolicy.resolveCompositionMode(
            imageWidth = rawBmp.width,
            imageHeight = rawBmp.height,
            isPortraitTarget = isPortrait,
            hasDedicatedBackdrop = hasDedicatedBackdrop,
        )
        val accentArgb = snapshot.accentArgb ?: extractAccentColor(rawBmp)
        val composed = when (mode) {
            WallpaperCompositionMode.FULL_BLEED_FANART ->
                renderFullBleed(rawBmp, safeW, safeH, accentArgb, isPortrait)
            WallpaperCompositionMode.AMBIENT_BLUR_COMPOSITE,
            WallpaperCompositionMode.NORMAL_AMBIENT,
            -> renderAmbientComposite(rawBmp, safeW, safeH, accentArgb, isPortrait, drawCenterCoverCard)
        }
        val result = ResolvedMediaWallpaper(
            bitmap = composed,
            credit = creditLabel,
            accentArgb = accentArgb,
            mode = mode,
        )
        renderedCache.put(cacheKey, result)
        return result
    }

    private data class FetchedSource(val bitmap: Bitmap, val credit: String, val isBackdrop: Boolean)

    private fun fetchBestSourceBitmap(
        context: Context,
        snapshot: DreamNowPlayingSnapshot,
        hermesUrl: String,
        hermesToken: String,
    ): FetchedSource? {
        val titleArtistCredit = listOf(snapshot.title, snapshot.artist).filter { it.isNotBlank() }.joinToString(" — ")

        // 1. Direct HD backdrop hint (Jellyfin / YouTube)
        if (snapshot.backdropUrl.startsWith("http")) {
            downloadBitmapCached(context, snapshot.backdropUrl)?.let {
                return FetchedSource(it, titleArtistCredit, isBackdrop = true)
            }
        }

        // 2. Hermes Hub cached resolver (TheAudioDB / Deezer / iTunes)
        if (hermesUrl.startsWith("http") && (snapshot.artist.isNotBlank() || snapshot.title.isNotBlank())) {
            queryHermesBackdrop(hermesUrl, hermesToken, snapshot)?.let { (url, isWide, src) ->
                downloadBitmapCached(context, url)?.let {
                    return FetchedSource(it, listOf(titleArtistCredit, src).filter(String::isNotBlank).joinToString(" • "), isWide)
                }
            }
        }

        // 3. On-device public fallback (Deezer XL artist photo -> iTunes 1200px)
        if (snapshot.artist.isNotBlank()) {
            queryDeezerArtistUrl(snapshot.artist)?.let { url ->
                downloadBitmapCached(context, url)?.let {
                    return FetchedSource(it, titleArtistCredit, isBackdrop = false)
                }
            }
        }

        // 4. Direct artwork URI from snapshot
        if (snapshot.artworkUrl.startsWith("http")) {
            downloadBitmapCached(context, snapshot.artworkUrl)?.let {
                return FetchedSource(it, titleArtistCredit, isBackdrop = false)
            }
        }

        // 5. In-memory MediaSession artwork bitmap
        val key = NowPlayingDreamBus.sessionBitmapKey(snapshot.packageName, snapshot.title, snapshot.artist)
        NowPlayingDreamBus.latestSessionArtworkBitmap?.let { (storedKey, bmp) ->
            if (storedKey == key && !bmp.isRecycled) {
                return FetchedSource(bmp, titleArtistCredit, isBackdrop = false)
            }
        }
        return null
    }

    private fun queryHermesBackdrop(
        hermesUrl: String,
        hermesToken: String,
        snapshot: DreamNowPlayingSnapshot,
    ): Triple<String, Boolean, String>? = runCatching {
        val enc = { s: String -> URLEncoder.encode(s, StandardCharsets.UTF_8.name()) }
        val url = "${hermesUrl.trimEnd('/')}/api/v1/media/backdrop" +
            "?artist=${enc(snapshot.artist)}&title=${enc(snapshot.title)}" +
            "&album=${enc(snapshot.album)}&artwork_url=${enc(snapshot.artworkUrl)}"
        val req = Request.Builder().url(url).apply {
            if (hermesToken.isNotBlank()) header("Authorization", "Bearer $hermesToken")
        }.build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val json = JSONObject(resp.body?.string().orEmpty())
            val backdrop = json.optString("backdrop_url")
            if (!backdrop.startsWith("http")) return@use null
            Triple(backdrop, json.optBoolean("is_widescreen", false), json.optString("source", ""))
        }
    }.onFailure { FaserfLogger.d("MediaBackdrop", "Hermes backdrop lookup skipped: ${it.message}") }.getOrNull()

    private fun queryDeezerArtistUrl(artist: String): String? = runCatching {
        val clean = artist.substringBefore(" feat.").substringBefore(" ft.").substringBefore(",").trim()
        val enc = URLEncoder.encode(clean, StandardCharsets.UTF_8.name())
        val req = Request.Builder().url("https://api.deezer.com/search/artist?q=$enc&limit=1").build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val first = JSONObject(resp.body?.string().orEmpty()).optJSONArray("data")?.optJSONObject(0) ?: return@use null
            first.optString("picture_xl").ifBlank { first.optString("picture_big") }.takeIf { it.startsWith("http") }
        }
    }.onFailure { FaserfLogger.d("MediaBackdrop", "Deezer artist fallback skipped: ${it.message}") }.getOrNull()

    private fun downloadBitmapCached(context: Context, url: String): Bitmap? {
        val dir = File(context.cacheDir, "media_backdrops").apply { mkdirs() }
        val hash = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
        val disk = File(dir, "$hash.img")
        if (disk.exists() && disk.length() > 2048) {
            decodeSampled(disk.absolutePath, 1920, 1080)?.let { return it }
        }
        return runCatching {
            val req = Request.Builder().url(url).header("User-Agent", "SmartHomeLauncher/1.0").build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val bytes = resp.body?.bytes() ?: return@use null
                if (bytes.size < 1024) return@use null
                FileOutputStream(disk).use { it.write(bytes) }
                dir.listFiles()?.sortedBy { it.lastModified() }?.let { files ->
                    if (files.size > 32) files.take(files.size - 32).forEach { it.delete() }
                }
                decodeSampled(disk.absolutePath, 1920, 1080)
            }
        }.onFailure { FaserfLogger.d("MediaBackdrop", "Image download failed for $url: ${it.message}") }.getOrNull()
    }

    private fun decodeSampled(path: String, reqW: Int, reqH: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while ((bounds.outHeight / 2) / sample >= reqH && (bounds.outWidth / 2) / sample >= reqW) sample *= 2
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 })
    } catch (_: OutOfMemoryError) {
        renderedCache.evictAll()
        null
    } catch (_: Exception) {
        null
    }

    private fun renderFullBleed(src: Bitmap, w: Int, h: Int, accent: Int, isPortrait: Boolean): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val scale = max(w.toFloat() / src.width, h.toFloat() / src.height)
        val drawW = src.width * scale
        val drawH = src.height * scale
        val left = (w - drawW) / 2f
        val top = (h - drawH) / 2f
        canvas.drawBitmap(src, null, RectF(left, top, left + drawW, top + drawH), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))

        // Subtle readability gradient tuned for TV widgets or phone lockscreen clock
        val topAlpha = if (isPortrait) 135 else 85
        val scrim = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(Color.argb(topAlpha, 2, 6, 23), Color.argb(40, Color.red(accent), Color.green(accent), Color.blue(accent)), Color.argb(195, 2, 6, 23)),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), scrim)
        return out
    }

    private fun renderAmbientComposite(
        src: Bitmap,
        w: Int,
        h: Int,
        accent: Int,
        isPortrait: Boolean,
        drawCenterCoverCard: Boolean = true,
    ): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        // Downscale -> fast multi-pass box blur -> upscale for creamy ambient background
        val blurW = 48
        val blurH = (blurW * h / w).coerceIn(28, 96)
        val tiny = Bitmap.createScaledBitmap(src, blurW, blurH, true)
        val blurred = fastBoxBlur(tiny, radius = 4)
        if (blurred !== tiny) tiny.recycle()
        canvas.drawBitmap(blurred, Rect(0, 0, blurred.width, blurred.height), RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        blurred.recycle()

        // Tinted glass scrim for legibility
        val tint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(Color.argb(165, 6, 10, 22), Color.argb(120, Color.red(accent) / 2, Color.green(accent) / 2, Color.blue(accent) / 2), Color.argb(215, 2, 6, 23)),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), tint)
        if (!drawCenterCoverCard) return out

        // Framed cover artwork positioned cleanly so lockscreen clock (top) & TV HUD (bottom) stay unobstructed
        val boxMax = if (isPortrait) min(w * 0.68f, h * 0.34f) else min(w * 0.28f, h * 0.44f)
        val srcAspect = src.width.toFloat() / src.height.toFloat().coerceAtLeast(1f)
        val cardW = if (srcAspect >= 1f) boxMax else boxMax * srcAspect
        val cardH = if (srcAspect >= 1f) boxMax / srcAspect else boxMax
        val cx = w / 2f
        val cy = if (isPortrait) h * 0.52f else h * 0.44f
        val rect = RectF(cx - cardW / 2f, cy - cardH / 2f, cx + cardW / 2f, cy + cardH / 2f)
        val radius = min(cardW, cardH) * 0.06f

        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 0, 0, 0)
        }
        canvas.drawRoundRect(RectF(rect.left, rect.top + 14f, rect.right, rect.bottom + 20f), radius, radius, shadowPaint)

        val clipPath = android.graphics.Path().apply { addRoundRect(rect, radius, radius, android.graphics.Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawBitmap(src, null, rect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        canvas.restore()

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.argb(64, 255, 255, 255)
        }
        canvas.drawRoundRect(rect, radius, radius, borderPaint)
        return out
    }

    private fun fastBoxBlur(src: Bitmap, radius: Int): Bitmap {
        val w = src.width
        val h = src.height
        val pix = IntArray(w * h)
        src.getPixels(pix, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        repeat(2) {
            for (y in 0 until h) {
                for (x in 0 until w) {
                    var r = 0; var g = 0; var b = 0; var c = 0
                    val x0 = (x - radius).coerceAtLeast(0)
                    val x1 = (x + radius).coerceAtMost(w - 1)
                    val y0 = (y - radius).coerceAtLeast(0)
                    val y1 = (y + radius).coerceAtMost(h - 1)
                    for (ny in y0..y1) {
                        val row = ny * w
                        for (nx in x0..x1) {
                            val p = pix[row + nx]
                            r += (p shr 16) and 0xFF
                            g += (p shr 8) and 0xFF
                            b += p and 0xFF
                            c++
                        }
                    }
                    out[y * w + x] = Color.rgb(r / c, g / c, b / c)
                }
            }
            out.copyInto(pix)
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Samples the artwork to compute a vibrant dominant ARGB seed color for Monet / WallpaperColors. */
    fun extractAccentColor(bitmap: Bitmap): Int {
        val tiny = runCatching { Bitmap.createScaledBitmap(bitmap, 16, 16, true) }.getOrNull()
            ?: return Color.parseColor("#38BDF8")
        var best = Color.parseColor("#38BDF8")
        var bestScore = -1f
        val hsv = FloatArray(3)
        for (y in 0 until tiny.height) {
            for (x in 0 until tiny.width) {
                val c = tiny.getPixel(x, y)
                Color.colorToHSV(c, hsv)
                val sat = hsv[1]
                val valB = hsv[2]
                if (valB < 0.18f || valB > 0.96f) continue
                val score = sat * (1f - kotlin.math.abs(valB - 0.55f))
                if (score > bestScore) {
                    bestScore = score
                    best = c
                }
            }
        }
        if (tiny !== bitmap) tiny.recycle()
        return best
    }
}
