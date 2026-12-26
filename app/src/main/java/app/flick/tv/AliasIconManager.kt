// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import de.faserf.common.DeviceModeHelper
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
    const val ALIAS_BOOTSTRAP = "app.flick.tv.BootstrapLauncherAlias"
    const val ALIAS_SETTINGS = "app.flick.tv.LauncherSettingsAlias"
    const val ALIAS_TV_REMOTE = "app.flick.tv.RemoteControlLauncherAlias"
    const val ALIAS_MEDIA = "app.flick.tv.MediaLauncherAlias"
    const val ALIAS_CINEMA = "app.flick.tv.CinemaLauncherAlias"
    const val ALIAS_MUSIC = "app.flick.tv.MusicLauncherAlias"
    const val ALIAS_SHORTS = "app.flick.tv.ShortsLauncherAlias"
    const val ALIAS_VIRTUAL_ANDROID = "app.flick.tv.VirtualAndroidLauncherAlias"
    const val ALIAS_VIDEO = "app.flick.tv.VideoLauncherAlias"
    const val ALIAS_HERMES = "app.flick.tv.HermesLauncherAlias"
    const val ALIAS_AGENTS = "app.flick.tv.AgentsLauncherAlias"
    const val ALIAS_INTEGRATIONS = "app.flick.tv.IntegrationsLauncherAlias"
    const val ALIAS_UPDATES = "app.flick.tv.UpdatesLauncherAlias"
    const val ALIAS_STORE = "app.flick.tv.StoreLauncherAlias"
    const val ALIAS_STREAMING = "app.flick.tv.StreamingLauncherAlias"
    const val ALIAS_MESSAGING = "app.flick.tv.MessagingLauncherAlias"
    const val ALIAS_GOOGLE_HOME = "app.flick.tv.GoogleHomeLauncherAlias"
    const val ALIAS_NEXSCORE = "de.faserf.virtualapps.alias.NexScoreAlias"
    const val EXTRA_START_SURFACE = "faserf.start_surface"

    private val aliasMap: Map<String, String> = mapOf(
        VirtualAppRegistry.CORE_SETTINGS to ALIAS_SETTINGS,
        VirtualAppRegistry.CORE_TV_REMOTE to ALIAS_TV_REMOTE,
        VirtualAppRegistry.CORE_MEDIA to ALIAS_MEDIA,
        VirtualAppRegistry.CORE_CINEMA to ALIAS_CINEMA,
        VirtualAppRegistry.CORE_MUSIC to ALIAS_MUSIC,
        VirtualAppRegistry.CORE_SHORTS to ALIAS_SHORTS,
        VirtualAppRegistry.CORE_VIRTUAL_ANDROID to ALIAS_VIRTUAL_ANDROID,
        VirtualAppRegistry.CORE_VIDEO to ALIAS_VIDEO,
        VirtualAppRegistry.CORE_HERMES to ALIAS_HERMES,
        VirtualAppRegistry.CORE_AGENTS to ALIAS_AGENTS,
        VirtualAppRegistry.CORE_INTEGRATIONS to ALIAS_INTEGRATIONS,
        VirtualAppRegistry.CORE_UPDATES to ALIAS_UPDATES,
        VirtualAppRegistry.CORE_STORE to ALIAS_STORE,
        VirtualAppRegistry.CORE_STREAMING_HUB to ALIAS_STREAMING,
        VirtualAppRegistry.CORE_MESSAGING_HUB to ALIAS_MESSAGING,
        VirtualAppRegistry.CORE_GOOGLE_HOME to ALIAS_GOOGLE_HOME,
        "nexscore" to ALIAS_NEXSCORE,
    )

    fun aliasClassFor(appId: String): String? = aliasMap[appId.trim().lowercase()]

    fun iconResFor(appId: String): Int = when (appId.trim().lowercase()) {
        VirtualAppRegistry.CORE_SETTINGS, "central_settings", "launcher_settings" -> R.drawable.ic_virtual_settings
        VirtualAppRegistry.CORE_TV_REMOTE, "remote", "pc-remote", "pc_remote" -> R.drawable.ic_virtual_remote
        VirtualAppRegistry.CORE_MEDIA, "media_hub", "mediahub" -> R.drawable.ic_virtual_mediahub
        VirtualAppRegistry.CORE_CINEMA, "streaming_hub", "streaming" -> R.drawable.ic_virtual_cinema
        VirtualAppRegistry.CORE_MUSIC -> R.drawable.ic_virtual_music
        VirtualAppRegistry.CORE_SHORTS, "shorts_hub", "reels" -> R.drawable.ic_virtual_shorts
        VirtualAppRegistry.CORE_VIRTUAL_ANDROID, "virtual-android", "cloud_android" -> R.drawable.ic_virtual_android
        VirtualAppRegistry.CORE_VIDEO -> R.drawable.ic_virtual_video
        VirtualAppRegistry.CORE_HERMES -> R.drawable.ic_virtual_hermes
        VirtualAppRegistry.CORE_AGENTS, "agy", "antigravity", "coding_fleet" -> R.drawable.ic_virtual_agents
        VirtualAppRegistry.CORE_INTEGRATIONS, "plugins" -> R.drawable.ic_virtual_integrations
        "nexscore" -> R.drawable.ic_virtual_nexscore
        VirtualAppRegistry.CORE_UPDATES, "fleet_updates" -> R.drawable.ic_virtual_updates
        VirtualAppRegistry.CORE_STORE, "plugin_store" -> R.drawable.ic_virtual_store
        VirtualAppRegistry.CORE_MESSAGING_HUB, "messaging", "messages" -> R.drawable.ic_virtual_messaging
        VirtualAppRegistry.CORE_GOOGLE_HOME, "googlehome" -> R.drawable.ic_virtual_google_home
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
        hostActivityClass = VirtualAppHostActivity::class.java.name,
        defaultIconRes = R.drawable.ic_virtual_hermes,
    )

    fun manifestWithResources(app: VirtualAppManifest): VirtualAppManifest = app.copy(
        iconRes = iconResFor(app.id),
        bannerRes = bannerResFor(app.id),
        aliasClassName = aliasClassFor(app.id) ?: app.aliasClassName,
    )

    private const val PREFS_NAME = "faserf_alias_prefs"
    private const val KEY_TV_REMOTE_ENABLED = "tv_remote_alias_enabled"
    private const val KEY_ALIAS_EXPLICIT_PREFIX = "alias_explicit_"
    private const val KEY_TV_SYNC_FINGERPRINT = "tv_alias_sync_fingerprint"

    data class AliasDesiredStates(
        val bootstrap: Boolean,
        val settings: Boolean,
        val tvRemote: Boolean,
        val cinema: Boolean,
        val music: Boolean,
        val shorts: Boolean = false,
        val virtualAndroid: Boolean = false,
        val video: Boolean,
        val hermes: Boolean,
    )

    /** Pure policy resolver (unit-tested): hides launcher & module aliases on active phone Home. */
    fun resolveAliasStates(
        isTv: Boolean,
        isDefaultHome: Boolean,
        config: FaserfRuntimeConfig,
        explicitOverrides: Map<String, Boolean>,
    ): AliasDesiredStates {
        if (isTv) {
            return AliasDesiredStates(
                bootstrap = false,
                settings = !config.launcherTileHidden,
                tvRemote = explicitOverrides[VirtualAppRegistry.CORE_TV_REMOTE] ?: false,
                cinema = config.cinemaIconEnabled,
                music = config.mediaHubIconEnabled,
                shorts = false,
                virtualAndroid = false,
                video = false,
                hermes = config.hermesIconEnabled,
            )
        }
        fun moduleOn(appId: String, configEnabled: Boolean): Boolean =
            if (isDefaultHome) explicitOverrides[appId] == true else configEnabled
        return AliasDesiredStates(
            bootstrap = !isDefaultHome,
            settings = moduleOn(VirtualAppRegistry.CORE_SETTINGS, !config.launcherTileHidden),
            tvRemote = explicitOverrides[VirtualAppRegistry.CORE_TV_REMOTE] == true,
            cinema = moduleOn(VirtualAppRegistry.CORE_CINEMA, config.cinemaIconEnabled),
            music = moduleOn(VirtualAppRegistry.CORE_MUSIC, config.mediaHubIconEnabled),
            shorts = moduleOn(VirtualAppRegistry.CORE_SHORTS, config.shortsIconEnabled),
            virtualAndroid = config.virtualAndroidEnabled && (explicitOverrides[VirtualAppRegistry.CORE_VIRTUAL_ANDROID] != false),
            video = false,
            hermes = moduleOn(VirtualAppRegistry.CORE_HERMES, config.hermesIconEnabled),
        )
    }

    fun isDefaultHomeLauncher(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val held = runCatching {
                context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_HOME) == true
            }.getOrDefault(false)
            if (held) return true
        }
        return runCatching {
            context.packageManager.resolveActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                PackageManager.MATCH_DEFAULT_ONLY,
            )?.activityInfo?.packageName == context.packageName
        }.getOrDefault(false)
    }

    fun sync(context: Context, config: FaserfRuntimeConfig) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val isTv = BuildConfig.TV_ONLY || DeviceModeHelper.isTvHardware(context)
        val isDefaultHome = isDefaultHomeLauncher(context)
        val overrides = buildMap {
            if (prefs.contains(KEY_TV_REMOTE_ENABLED)) {
                put(VirtualAppRegistry.CORE_TV_REMOTE, prefs.getBoolean(KEY_TV_REMOTE_ENABLED, false))
            }
            aliasMap.keys.forEach { id ->
                val k = "$KEY_ALIAS_EXPLICIT_PREFIX$id"
                if (prefs.contains(k)) put(id, prefs.getBoolean(k, false))
            }
        }
        val desired = resolveAliasStates(isTv, isDefaultHome, config, overrides)
        if (isTv) {
            // Avoid redundant setComponentEnabledSetting() calls on Android TV reboots:
            // some OEM/Google TV builds clear preferred CATEGORY_HOME on PACKAGE_CHANGED.
            val fingerprint = desired.toString()
            if (prefs.getString(KEY_TV_SYNC_FINGERPRINT, null) == fingerprint) {
                val coreManifests = VirtualAppRegistry.coreApps.map(::manifestWithResources)
                shortcutBridge(context).publishDynamicShortcuts(coreManifests)
                return
            }
            prefs.edit().putString(KEY_TV_SYNC_FINGERPRINT, fingerprint).apply()
        }
        setEnabled(context, ALIAS_BOOTSTRAP, desired.bootstrap)
        setEnabled(context, ALIAS_SETTINGS, desired.settings)
        setEnabled(context, ALIAS_TV_REMOTE, desired.tvRemote)
        setEnabled(context, ALIAS_CINEMA, desired.cinema)
        setEnabled(context, ALIAS_MUSIC, desired.music)
        setEnabled(context, ALIAS_SHORTS, desired.shorts)
        setEnabled(context, ALIAS_VIRTUAL_ANDROID, desired.virtualAndroid)
        setEnabled(context, ALIAS_HERMES, desired.hermes)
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
        val normalized = appId.trim().lowercase()
        val className = aliasClassFor(normalized) ?: return false
        val editor = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("$KEY_ALIAS_EXPLICIT_PREFIX$normalized", enabled)
        if (normalized == VirtualAppRegistry.CORE_TV_REMOTE) {
            editor.putBoolean(KEY_TV_REMOTE_ENABLED, enabled)
        }
        editor.apply()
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
            val declared = runCatching {
                pm.getActivityInfo(component, PackageManager.MATCH_DISABLED_COMPONENTS)
            }.getOrNull()
            if (declared == null) return true
            if (pm.getComponentEnabledSetting(component) != desired) {
                pm.setComponentEnabledSetting(component, desired, PackageManager.DONT_KILL_APP)
            }
            true
        }.onFailure {
            FaserfLogger.w("AliasIconManager", "Failed updating alias $className to $enabled", it)
        }.getOrDefault(false)
    }
}
