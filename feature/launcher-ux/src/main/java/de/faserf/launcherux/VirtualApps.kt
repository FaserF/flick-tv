// SPDX-License-Identifier: MIT
package de.faserf.launcherux

/**
 * Virtual app tiles surfaced directly in the Smart Home Launcher dock & All Apps.
 */
object VirtualApps {
    const val LAUNCHER_PKG = "virtual.faserf.launcher"
    const val SETTINGS_PKG = "virtual.faserf.settings"
    const val MEDIA_HUB_PKG = "virtual.faserf.mediahub"
    const val CINEMA_PKG = "virtual.faserf.cinema"
    const val MUSIC_PKG = "virtual.faserf.music"
    const val VIDEO_PKG = "virtual.faserf.video"
    const val HERMES_PKG = "virtual.faserf.hermes"
    const val PLAY_STORE_PKG = "virtual.faserf.playstore"
    const val TV_REMOTE_PKG = "virtual.faserf.tvremote"
    const val AUTOMATIONS_PKG = "virtual.faserf.automations"
    const val REAL_PLAY_STORE_PKG = "com.android.vending"

    data class Spec(val packageName: String, val label: String, val deletable: Boolean = false)

    fun buildVisibleSpecs(
        launcherTileHidden: Boolean,
        installedPackages: Set<String>,
        alwaysShowPlayStore: Boolean = false,
        includeTvRemote: Boolean = false,
        mediaHubNativeEnabled: Boolean = true,
        mediaHubIconEnabled: Boolean = true,
        hermesIconEnabled: Boolean = true,
        cinemaIconEnabled: Boolean = true,
        videoIconEnabled: Boolean = true,
        automationsIconEnabled: Boolean = true,
        launcherLabel: String = "Settings",
    ): List<Spec> = buildList {
        if (!launcherTileHidden) {
            add(Spec(LAUNCHER_PKG, launcherLabel, deletable = true))
        }
        if (mediaHubNativeEnabled && cinemaIconEnabled) {
            add(Spec(CINEMA_PKG, "Cinema"))
        }
        if (mediaHubNativeEnabled && mediaHubIconEnabled) {
            add(Spec(MUSIC_PKG, "Music"))
        }
        if (hermesIconEnabled) {
            add(Spec(HERMES_PKG, "Hermes"))
        }
        if (automationsIconEnabled) {
            add(Spec(AUTOMATIONS_PKG, "Automations"))
        }
        if (includeTvRemote) {
            add(Spec(TV_REMOTE_PKG, "Remote Control"))
        }
        if (alwaysShowPlayStore || REAL_PLAY_STORE_PKG !in installedPackages) {
            add(Spec(PLAY_STORE_PKG, "Play Store"))
        }
    }
}
