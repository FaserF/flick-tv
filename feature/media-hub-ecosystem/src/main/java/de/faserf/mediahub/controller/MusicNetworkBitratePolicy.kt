package de.faserf.mediahub.controller

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import de.faserf.cinemaproto.api.MusicBitratePreset
import de.faserf.cinemaproto.settings.CinemaSettings
import de.faserf.common.FaserfLogger

/**
 * Resolves effective Music streaming bitrate from [CinemaSettings] (`musicBitratePreset` on
 * Wi-Fi/unmetered vs `musicCellularBitratePreset` on metered/cellular networks).
 * Reads `cinema_settings_store` directly to avoid a circular dependency on `:feature:cinema`.
 */
object MusicNetworkBitratePolicy {
    private const val TAG = "MusicBitratePolicy"
    internal const val CINEMA_PREFS_NAME = "cinema_settings_store"
    internal const val KEY_SETTINGS_JSON = "settings_json"

    fun loadCinemaSettings(context: Context): CinemaSettings {
        val prefs = context.applicationContext.getSharedPreferences(CINEMA_PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SETTINGS_JSON, null) ?: return CinemaSettings()
        return runCatching { CinemaSettings.importJson(raw).normalized() }
            .onFailure { FaserfLogger.w(TAG, "Failed reading CinemaSettings for music bitrate", it) }
            .getOrDefault(CinemaSettings())
    }

    fun isMeteredOrCellular(context: Context): Boolean {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val active = cm.activeNetwork ?: return cm.isActiveNetworkMetered
        val caps = cm.getNetworkCapabilities(active) ?: return cm.isActiveNetworkMetered
        val hasUnmeteredLan = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        val isCellularOnly = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) && !hasUnmeteredLan
        return isCellularOnly || cm.isActiveNetworkMetered
    }

    /**
     * Pure JVM selector choosing the effective [MusicBitratePreset] based on network metered state.
     */
    fun selectPreset(
        wifiPreset: MusicBitratePreset,
        cellularPreset: MusicBitratePreset,
        isMeteredOrCellular: Boolean,
        sessionOverride: MusicBitratePreset? = null,
    ): MusicBitratePreset {
        if (sessionOverride != null) return sessionOverride
        return if (isMeteredOrCellular) cellularPreset else wifiPreset
    }

    fun resolveEffectivePreset(
        context: Context,
        sessionOverride: MusicBitratePreset? = null,
    ): MusicBitratePreset {
        val settings = loadCinemaSettings(context)
        return selectPreset(
            wifiPreset = settings.musicBitratePreset,
            cellularPreset = settings.musicCellularBitratePreset,
            isMeteredOrCellular = isMeteredOrCellular(context),
            sessionOverride = sessionOverride,
        )
    }
}
