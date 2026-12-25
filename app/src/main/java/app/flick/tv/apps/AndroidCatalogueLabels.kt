// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.apps

/** Package label humanizer and known system home-launcher exclusions for [AndroidCatalogue]. */
internal object AndroidCatalogueLabels {
    val KNOWN_HOME_LAUNCHERS = setOf(
        "com.google.android.apps.nexuslauncher",
        "com.android.launcher3",
        "com.android.launcher",
        "com.google.android.tvlauncher",
    )

    fun humanizePackageLabel(pkg: String): String = when (pkg.lowercase()) {
        "tv.emby.embyatv" -> "Emby"
        "org.jellyfin.androidtv" -> "Jellyfin"
        "org.smarttube.stable", "com.teamsmarttube.videomanager.tv" -> "SmartTube"
        "com.netflix.ninja", "com.netflix.ninja.clone" -> "Netflix"
        "com.disney.disneyplus" -> "Disney+"
        "com.amazon.amazonvideo.livingroom", "com.amazon.amazonvideo.livingroom.mod" -> "Prime Video"
        "com.spotify.tv.android" -> "Spotify"
        "com.zdf.android.mediathek" -> "ZDF"
        "de.swr.avp.ard.tv" -> "ARD"
        "tv.twitch.android.app" -> "Twitch"
        "com.soundcloud.android" -> "SoundCloud"
        "com.google.android.youtube.tv" -> "YouTube"
        "com.google.android.youtube.tvmusic" -> "YouTube Music"
        else -> pkg.substringAfterLast('.')
            .replace(Regex("(?i)(androidtv|atv|livingroom|tv)$"), "")
            .replace('_', ' ')
            .trim()
            .replaceFirstChar { it.uppercase() }
            .ifBlank { pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() } }
    }
}
