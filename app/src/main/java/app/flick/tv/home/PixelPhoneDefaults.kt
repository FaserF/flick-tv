package app.flick.tv.home

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import app.flick.tv.apps.AppEntry
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.launcherux.VirtualApps

/**
 * Pixel Launcher 17 default workspace & hotseat resolver based on `default_workspace_4x5.xml`
 * from official Pixel Launcher 17, extended with Media Hub / Hermes / TV Remote virtual apps.
 */
object PixelPhoneDefaults {
    // Each slot holds ordered package candidates so the dock adapts cleanly across OEMs.
    private val HOTSEAT_SLOTS = listOf(
        listOf("com.google.android.dialer", "com.android.dialer", "com.samsung.android.dialer"),
        listOf("com.google.android.apps.messaging", "com.android.mms", "com.samsung.android.messaging"),
        listOf("com.android.chrome", "com.brave.browser", "org.mozilla.firefox"),
        listOf("com.google.android.GoogleCamera", "com.android.camera", "com.android.camera2"),
        listOf(VirtualApps.CINEMA_PKG, VirtualApps.MUSIC_PKG, "com.android.vending"),
    )

    private val DEFAULT_HOME_CANDIDATES = listOf(
        VirtualApps.VIDEO_PKG,
        VirtualApps.TV_REMOTE_PKG,
        VirtualApps.LAUNCHER_PKG,
        "com.google.android.gm",
        "com.google.android.apps.photos",
        "com.google.android.calendar",
        "com.google.android.apps.maps",
        "com.android.vending",
        "com.whatsapp",
        "org.telegram.messenger",
        "com.google.android.apps.tachyon",
        "com.google.android.apps.docs",
        "com.google.android.deskclock",
        "com.google.android.calculator",
        "com.android.settings",
    )

    fun parseCsv(raw: String): List<String> =
        raw.split(',').map { it.trim() }.filter { it.isNotBlank() }.distinct()

    fun resolveHotseat(apps: List<AppEntry>, cfg: FaserfRuntimeConfig): List<AppEntry> {
        val byPkg = apps.associateBy { it.packageName }
        val custom = parseCsv(cfg.phoneHotseatPackages).mapNotNull { byPkg[it] }
        if (custom.isNotEmpty()) return custom.take(5)
        val picked = mutableListOf<AppEntry>()
        val used = mutableSetOf<String>()
        for (slot in HOTSEAT_SLOTS) {
            val match = slot.firstNotNullOfOrNull { pkg -> byPkg[pkg]?.takeIf { it.packageName !in used } }
            if (match != null) {
                picked.add(match)
                used.add(match.packageName)
            }
        }
        if (picked.size < 5) {
            for (app in apps) {
                if (picked.size >= 5) break
                if (app.packageName !in used && !app.packageName.startsWith("virtual.")) {
                    picked.add(app)
                    used.add(app.packageName)
                }
            }
        }
        return picked
    }

    fun resolveHomeApps(apps: List<AppEntry>, cfg: FaserfRuntimeConfig, hotseat: List<AppEntry>): List<AppEntry> {
        val byPkg = apps.associateBy { it.packageName }
        val hotseatPkgs = hotseat.map { it.packageName }.toSet()
        val custom = parseCsv(cfg.phoneHomePackages).mapNotNull { byPkg[it] }.filter { it.packageName !in hotseatPkgs }
        if (custom.isNotEmpty()) return custom
        val picked = mutableListOf<AppEntry>()
        val used = hotseatPkgs.toMutableSet()
        for (pkg in DEFAULT_HOME_CANDIDATES) {
            val entry = byPkg[pkg] ?: continue
            if (used.add(entry.packageName)) picked.add(entry)
        }
        // Keep a clean curated 1-2 page home grid (no random 50-page dump).
        if (picked.size < 16) {
            for (app in apps) {
                if (picked.size >= 16) break
                if (used.add(app.packageName)) picked.add(app)
            }
        }
        return picked
    }

    fun resolveSuggested(apps: List<AppEntry>, hotseat: List<AppEntry>): List<AppEntry> {
        val realPriority = listOf(
            "com.android.vending",
            "com.android.chrome",
            "com.google.android.gm",
            "com.google.android.youtube",
            "com.whatsapp",
            "com.google.android.apps.photos",
            "com.google.android.apps.maps",
        )
        val virtualFallback = listOf(
            VirtualApps.CINEMA_PKG,
            VirtualApps.MUSIC_PKG,
            VirtualApps.VIDEO_PKG,
            VirtualApps.TV_REMOTE_PKG,
        )
        fun isVirtual(pkg: String): Boolean =
            pkg.startsWith("virtual.") || pkg.startsWith("de.faserf.virtual.")
        val byPkg = apps.associateBy { it.packageName }
        val out = mutableListOf<AppEntry>()
        val used = mutableSetOf<String>()
        for (entry in hotseat) {
            if (out.size >= 4) break
            if (!isVirtual(entry.packageName) && used.add(entry.packageName)) out.add(entry)
        }
        for (pkg in realPriority) {
            if (out.size >= 4) break
            val entry = byPkg[pkg] ?: continue
            if (used.add(pkg)) out.add(entry)
        }
        if (out.size < 4) {
            for (entry in apps) {
                if (out.size >= 4) break
                if (!entry.isPrivateSpace && !isVirtual(entry.packageName) && used.add(entry.packageName)) {
                    out.add(entry)
                }
            }
        }
        if (out.size < 4) {
            for (pkg in virtualFallback) {
                if (out.size >= 4) break
                val entry = byPkg[pkg] ?: continue
                if (used.add(pkg)) out.add(entry)
            }
        }
        return out.take(4)
    }

    fun openAppInfo(context: Context, packageName: String) {
        if (packageName.startsWith("virtual.")) return
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun uninstallApp(context: Context, packageName: String) {
        if (packageName.startsWith("virtual.")) return
        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }
}
