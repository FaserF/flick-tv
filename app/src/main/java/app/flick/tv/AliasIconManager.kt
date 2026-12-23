// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.virtualapps.VirtualAppManifest
import de.faserf.virtualapps.VirtualAppRegistry
import de.faserf.virtualapps.VirtualAppShortcutBridge

/**
 * Toggles all Core-6 launcher icon aliases (`DONT_KILL_APP`) and publishes dynamic
 * Android shortcuts via [VirtualAppShortcutBridge].
 */
object AliasIconManager {
    const val ALIAS_SETTINGS = "app.flick.tv.LauncherSettingsAlias"
    const val ALIAS_TV_REMOTE = "app.flick.tv.RemoteControlLauncherAlias"
    const val ALIAS_CINEMA = "app.flick.tv.CinemaLauncherAlias"
    const val ALIAS_MUSIC = "app.flick.tv.MusicLauncherAlias"
    const val ALIAS_VIDEO = "app.flick.tv.VideoLauncherAlias"
    const val ALIAS_HERMES = "app.flick.tv.HermesLauncherAlias"
    const val EXTRA_START_SURFACE = "faserf.start_surface"

    private val aliasMap: Map<String, String> = mapOf(
        VirtualAppRegistry.CORE_SETTINGS to ALIAS_SETTINGS,
        VirtualAppRegistry.CORE_TV_REMOTE to ALIAS_TV_REMOTE,
        VirtualAppRegistry.CORE_CINEMA to ALIAS_CINEMA,
        VirtualAppRegistry.CORE_MUSIC to ALIAS_MUSIC,
        VirtualAppRegistry.CORE_VIDEO to ALIAS_VIDEO,
        VirtualAppRegistry.CORE_HERMES to ALIAS_HERMES,
    )

    fun aliasClassFor(appId: String): String? = aliasMap[appId.trim().lowercase()]

    fun iconResFor(appId: String): Int = when (appId.trim().lowercase()) {
        VirtualAppRegistry.CORE_SETTINGS -> R.drawable.ic_virtual_settings
        VirtualAppRegistry.CORE_TV_REMOTE -> R.drawable.ic_virtual_remote
        VirtualAppRegistry.CORE_CINEMA -> R.drawable.ic_virtual_cinema
        VirtualAppRegistry.CORE_MUSIC -> R.drawable.ic_virtual_music
        VirtualAppRegistry.CORE_VIDEO -> R.drawable.ic_virtual_video
        VirtualAppRegistry.CORE_HERMES -> R.drawable.ic_virtual_hermes
        else -> R.drawable.ic_virtual_hermes
    }

    fun bannerResFor(appId: String): Int = when (appId.trim().lowercase()) {
        VirtualAppRegistry.CORE_SETTINGS -> R.drawable.banner_virtual_settings
        VirtualAppRegistry.CORE_TV_REMOTE -> R.drawable.banner_virtual_remote
        VirtualAppRegistry.CORE_CINEMA -> R.drawable.banner_virtual_cinema
        VirtualAppRegistry.CORE_MUSIC -> R.drawable.banner_virtual_music
        VirtualAppRegistry.CORE_VIDEO -> R.drawable.banner_virtual_video
        VirtualAppRegistry.CORE_HERMES -> R.drawable.banner_virtual_hermes
        else -> R.drawable.banner_virtual_hermes
    }

    fun shortcutBridge(context: Context): VirtualAppShortcutBridge = VirtualAppShortcutBridge(
        context = context,
        hostPackage = context.packageName,
        hostActivityClass = MainActivity::class.java.name,
        defaultIconRes = R.drawable.ic_virtual_hermes,
    )

    fun manifestWithResources(app: VirtualAppManifest): VirtualAppManifest = app.copy(
        iconRes = iconResFor(app.id),
        bannerRes = bannerResFor(app.id),
        aliasClassName = aliasClassFor(app.id) ?: app.aliasClassName,
    )

    private const val PREFS_NAME = "faserf_alias_prefs"
    private const val KEY_TV_REMOTE_ENABLED = "tv_remote_alias_enabled"

    fun sync(context: Context, config: FaserfRuntimeConfig) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val tvRemoteDefault = !BuildConfig.TV_ONLY && !de.faserf.common.DeviceModeHelper.isTvHardware(context)
        val tvRemoteEnabled = prefs.getBoolean(KEY_TV_REMOTE_ENABLED, tvRemoteDefault)
        setEnabled(context, ALIAS_SETTINGS, !config.launcherTileHidden)
        setEnabled(context, ALIAS_TV_REMOTE, tvRemoteEnabled)
        setEnabled(context, ALIAS_CINEMA, config.cinemaIconEnabled)
        setEnabled(context, ALIAS_MUSIC, config.mediaHubIconEnabled)
        setEnabled(context, ALIAS_VIDEO, config.videoIconEnabled)
        setEnabled(context, ALIAS_HERMES, config.hermesIconEnabled)
        val coreManifests = VirtualAppRegistry.coreApps.map(::manifestWithResources)
        shortcutBridge(context).publishDynamicShortcuts(coreManifests)
    }

    fun isAliasEnabled(context: Context, appId: String, defaultValue: Boolean = true): Boolean {
        val className = aliasClassFor(appId) ?: return false
        return runCatching {
            when (context.packageManager.getComponentEnabledSetting(ComponentName(context.packageName, className))) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> false
                else -> defaultValue
            }
        }.onFailure {
            FaserfLogger.w("AliasIconManager", "Unable to read alias state for $className", it)
        }.getOrDefault(defaultValue)
    }

    fun setAliasEnabled(context: Context, appId: String, enabled: Boolean): Boolean {
        val className = aliasClassFor(appId) ?: return false
        if (appId.trim().lowercase() == VirtualAppRegistry.CORE_TV_REMOTE) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_TV_REMOTE_ENABLED, enabled)
                .apply()
        }
        return setEnabled(context, className, enabled)
    }

    private fun setEnabled(context: Context, className: String, enabled: Boolean): Boolean {
        val pm = context.packageManager
        val component = ComponentName(context.packageName, className)
        val desired = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        return runCatching {
            if (pm.getComponentEnabledSetting(component) != desired) {
                pm.setComponentEnabledSetting(component, desired, PackageManager.DONT_KILL_APP)
            }
            true
        }.onFailure {
            FaserfLogger.w("AliasIconManager", "Failed updating alias $className to $enabled", it)
        }.getOrDefault(false)
    }
}
