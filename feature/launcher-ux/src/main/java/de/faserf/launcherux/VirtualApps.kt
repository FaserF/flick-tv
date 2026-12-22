package de.faserf.launcherux

/**
 * Virtual app tiles surfaced directly in the Smart Home Launcher dock & All Apps.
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
        alwaysShowPlayStore: Boolean = false,
    ): List<Spec> = buildList {
        if (!launcherTileHidden) {
            add(Spec(LAUNCHER_PKG, "Launcher", deletable = true))
        }
        add(Spec(MEDIA_HUB_PKG, "Media Hub"))
        if (alwaysShowPlayStore || REAL_PLAY_STORE_PKG !in installedPackages) {
            add(Spec(PLAY_STORE_PKG, "Play Store"))
        }
    }
}
