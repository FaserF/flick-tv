// SPDX-License-Identifier: MIT
package de.faserf.feature.privatedns

import android.content.Context
import android.content.SharedPreferences
import de.faserf.privatedns.DnsProviderProfile
import de.faserf.privatedns.PrivateDnsApplyResult
import de.faserf.privatedns.PrivateDnsController
import de.faserf.privatedns.PrivateDnsMode
import de.faserf.privatedns.PrivateDnsState

/** Controls what tapping the Private DNS Quick Settings tile or widget does. */
enum class PrivateDnsTileMode {
    OFF_ON,
    OFF_ON_AUTO,
    CYCLE_ALL,
    ;

    companion object {
        fun fromName(raw: String?): PrivateDnsTileMode =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: OFF_ON
    }
}

/** Visual state mapping for Quick Settings tile icons. */
enum class PrivateDnsIconState {
    OFF,
    ON,
    AUTO,
}

/** Persistence abstraction for tile toggle mode and last known valid DoT hostname. */
interface PrivateDnsTilePrefs {
    fun getTileMode(): PrivateDnsTileMode
    fun setTileMode(mode: PrivateDnsTileMode)
    fun getLastHostname(): String
    fun setLastHostname(hostname: String)
}

/** SharedPreferences-backed storage for the Private DNS Quick Settings tile. */
class SharedPrefsPrivateDnsTilePrefs(context: Context) : PrivateDnsTilePrefs {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    override fun getTileMode(): PrivateDnsTileMode =
        PrivateDnsTileMode.fromName(prefs.getString(KEY_TILE_MODE, PrivateDnsTileMode.OFF_ON.name))

    override fun setTileMode(mode: PrivateDnsTileMode) {
        prefs.edit().putString(KEY_TILE_MODE, mode.name).apply()
    }

    override fun getLastHostname(): String = prefs.getString(KEY_LAST_HOSTNAME, "").orEmpty().trim()

    override fun setLastHostname(hostname: String) {
        prefs.edit().putString(KEY_LAST_HOSTNAME, hostname.trim().lowercase()).apply()
    }

    companion object {
        const val PREFS_NAME = "faserf_privatedns_tile_prefs"
        private const val KEY_TILE_MODE = "tile_mode"
        private const val KEY_LAST_HOSTNAME = "last_hostname"
    }
}

/** In-memory prefs implementation for JVM unit tests. */
class InMemoryPrivateDnsTilePrefs(
    private var tileMode: PrivateDnsTileMode = PrivateDnsTileMode.OFF_ON,
    private var lastHostname: String = "",
) : PrivateDnsTilePrefs {
    override fun getTileMode(): PrivateDnsTileMode = tileMode

    override fun setTileMode(mode: PrivateDnsTileMode) {
        tileMode = mode
    }

    override fun getLastHostname(): String = lastHostname

    override fun setLastHostname(hostname: String) {
        lastHostname = hostname.trim().lowercase()
    }
}

/**
 * Coordinates the Private DNS Quick Settings tile and Glance widget toggle flow
 * while remembering the user's configured DoT hostname across Off/On transitions.
 */
class PrivateDnsTileController(
    val controller: PrivateDnsController,
    val tilePrefs: PrivateDnsTilePrefs,
) {
    fun currentState(): PrivateDnsState = controller.currentState()

    fun tileMode(): PrivateDnsTileMode = tilePrefs.getTileMode()

    fun setTileMode(mode: PrivateDnsTileMode) {
        tilePrefs.setTileMode(mode)
    }

    fun rememberCurrentHostname(): String {
        val current = controller.currentState().hostname.trim().lowercase()
        if (DnsProviderProfile.isValidHostname(current)) {
            tilePrefs.setLastHostname(current)
            return current
        }
        return tilePrefs.getLastHostname()
    }

    fun effectiveHostname(): String {
        val current = controller.currentState().hostname.trim().lowercase()
        if (DnsProviderProfile.isValidHostname(current)) return current

        val remembered = tilePrefs.getLastHostname().trim().lowercase()
        if (DnsProviderProfile.isValidHostname(remembered)) return remembered

        val providers = controller.store.loadProviders()
        val firstCycleHost = providers
            .firstOrNull { it.includeInCycle && DnsProviderProfile.isValidHostname(it.hostname) }
            ?.hostname
            ?.trim()
            ?.lowercase()
        if (!firstCycleHost.isNullOrBlank()) return firstCycleHost

        return providers
            .firstOrNull { DnsProviderProfile.isValidHostname(it.hostname) }
            ?.hostname
            ?.trim()
            ?.lowercase()
            .orEmpty()
    }

    fun toggleNext(): PrivateDnsApplyResult {
        rememberCurrentHostname()
        val current = controller.currentState()
        val host = effectiveHostname()
        val result = when (tilePrefs.getTileMode()) {
            PrivateDnsTileMode.OFF_ON -> {
                if (current.mode == PrivateDnsMode.OFF) {
                    if (host.isNotBlank()) {
                        controller.setMode(PrivateDnsMode.HOSTNAME, host)
                    } else {
                        controller.setMode(PrivateDnsMode.OPPORTUNISTIC)
                    }
                } else {
                    controller.setMode(PrivateDnsMode.OFF)
                }
            }

            PrivateDnsTileMode.OFF_ON_AUTO -> when (current.mode) {
                PrivateDnsMode.OFF -> {
                    if (host.isNotBlank()) {
                        controller.setMode(PrivateDnsMode.HOSTNAME, host)
                    } else {
                        controller.setMode(PrivateDnsMode.OPPORTUNISTIC)
                    }
                }

                PrivateDnsMode.HOSTNAME -> controller.setMode(PrivateDnsMode.OPPORTUNISTIC)
                PrivateDnsMode.OPPORTUNISTIC -> controller.setMode(PrivateDnsMode.OFF)
            }

            PrivateDnsTileMode.CYCLE_ALL -> controller.cycleNext()
        }
        if (result is PrivateDnsApplyResult.Success &&
            DnsProviderProfile.isValidHostname(result.state.hostname)
        ) {
            tilePrefs.setLastHostname(result.state.hostname)
        }
        return result
    }

    fun resolveIconState(state: PrivateDnsState): PrivateDnsIconState = when (state.mode) {
        PrivateDnsMode.OFF -> PrivateDnsIconState.OFF
        PrivateDnsMode.OPPORTUNISTIC -> PrivateDnsIconState.AUTO
        PrivateDnsMode.HOSTNAME -> PrivateDnsIconState.ON
    }

    companion object {
        fun create(context: Context): PrivateDnsTileController =
            PrivateDnsTileController(
                controller = PrivateDnsController.create(context),
                tilePrefs = SharedPrefsPrivateDnsTilePrefs(context),
            )
    }
}
