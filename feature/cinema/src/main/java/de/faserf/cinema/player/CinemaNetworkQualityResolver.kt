package de.faserf.cinema.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import de.faserf.cinemaproto.api.PlaybackResolution
import de.faserf.cinemaproto.api.StreamQualityPreset
import de.faserf.cinemaproto.settings.CinemaSettings
import java.net.URI

/**
 * Resolves effective video streaming quality & Direct Play preference from [CinemaSettings]
 * using active network metered/cellular vs LAN/remote server detection.
 */
object CinemaNetworkQualityResolver {
    fun isMeteredOrCellular(context: Context): Boolean {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val active = cm.activeNetwork ?: return cm.isActiveNetworkMetered
        val caps = cm.getNetworkCapabilities(active) ?: return cm.isActiveNetworkMetered
        val hasLanTransport = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        val isCellularOnly = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) && !hasLanTransport
        return isCellularOnly || cm.isActiveNetworkMetered
    }

    /**
     * Returns `true` when [serverBaseUrl] points to a local/private/Tailscale LAN host.
     */
    fun isLanServerUrl(serverBaseUrl: String): Boolean {
        val host = runCatching { URI(serverBaseUrl.trim()).host }.getOrNull()?.lowercase()?.trim().orEmpty()
        if (host.isEmpty()) return false
        if (host == "localhost" || host == "::1" || host.endsWith(".local") ||
            host.endsWith(".lan") || host.endsWith(".home.arpa") || !host.contains('.')
        ) {
            return true
        }
        val parts = host.split('.')
        if (parts.size == 4 && parts.all { it.toIntOrNull() != null }) {
            val a = parts[0].toInt()
            val b = parts[1].toInt()
            return a == 10 ||
                a == 127 ||
                (a == 192 && b == 168) ||
                (a == 172 && b in 16..31) ||
                (a == 100 && b in 64..127)
        }
        return false
    }

    /**
     * Chooses the effective [StreamQualityPreset] from [CinemaSettings]:
     * - Metered/cellular -> [CinemaSettings.cellularQualityPreset]
     * - Unmetered remote server -> [CinemaSettings.remoteQualityPreset]
     * - Unmetered LAN server -> [CinemaSettings.defaultQualityPreset]
     */
    fun resolveStreamQuality(
        settings: CinemaSettings,
        isMeteredOrCellular: Boolean,
        isRemoteNetwork: Boolean,
    ): StreamQualityPreset = when {
        isMeteredOrCellular -> settings.cellularQualityPreset
        isRemoteNetwork -> settings.remoteQualityPreset
        else -> settings.defaultQualityPreset
    }

    /**
     * Returns `true` when [CinemaSettings.preferDirectPlay] is disabled and the server returned
     * a Direct Play resolution that should be forced through HLS transcoding instead.
     */
    fun shouldForceHlsTranscode(
        settings: CinemaSettings,
        resolution: PlaybackResolution,
    ): Boolean = !settings.preferDirectPlay && resolution.isDirectPlay
}
