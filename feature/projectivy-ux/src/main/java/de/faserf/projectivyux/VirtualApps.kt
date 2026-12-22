package de.faserf.projectivyux

/**
 * Three Virtual App experiences injected into Flick TV's home grid without modifying upstream app logic:
 * 1) `virtual.faserf.launcher` — deletable tile opening 3-way prompt (Android System Settings DEFAULT focus, Hermes Agent, Launcher Settings)
 * 2) `virtual.faserf.mediahub` — auto-discovered hybrid Revera / Media Hub virtual app
 * 3) `virtual.faserf.playstore` — auto-shown if `com.android.vending` is not already a visible standard tile
 */
object VirtualApps {
    const val LAUNCHER_PKG = "virtual.faserf.launcher"
    const val MEDIA_HUB_PKG = "virtual.faserf.mediahub"
    const val PLAY_STORE_PKG = "virtual.faserf.playstore"
    const val REAL_PLAY_STORE_PKG = "com.android.vending"

    data class Spec(val packageName: String, val label: String, val deletable: Boolean = false)

    fun buildVisibleSpecs(
        launcherTileHidden: Boolean,
        installedPackages: Set<String>,
    ): List<Spec> = buildList {
        if (!launcherTileHidden) {
            add(Spec(LAUNCHER_PKG, "Launcher", deletable = true))
        }
        add(Spec(MEDIA_HUB_PKG, "Media Hub"))
        if (REAL_PLAY_STORE_PKG !in installedPackages) {
            add(Spec(PLAY_STORE_PKG, "Google Play Store"))
        }
    }
}
