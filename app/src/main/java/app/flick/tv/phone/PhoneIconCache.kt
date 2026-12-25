// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.os.Process
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import de.faserf.designsystem.launcher.AdaptiveAppIconRenderer
import de.faserf.designsystem.launcher.IconCacheKey
import de.faserf.designsystem.launcher.LauncherIconShape
import de.faserf.launcherux.VirtualApps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.math.abs

/**
 * High-speed off-thread rasterizer & cache delegating to `repo-template`
 * [AdaptiveAppIconRenderer]:
 * - Strictly refuses to cache `null` drawables (zero blank-circle poisoning!)
 * - Full-bleed adaptive icons clipped cleanly to [PhoneIconShape] (Squircle default)
 * - Supports Work / Private Space `userSerial`, API 35 `isArchived` cloud badge,
 *   and crisp vector icons for all `virtual.faserf.*` and `de.faserf.virtual.*` apps.
 */
object PhoneIconCache {
    private const val DEFAULT_ICON_PX = 192
    private const val LOW_RAM_LIMIT = 64
    private const val DEFAULT_LIMIT = 160
    private const val HIGH_RAM_LIMIT = 256
    @Volatile private var cache = LruCache<IconCacheKey, ImageBitmap>(DEFAULT_LIMIT)
    @Volatile private var cacheSized = false

    private fun ensureSized(context: Context) {
        if (cacheSized) return
        synchronized(this) {
            if (cacheSized) return
            val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val limit = when {
                am == null -> DEFAULT_LIMIT
                am.isLowRamDevice || am.memoryClass <= 128 -> LOW_RAM_LIMIT
                am.memoryClass >= 256 -> HIGH_RAM_LIMIT
                else -> DEFAULT_LIMIT
            }
            cache.resize(limit)
            cacheSized = true
        }
    }

    fun toLauncherShape(shape: PhoneIconShape): LauncherIconShape = when (shape) {
        PhoneIconShape.SQUIRCLE -> LauncherIconShape.SQUIRCLE
        PhoneIconShape.CIRCLE -> LauncherIconShape.CIRCLE
        PhoneIconShape.ROUNDED_SQUARE -> LauncherIconShape.ROUNDED_SQUARE
        PhoneIconShape.TEARDROP -> LauncherIconShape.TEARDROP
    }

    fun cacheKeyFor(
        entry: AppEntry,
        shape: PhoneIconShape,
        themed: Boolean,
        bgTint: Int,
        fgTint: Int,
        targetPx: Int = DEFAULT_ICON_PX,
    ): IconCacheKey {
        val provided = resolveVirtualDrawableHint(entry.packageName) || entry.icon != null || entry.artwork != null
        return IconCacheKey.create(
            packageName = entry.packageName,
            componentName = entry.componentName.ifBlank { null },
            userSerial = entry.userSerial,
            shape = toLauncherShape(shape),
            themed = themed,
            bgTint = bgTint,
            fgTint = fgTint,
            targetPx = targetPx,
            hasProvidedDrawable = provided,
        )
    }

    fun peek(key: IconCacheKey): ImageBitmap? = cache.get(key)

    fun getOrRender(
        context: Context,
        entry: AppEntry,
        shape: PhoneIconShape,
        themed: Boolean,
        bgTint: Int,
        fgTint: Int,
        targetPx: Int = DEFAULT_ICON_PX,
        iconPackPackage: String = "",
    ): ImageBitmap? {
        ensureSized(context)
        val key = cacheKeyFor(entry, shape, themed, bgTint, fgTint, targetPx)
        cache.get(key)?.let { return it }

        val providedDrawable = resolvePhoneDrawable(context, entry, iconPackPackage)
        val userHandle = if (entry.userSerial > 0L) {
            PhoneProfileSupport.findUserHandle(context, entry.userSerial)
        } else {
            Process.myUserHandle()
        }
        val rendered = AdaptiveAppIconRenderer.renderBitmap(
            context = context,
            packageName = entry.packageName,
            componentName = entry.componentName.ifBlank { null },
            userHandle = userHandle,
            userSerial = entry.userSerial,
            shape = toLauncherShape(shape),
            themed = themed,
            bgTint = bgTint,
            fgTint = fgTint,
            targetPx = targetPx,
            providedDrawable = providedDrawable,
        )
        // Guard against Android 13-17 monochrome / adaptive drawables rendering as blank solid circles.
        val validBitmap = when {
            rendered != null && hasVisibleIconContent(rendered) -> rendered
            themed -> AdaptiveAppIconRenderer.renderBitmap(
                context = context,
                packageName = entry.packageName,
                componentName = entry.componentName.ifBlank { null },
                userHandle = userHandle,
                userSerial = entry.userSerial,
                shape = toLauncherShape(shape),
                themed = false,
                bgTint = bgTint,
                fgTint = fgTint,
                targetPx = targetPx,
                providedDrawable = providedDrawable,
            )?.takeIf(::hasVisibleIconContent)
                ?: renderFallbackDrawableBitmap(context, entry, providedDrawable, shape, targetPx)
            else -> renderFallbackDrawableBitmap(context, entry, providedDrawable, shape, targetPx)
        } ?: return null

        val imageBitmap = validBitmap.asImageBitmap()
        // Never cache when no visible icon content existed (prevents blank-circle cache poisoning).
        cache.put(key, imageBitmap)
        return imageBitmap
    }

    /** Samples a 5x5 grid across the icon interior to reject transparent or uniform solid-color bitmaps. */
    internal fun hasVisibleIconContent(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 8 || h < 8) return false
        var refColor: Int? = null
        var opaqueCount = 0
        for (ix in 1..5) {
            val x = (w * ix) / 6
            for (iy in 1..5) {
                val y = (h * iy) / 6
                val px = bitmap.getPixel(x, y)
                if (Color.alpha(px) < 16) continue
                opaqueCount++
                val ref = refColor
                if (ref == null) {
                    refColor = px
                } else {
                    val delta = abs(Color.red(px) - Color.red(ref)) +
                        abs(Color.green(px) - Color.green(ref)) +
                        abs(Color.blue(px) - Color.blue(ref))
                    if (delta > 18) return true
                }
            }
        }
        return false
    }

    private fun renderFallbackDrawableBitmap(
        context: Context,
        entry: AppEntry,
        providedDrawable: Drawable?,
        shape: PhoneIconShape,
        targetPx: Int,
    ): Bitmap? {
        val drawable = providedDrawable
            ?: runCatching { context.packageManager.getApplicationIcon(entry.packageName) }.getOrNull()
            ?: return null
        val bitmap = Bitmap.createBitmap(targetPx, targetPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val clipPath = AdaptiveAppIconRenderer.buildShapePath(toLauncherShape(shape), targetPx.toFloat())
        canvas.save()
        canvas.clipPath(clipPath)
        drawable.mutate().apply {
            alpha = 255
            colorFilter = null
            setBounds(0, 0, targetPx, targetPx)
            draw(canvas)
        }
        canvas.restore()
        return bitmap.takeIf(::hasVisibleIconContent)
    }

    fun clear() {
        cache.evictAll()
        AdaptiveAppIconRenderer.bitmapCache.clear()
    }

    /** Trims icon bitmaps proportionally under Android memory pressure. */
    @Suppress("DEPRECATION")
    fun trim(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> {
                cache.evictAll()
                AdaptiveAppIconRenderer.bitmapCache.clear()
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                cache.trimToSize((cache.size() / 2).coerceAtLeast(16))
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> {
                cache.trimToSize(((cache.size() * 3) / 4).coerceAtLeast(32))
            }
        }
    }

    /** Pre-warms Drawer & Home icons off-thread with bounded concurrency for Frame-0 opens. */
    suspend fun prewarmAll(
        context: Context,
        entries: List<AppEntry>,
        shape: PhoneIconShape,
        themed: Boolean,
        bgTint: Int = 0xFF1E293B.toInt(),
        fgTint: Int = 0xFFFFFFFF.toInt(),
        targetPx: Int = DEFAULT_ICON_PX,
        concurrency: Int = 4,
    ) = coroutineScope {
        val appCtx = context.applicationContext
        val sem = Semaphore(concurrency.coerceAtLeast(1))
        entries.map { entry ->
            async(Dispatchers.Default) {
                sem.withPermit {
                    val key = cacheKeyFor(entry, shape, themed, bgTint, fgTint, targetPx)
                    if (cache.get(key) == null) {
                        runCatching { getOrRender(appCtx, entry, shape, themed, bgTint, fgTint, targetPx) }
                    }
                }
            }
        }.awaitAll()
    }

    private fun resolveVirtualDrawableHint(pkg: String): Boolean =
        pkg.startsWith("virtual.") || pkg.startsWith("de.faserf.virtual.")

    private fun resolvePhoneDrawable(context: Context, entry: AppEntry, iconPackPackage: String = ""): Drawable? {
        val pkg = entry.packageName
        if (iconPackPackage.isNotBlank() && !resolveVirtualDrawableHint(pkg)) {
            PhoneIconPackManager.resolveIconDrawable(context, iconPackPackage, pkg, entry.componentName.ifBlank { null })
                ?.let { return it }
        }
        val virtualSpec: Triple<Int, Int, Int>? = when {
            pkg == "de.faserf.virtual.agents" || pkg == "de.faserf.virtual.hermes.agy" ->
                Triple(R.drawable.ic_virtual_agents, 0xFF2E1065.toInt(), 0xFF7C3AED.toInt())
            pkg == "de.faserf.virtual.integrations" ->
                Triple(R.drawable.ic_virtual_integrations, 0xFF172554.toInt(), 0xFF2563EB.toInt())
            pkg == "de.faserf.virtual.updates" ->
                Triple(R.drawable.ic_virtual_updates, 0xFF14532D.toInt(), 0xFF16A34A.toInt())
            pkg == VirtualApps.PLAY_STORE_PKG ->
                Triple(R.drawable.ic_virtual_store, 0xFF0F172A.toInt(), 0xFF3B82F6.toInt())
            pkg == VirtualApps.LAUNCHER_PKG || pkg == VirtualApps.SETTINGS_PKG || pkg == "de.faserf.virtual.settings" ->
                Triple(R.drawable.ic_virtual_settings_fg, 0xFF0F172A.toInt(), 0xFF475569.toInt())
            pkg == VirtualApps.CINEMA_PKG || pkg == "de.faserf.virtual.cinema" ->
                Triple(R.drawable.ic_virtual_cinema_fg, 0xFF1E1B4B.toInt(), 0xFF4338CA.toInt())
            pkg == VirtualApps.MUSIC_PKG || pkg == "de.faserf.virtual.music" ->
                Triple(R.drawable.ic_virtual_music_fg, 0xFF064E3B.toInt(), 0xFF059669.toInt())
            pkg == VirtualApps.MEDIA_HUB_PKG ->
                Triple(R.drawable.ic_virtual_mediahub_fg, 0xFF064E3B.toInt(), 0xFF059669.toInt())
            pkg == VirtualApps.VIDEO_PKG || pkg == "de.faserf.virtual.video" ->
                Triple(R.drawable.ic_virtual_video_fg, 0xFF4C0519.toInt(), 0xFFE11D48.toInt())
            pkg == VirtualApps.HERMES_PKG || pkg == "de.faserf.virtual.hermes" || pkg.startsWith("de.faserf.virtual.hermes.") ->
                Triple(R.drawable.ic_virtual_hermes_fg, 0xFF0F172A.toInt(), 0xFF0284C7.toInt())
            pkg == VirtualApps.AUTOMATIONS_PKG || pkg == "de.faserf.virtual.automations" ->
                Triple(R.drawable.ic_virtual_automations_fg, 0xFF78350F.toInt(), 0xFFF59E0B.toInt())
            pkg == VirtualApps.TV_REMOTE_PKG || pkg == "de.faserf.virtual.tvremote" ->
                Triple(R.drawable.ic_virtual_remote_fg, 0xFF083344.toInt(), 0xFF0891B2.toInt())
            else -> null
        }
        if (virtualSpec != null) {
            val (fgRes, startColor, endColor) = virtualSpec
            val fg = ContextCompat.getDrawable(context, fgRes)?.mutate() ?: return null
            val bg = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(startColor, endColor))
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AdaptiveIconDrawable(bg, InsetDrawable(fg, 0.16f))
            } else {
                fg
            }
        }
        return entry.icon ?: entry.artwork
    }
}
