// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Rect as AndroidRect
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Process
import android.view.View
import androidx.compose.ui.geometry.Rect
import androidx.core.content.ContextCompat
import app.flick.tv.R
import de.faserf.common.FaserfLogger
import de.faserf.launcherux.VirtualApps
import kotlin.math.roundToInt

data class PhoneShortcutInfo(
    val id: String,
    val packageName: String,
    val shortLabel: String,
    val longLabel: String,
    val icon: Drawable?,
    val isVirtual: Boolean,
    val intentUri: String = "",
)

/**
 * Queries native Android `LauncherApps` static/dynamic/pinned shortcuts plus
 * SmartHome Launcher virtual app shortcuts and dispatches clip-reveal launches.
 */
object PhoneShortcuts {
    fun loadForPackage(context: Context, packageName: String, limit: Int = 5): List<PhoneShortcutInfo> {
        if (packageName.startsWith("virtual.")) {
            return virtualShortcutsFor(context, packageName).take(limit)
        }
        val la = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps ?: return emptyList()
        if (!runCatching { la.hasShortcutHostPermission() }.getOrDefault(false)) {
            return emptyList()
        }
        val query = LauncherApps.ShortcutQuery()
            .setPackage(packageName)
            .setQueryFlags(
                LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED,
            )
        val raw: List<ShortcutInfo> = runCatching {
            la.getShortcuts(query, Process.myUserHandle()).orEmpty()
        }.onFailure {
            FaserfLogger.d("PhoneShortcuts", "Shortcut query failed for $packageName: ${it.message}")
        }.getOrDefault(emptyList())

        val density = context.resources.displayMetrics.densityDpi
        return raw
            .filter { it.isEnabled }
            .sortedBy { it.rank }
            .take(limit)
            .map { info ->
                val shortLbl = info.shortLabel?.toString().orEmpty().ifBlank { info.longLabel?.toString().orEmpty() }
                val longLbl = info.longLabel?.toString().orEmpty().ifBlank { shortLbl }
                val icon = runCatching { la.getShortcutIconDrawable(info, density) }.getOrNull()
                PhoneShortcutInfo(
                    id = info.id,
                    packageName = packageName,
                    shortLabel = shortLbl,
                    longLabel = longLbl,
                    icon = icon,
                    isVirtual = false,
                )
            }
    }

    private fun virtualShortcutsFor(context: Context, pkg: String): List<PhoneShortcutInfo> {
        val list = when (pkg) {
            VirtualApps.LAUNCHER_PKG, VirtualApps.SETTINGS_PKG -> listOf(
                Triple("v_remote", "TV Remote", "faserf-app://tv_remote") to R.drawable.ic_virtual_remote,
                Triple("v_dns", "Private DNS", "faserf-app://private_dns") to R.drawable.ic_virtual_settings,
                Triple("v_updates", "Fleet Updates", "faserf-app://updates") to R.drawable.ic_virtual_settings,
            )
            VirtualApps.CINEMA_PKG -> listOf(
                Triple("v_music", "Switch to Music", "faserf-app://music") to R.drawable.ic_virtual_music,
                Triple("v_video", "Video Hub", "faserf-app://video") to R.drawable.ic_virtual_video,
            )
            VirtualApps.MUSIC_PKG, VirtualApps.MEDIA_HUB_PKG -> listOf(
                Triple("v_cinema", "Open Cinema", "faserf-app://cinema") to R.drawable.ic_virtual_cinema,
                Triple("v_remote", "TV Remote", "faserf-app://tv_remote") to R.drawable.ic_virtual_remote,
            )
            VirtualApps.HERMES_PKG -> listOf(
                Triple("v_ha", "Smart Home", "faserf-app://settings") to R.drawable.ic_virtual_settings,
                Triple("v_remote", "TV Remote", "faserf-app://tv_remote") to R.drawable.ic_virtual_remote,
            )
            else -> emptyList()
        }
        return list.map { (meta, iconRes) ->
            PhoneShortcutInfo(
                id = meta.first,
                packageName = pkg,
                shortLabel = meta.second,
                longLabel = meta.second,
                icon = ContextCompat.getDrawable(context, iconRes),
                isVirtual = true,
                intentUri = meta.third,
            )
        }
    }

    fun launch(
        context: Context,
        shortcut: PhoneShortcutInfo,
        view: View? = null,
        bounds: Rect? = null,
    ): Boolean {
        if (shortcut.isVirtual || shortcut.intentUri.isNotBlank()) {
            val intent = runCatching {
                if (shortcut.intentUri.startsWith("faserf-app://")) {
                    Intent(Intent.ACTION_VIEW, Uri.parse(shortcut.intentUri))
                        .setPackage(context.packageName)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                } else {
                    val pkg = shortcut.packageName
                    if (pkg.isBlank() || pkg.startsWith("virtual.") || pkg == context.packageName) {
                        return@runCatching null
                    }
                    val parsed = Intent.parseUri(shortcut.intentUri, Intent.URI_INTENT_SCHEME)
                    parsed.selector = null
                    parsed.component?.takeIf { it.packageName != pkg }?.let { parsed.component = null }
                    parsed.setPackage(pkg)
                    parsed.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }.getOrNull() ?: return false
            val opts = PhoneSystemActions.buildClipRevealOptions(view, bounds)
            return runCatching {
                if (opts != null) context.startActivity(intent, opts) else context.startActivity(intent)
                true
            }.onFailure {
                FaserfLogger.w("PhoneShortcuts", "Virtual shortcut failed: ${shortcut.id}", it)
            }.getOrDefault(false)
        }
        val la = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps ?: return false
        val srcRect = bounds?.let {
            AndroidRect(it.left.roundToInt(), it.top.roundToInt(), it.right.roundToInt(), it.bottom.roundToInt())
        }
        val opts = PhoneSystemActions.buildClipRevealOptions(view, bounds)
        return runCatching {
            la.startShortcut(shortcut.packageName, shortcut.id, srcRect, opts, Process.myUserHandle())
            true
        }.onFailure {
            FaserfLogger.w("PhoneShortcuts", "Native shortcut failed: ${shortcut.packageName}/${shortcut.id}", it)
        }.getOrDefault(false)
    }

    fun launchPinned(
        context: Context,
        packageName: String,
        shortcutId: String,
        intentUri: String,
        view: View? = null,
        bounds: Rect? = null,
    ): Boolean = launch(
        context = context,
        shortcut = PhoneShortcutInfo(
            id = shortcutId,
            packageName = packageName,
            shortLabel = "",
            longLabel = "",
            icon = null,
            isVirtual = intentUri.isNotBlank(),
            intentUri = intentUri,
        ),
        view = view,
        bounds = bounds,
    )
}
