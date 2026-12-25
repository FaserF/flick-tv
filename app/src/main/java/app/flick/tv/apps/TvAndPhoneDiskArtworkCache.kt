// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.apps

import android.content.Context
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.platform.MemoryTrimSeverity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Persistent pre-scaled WebP disk cache (`filesDir/app_artwork_v2/`) + compact resident LRU
 * memory cache (~24 home/dock apps) so Frame 1 after Home return or LMK renders real banners
 * and icons in `< 25 ms` without blocking on `PackageManager` IPC or full drawable decoding.
 */
object TvAndPhoneDiskArtworkCache {
    private const val CACHE_DIR_NAME = "app_artwork_v2"
    private const val BANNER_WIDTH_PX = 320
    private const val BANNER_HEIGHT_PX = 180
    private const val ICON_SIZE_PX = 128
    private const val WEBP_QUALITY = 82
    private const val MAX_RESIDENT_ENTRIES = 24
    private const val TAG = "ArtworkDiskCache"

    private val writeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var pinnedPackages: Set<String> = emptySet()

    private val residentLock = Any()
    private val resident = object : LruCache<String, CachedDrawableEntry>(MAX_RESIDENT_ENTRIES) {}

    private data class CachedDrawableEntry(
        val packageName: String,
        val drawable: BitmapDrawable,
    )

    fun setPinnedPackages(packages: Set<String>) {
        pinnedPackages = packages
    }

    fun cacheKey(
        packageName: String,
        versionCode: Long,
        lastUpdateTime: Long,
        isBanner: Boolean,
    ): String {
        val raw = "$packageName|$versionCode|$lastUpdateTime|${if (isBanner) "b" else "i"}"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        val hex = buildString(24) {
            for (i in 0 until 12) {
                val b = digest[i].toInt() and 0xFF
                append("0123456789abcdef"[b ushr 4])
                append("0123456789abcdef"[b and 0x0F])
            }
        }
        val kind = if (isBanner) "b" else "i"
        return "${sanitizePrefix(packageName)}_${kind}_$hex"
    }

    fun readPackageVersionMeta(context: Context, packageName: String): Pair<Long, Long> =
        runCatching {
            val info = context.packageManager.getPackageInfo(packageName, 0)
            versionCodeOf(info) to info.lastUpdateTime
        }.getOrDefault(-1L to 0L)

    fun getCachedDrawable(
        context: Context,
        packageName: String,
        versionCode: Long,
        lastUpdateTime: Long,
        isBanner: Boolean,
    ): BitmapDrawable? {
        if (packageName.isBlank()) return null
        val key = cacheKey(packageName, versionCode, lastUpdateTime, isBanner)
        synchronized(residentLock) {
            resident.get(key)?.drawable?.let { return it }
        }
        val file = cacheFile(context, key)
        if (!file.exists() || file.length() <= 0L) return null
        val bitmap = runCatching { BitmapFactory.decodeFile(file.absolutePath) }
            .onFailure { FaserfLogger.w(TAG, "Failed decoding cached artwork for $packageName", it) }
            .getOrNull()
            ?: return null
        val drawable = BitmapDrawable(context.resources, bitmap)
        synchronized(residentLock) {
            resident.put(key, CachedDrawableEntry(packageName, drawable))
        }
        return drawable
    }

    fun putAsync(
        context: Context,
        packageName: String,
        versionCode: Long,
        lastUpdateTime: Long,
        drawable: Drawable?,
        isBanner: Boolean,
    ) {
        if (drawable == null || packageName.isBlank()) return
        val appContext = context.applicationContext
        writeScope.launch {
            putBlocking(appContext, packageName, versionCode, lastUpdateTime, drawable, isBanner)
        }
    }

    fun putBlocking(
        context: Context,
        packageName: String,
        versionCode: Long,
        lastUpdateTime: Long,
        drawable: Drawable,
        isBanner: Boolean,
    ): Boolean {
        val key = cacheKey(packageName, versionCode, lastUpdateTime, isBanner)
        val file = cacheFile(context, key)
        val bitmap = if (file.exists() && file.length() > 0L) {
            if (packageName in pinnedPackages) {
                runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
            } else {
                return true
            }
        } else {
            val targetW = if (isBanner) BANNER_WIDTH_PX else ICON_SIZE_PX
            val targetH = if (isBanner) BANNER_HEIGHT_PX else ICON_SIZE_PX
            renderScaledBitmap(drawable, targetW, targetH)?.also { scaled ->
                writeWebpAtomic(file, scaled)
            }
        } ?: return true

        if (packageName in pinnedPackages) {
            synchronized(residentLock) {
                resident.put(key, CachedDrawableEntry(packageName, BitmapDrawable(context.resources, bitmap)))
            }
        }
        return true
    }

    /**
     * Conservative memory trim: keeps pinned/visible home & dock icons resident on
     * `SOFT_BACKGROUND` and `MODERATE`, and only evicts non-pinned entries on `CRITICAL`.
     */
    fun trim(severity: MemoryTrimSeverity) {
        val pinned = pinnedPackages
        synchronized(residentLock) {
            when (severity) {
                MemoryTrimSeverity.SOFT_BACKGROUND -> Unit
                MemoryTrimSeverity.MODERATE,
                MemoryTrimSeverity.CRITICAL,
                -> {
                    // Preserve pinned/dock icons so Frame 1 after Home return is instantaneous.
                    val snapshot = resident.snapshot()
                    for ((key, entry) in snapshot) {
                        if (entry.packageName !in pinned) {
                            resident.remove(key)
                        }
                    }
                }
            }
        }
    }

    fun pruneStaleForPackage(context: Context, packageName: String, activeKeys: Set<String>) {
        val prefix = "${sanitizePrefix(packageName)}_"
        runCatching {
            val dir = File(context.filesDir, CACHE_DIR_NAME)
            if (!dir.exists()) return
            dir.listFiles()?.forEach { file ->
                if (file.name.startsWith(prefix) && file.name.endsWith(".webp")) {
                    val key = file.name.removeSuffix(".webp")
                    if (key !in activeKeys) file.delete()
                }
            }
        }.onFailure { FaserfLogger.w(TAG, "Prune failed for $packageName", it) }
    }

    internal fun residentSizeForTest(): Int = synchronized(residentLock) { resident.size() }

    private fun cacheFile(context: Context, key: String): File {
        val dir = File(context.filesDir, CACHE_DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "$key.webp")
    }

    private fun renderScaledBitmap(drawable: Drawable, maxW: Int, maxH: Int): Bitmap? = runCatching {
        val srcW = drawable.intrinsicWidth.takeIf { it > 0 } ?: maxW
        val srcH = drawable.intrinsicHeight.takeIf { it > 0 } ?: maxH
        val scale = max(maxW.toFloat() / srcW.toFloat(), maxH.toFloat() / srcH.toFloat())
        val outW = if (srcW >= maxW || srcH >= maxH) {
            val fit = minOf(maxW.toFloat() / srcW.toFloat(), maxH.toFloat() / srcH.toFloat())
            (srcW * fit).roundToInt().coerceIn(1, maxW)
        } else {
            (srcW * scale).roundToInt().coerceIn(1, maxW)
        }
        val outH = if (srcW >= maxW || srcH >= maxH) {
            val fit = minOf(maxW.toFloat() / srcW.toFloat(), maxH.toFloat() / srcH.toFloat())
            (srcH * fit).roundToInt().coerceIn(1, maxH)
        } else {
            (srcH * scale).roundToInt().coerceIn(1, maxH)
        }
        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, outW, outH)
        drawable.draw(canvas)
        bmp
    }.onFailure { FaserfLogger.w(TAG, "Bitmap render failed", it) }.getOrNull()

    private fun writeWebpAtomic(target: File, bitmap: Bitmap) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        runCatching {
            FileOutputStream(tmp).use { out ->
                val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                bitmap.compress(format, WEBP_QUALITY, out)
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }.onFailure {
            tmp.delete()
            FaserfLogger.w(TAG, "WebP cache write failed for ${target.name}", it)
        }
    }

    private fun versionCodeOf(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }

    private fun sanitizePrefix(pkg: String): String =
        pkg.replace(Regex("[^A-Za-z0-9._-]"), "_").take(40)
}
