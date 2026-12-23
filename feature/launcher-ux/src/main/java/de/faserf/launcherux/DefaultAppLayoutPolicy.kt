package de.faserf.launcherux

/**
 * Dynamic default home screen layout and managed-icon suppression policy.
 * Only installed apps (or enabled virtual apps) appear; raw third-party YouTube,
 * Spotify, and YouTube Music icons stay hidden when native Video/Music hubs are active.
 */
object DefaultAppLayoutPolicy {
    /** Ordered fallback chains for the default home dock slots. */
    val defaultSlots: List<List<String>> = listOf(
        listOf(VirtualApps.LAUNCHER_PKG),
        listOf(VirtualApps.CINEMA_PKG, "org.jellyfin.androidtv", "tv.emby.embyatv", "com.netflix.ninja"),
        listOf(VirtualApps.MUSIC_PKG, VirtualApps.MEDIA_HUB_PKG),
        listOf(VirtualApps.VIDEO_PKG),
        listOf("com.disney.disneyplus"),
        listOf("com.amazon.amazonvideo.livingroom", "com.amazon.amazonvideo.livingroom.mod"),
        listOf(VirtualApps.PLAY_STORE_PKG, VirtualApps.REAL_PLAY_STORE_PKG),
        listOf("com.zdf.android.mediathek"),
        listOf("de.swr.avp.ard.tv"),
        listOf("tv.twitch.android.app"),
        listOf("com.soundcloud.android"),
        listOf(VirtualApps.HERMES_PKG),
    )

    val managedVideoPackages: Set<String> = setOf(
        // Tier 1: SmartTube
        "org.smarttube.stable",
        "org.smarttube.beta",
        "com.teamsmarttube.videomanager.tv",
        "com.liskovsoft.smarttubetv.beta",
        "com.liskovsoft.smarttubetv",
        // Tier 2: Morphe YouTube
        "app.morphe.android.youtube",
        "morphe.android.youtube",
        "app.morphe.youtube",
        // Tier 3: ReVanced YouTube
        "app.revanced.android.youtube",
        "app.rvx.android.youtube",
        "com.rvx.android.youtube",
        "app.revanced.youtube",
        "com.vanced.android.youtube",
        // Tier 4: Official YouTube
        "com.google.android.youtube.tv",
        "com.google.android.youtube",
        "com.google.android.youtube.tvkids",
    )

    val managedMusicPackages: Set<String> = setOf(
        "com.spotify.tv.android",
        "com.spotify.music",
        "com.google.android.youtube.tvmusic",
        "com.google.android.apps.youtube.music",
        "app.morphe.android.apps.youtube.music",
        "app.revanced.android.apps.youtube.music",
    )

    /** Returns true if [packageName] should be hidden from the default app grid. */
    fun shouldHideManagedIcon(
        packageName: String,
        nativeVideoActive: Boolean = true,
        nativeMusicActive: Boolean = true,
    ): Boolean {
        val pkg = packageName.trim().lowercase()
        if (nativeVideoActive && (pkg in managedVideoPackages || (pkg.contains("morphe") && pkg.contains("youtube")) || (pkg.contains("revanced") && pkg.contains("youtube")))) {
            return true
        }
        if (nativeMusicActive && (pkg in managedMusicPackages || (pkg.contains("music") && (pkg.contains("morphe") || pkg.contains("revanced"))))) {
            return true
        }
        return false
    }

    fun resolve(availablePackages: Collection<String>): List<String> {
        val present = availablePackages.toSet()
        return buildList {
            for (candidates in defaultSlots) {
                val match = candidates.firstOrNull { it in present }
                if (match != null && match !in this) add(match)
            }
        }
    }
}
