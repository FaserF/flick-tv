// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import app.flick.tv.apps.AppEntry

/**
 * Cleanly disambiguates original YouTube and YouTube Music when a ReVanced/Morphe/RVX
 * fork is installed alongside them, so the App Drawer never shows two indistinguishable icons.
 */
object DuplicateMediaAppLabeler {
    const val ORIGINAL_YT_PKG = "com.google.android.youtube"
    const val ORIGINAL_YTM_PKG = "com.google.android.apps.youtube.music"
    private const val ORIG_SUFFIX = " (Orig)"
    private val PATCHED_MARKERS = listOf("revanced", "morphe", "rvx", "vanced", "extended")

    fun disambiguateOriginalMediaApps(apps: List<AppEntry>): List<AppEntry> {
        if (apps.size < 2) return apps
        val hasOrigYt = apps.any { it.packageName == ORIGINAL_YT_PKG }
        val hasPatchedYt = hasOrigYt && apps.any { isPatchedYouTube(it) }
        val hasOrigYtm = apps.any { it.packageName == ORIGINAL_YTM_PKG }
        val hasPatchedYtm = hasOrigYtm && apps.any { isPatchedYouTubeMusic(it) }
        if (!hasPatchedYt && !hasPatchedYtm) return apps

        return apps.map { entry ->
            when {
                hasPatchedYt && entry.packageName == ORIGINAL_YT_PKG && !entry.name.endsWith(ORIG_SUFFIX) ->
                    entry.copy(name = "${entry.name}$ORIG_SUFFIX")
                hasPatchedYtm && entry.packageName == ORIGINAL_YTM_PKG && !entry.name.endsWith(ORIG_SUFFIX) ->
                    entry.copy(name = "${entry.name}$ORIG_SUFFIX")
                else -> entry
            }
        }
    }

    fun isOriginalDisambiguatedLabel(name: String): Boolean = name.endsWith(ORIG_SUFFIX)

    private fun isPatchedYouTube(entry: AppEntry): Boolean {
        if (entry.packageName == ORIGINAL_YT_PKG) return false
        val pkg = entry.packageName.lowercase()
        val lbl = entry.name.trim().lowercase()
        val isMusic = pkg.contains("music") || lbl.contains("music")
        if (isMusic) return false
        val looksLikeYt = pkg.contains("youtube") || lbl == "youtube" || lbl.startsWith("youtube ")
        return looksLikeYt && (PATCHED_MARKERS.any { it in pkg || it in lbl } || lbl == "youtube")
    }

    private fun isPatchedYouTubeMusic(entry: AppEntry): Boolean {
        if (entry.packageName == ORIGINAL_YTM_PKG) return false
        val pkg = entry.packageName.lowercase()
        val lbl = entry.name.trim().lowercase()
        val looksLikeYtm = pkg.contains("youtube.music") || pkg.contains("ytmusic") ||
            lbl == "yt music" || lbl == "youtube music" || lbl.contains("yt music") || lbl.contains("youtube music")
        return looksLikeYtm && (PATCHED_MARKERS.any { it in pkg || it in lbl } || lbl == "yt music" || lbl == "youtube music")
    }
}
