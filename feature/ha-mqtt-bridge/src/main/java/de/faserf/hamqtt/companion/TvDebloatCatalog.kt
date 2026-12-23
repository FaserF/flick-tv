package de.faserf.hamqtt.companion

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class DebloatEntry(
    val packageName: String,
    val label: String,
    val vendor: String,
    val reason: String,
)

/**
 * Curated, safe debloat catalog for Android TV, Google TV, TCL, Fire TV, and Shield
 * with persistent undo history. Core system, launcher, and input packages are strictly protected.
 */
object TvDebloatCatalog {
    private const val PREFS_NAME = "faserf_debloat_undo"
    private const val KEY_DISABLED = "disabled_packages"

    val protectedPackages: Set<String> = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.tv.settings",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.providers.settings",
        "com.android.providers.media",
        "com.android.providers.tv",
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.android.vending",
        "com.android.inputmethod.latin",
        "de.fabiseitz.launcher",
    )

    val entries: List<DebloatEntry> = listOf(
        DebloatEntry("com.tcl.bi", "TCL Analytics / BI", "TCL", "Telemetry and analytics collector"),
        DebloatEntry("com.tcl.messagebox", "TCL Message Box", "TCL", "Promotional TV notification popups"),
        DebloatEntry("com.tcl.usercenter", "TCL User Center", "TCL", "Account prompts and promotional hub"),
        DebloatEntry("com.tcl.partnercustomizer", "TCL Partner Customizer", "TCL", "Preloaded partner promo rows"),
        DebloatEntry("com.tcl.appmarket2", "TCL App Market", "TCL", "Redundant store alongside Play Store"),
        DebloatEntry("com.tcl.tvweishi", "TCL Safety Guard", "TCL", "Background cleaner / ad service"),
        DebloatEntry("com.tcl.versionUpdateApp", "TCL Promo Updater", "TCL", "Optional vendor promo updater"),
        DebloatEntry("com.tcl.cyberui", "TCL CyberUI Promo", "TCL", "Vendor overlay ads"),
        DebloatEntry("com.google.android.videos", "Google TV / Play Movies", "Google", "Unused movie storefront"),
        DebloatEntry("com.google.android.play.games", "Play Games", "Google", "Unused gaming overlay"),
        DebloatEntry("com.google.android.music", "Play Music (Legacy)", "Google", "Discontinued music service"),
        DebloatEntry("com.google.android.feedback", "Google Feedback", "Google", "Bug report telemetry sender"),
        DebloatEntry("com.google.android.tvtutorials", "Android TV Tutorials", "Google", "First-boot onboarding demos"),
        DebloatEntry("com.amazon.avod", "Prime Video Stub", "Amazon", "Preloaded video stub (if unused)"),
        DebloatEntry("com.amazon.tv.launcher", "Fire TV Default Launcher", "Amazon", "Only disable if using custom home"),
        DebloatEntry("com.nvidia.tegrazone3", "NVIDIA Games", "NVIDIA", "Unused Shield storefront"),
    )

    fun isSafeToDisable(packageName: String): Boolean {
        val clean = packageName.trim().lowercase()
        if (clean.isBlank() || clean in protectedPackages) return false
        return entries.any { it.packageName.equals(clean, ignoreCase = true) }
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getDisabledHistory(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_DISABLED, emptySet())?.toSet().orEmpty()

    fun recordDisabled(context: Context, packageName: String) {
        val next = getDisabledHistory(context) + packageName
        prefs(context).edit().putStringSet(KEY_DISABLED, next).apply()
    }

    fun recordRestored(context: Context, packageName: String) {
        val next = getDisabledHistory(context) - packageName
        prefs(context).edit().putStringSet(KEY_DISABLED, next).apply()
    }

    fun toJson(installedPackages: Set<String>, disabledHistory: Set<String>): JSONObject {
        val candidates = JSONArray()
        entries.filter { it.packageName in installedPackages || it.packageName in disabledHistory }.forEach { e ->
            candidates.put(
                JSONObject()
                    .put("package", e.packageName)
                    .put("label", e.label)
                    .put("vendor", e.vendor)
                    .put("reason", e.reason)
                    .put("disabled", e.packageName in disabledHistory),
            )
        }
        val historyArr = JSONArray().apply { disabledHistory.sorted().forEach(::put) }
        return JSONObject().put("items", candidates).put("disabled_history", historyArr)
    }
}
