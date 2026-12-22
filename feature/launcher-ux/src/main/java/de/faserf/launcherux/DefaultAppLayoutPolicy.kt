package de.faserf.launcherux

/**
 * Dynamic 12-slot default home screen layout.
 * Only installed apps (or enabled virtual apps) appear; everything else stays in All Apps by default.
 */
object DefaultAppLayoutPolicy {
    /** Ordered fallback chains for the 12 default home dock slots. */
    val defaultSlots: List<List<String>> = listOf(
        listOf(VirtualApps.LAUNCHER_PKG),
        listOf("org.smarttube.stable", "com.teamsmarttube.videomanager.tv", "com.liskovsoft.smarttubetv.beta", "com.liskovsoft.smarttubetv", "com.google.android.youtube.tv"),
        listOf("com.edde746.plezy", "org.jellyfin.androidtv", "tv.emby.embyatv", "com.plexapp.android", "com.netflix.ninja"),
        listOf("com.spotify.tv.android"),
        listOf("com.disney.disneyplus"),
        listOf("com.amazon.amazonvideo.livingroom", "com.amazon.amazonvideo.livingroom.mod"),
        listOf(VirtualApps.PLAY_STORE_PKG, VirtualApps.REAL_PLAY_STORE_PKG),
        listOf("com.zdf.android.mediathek"),
        listOf("de.swr.avp.ard.tv"),
        listOf("tv.twitch.android.app"),
        listOf("com.soundcloud.android"),
        listOf("com.google.android.youtube.tvmusic"),
        listOf(VirtualApps.MEDIA_HUB_PKG),
    )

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
