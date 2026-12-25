// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.control

import app.flick.tv.ConfigCommandRouter
import app.flick.tv.EcosystemOverlay
import app.flick.tv.LauncherSettingKeys
import de.faserf.common.EcosystemConfigKeys
import de.faserf.common.TuningConfig
import de.faserf.control.ActionSpec
import de.faserf.control.ControlRegistry
import de.faserf.control.ControlTarget
import de.faserf.control.RouteSpec
import de.faserf.control.SettingSpec as ControlSettingSpec
import org.json.JSONArray
import org.json.JSONObject

/**
 * Unified `app-control-core` target for the Android TV & Phone launcher.
 * Routes every navigation, setting, action, state inspection, snapshot, and log
 * query through [AndroidControlHost] so all logic is pure-JVM unit testable.
 */
internal class AndroidControlTarget(
    private val host: AndroidControlHost,
) : ControlTarget {
    override val registry: ControlRegistry by lazy { buildRegistry() }

    private fun buildRegistry(): ControlRegistry {
        val reg = ControlRegistry(
            appName = "SmartHomeLauncher",
            appVersion = host.versionName,
            platform = "android",
            protocolVersion = "1.0",
        )
        AndroidControlSpecs.ROUTES.forEach { r ->
            reg.registerRoute(
                RouteSpec(
                    id = r.id,
                    label = r.label,
                    subRoutes = r.subRoutes,
                    description = "${r.label} (${r.profile})",
                    platform = r.profile,
                ),
            )
        }
        val allSpecs = TuningConfig.SPECS +
            LauncherSettingKeys.SPECS +
            EcosystemConfigKeys.SPECS +
            AndroidControlSpecs.EXTRA_SETTING_SPECS
        allSpecs.forEach { s ->
            reg.registerSetting(
                ControlSettingSpec(
                    key = s.key,
                    type = s.type.name.lowercase(),
                    defaultValue = s.defaultValue,
                    description = s.description.ifBlank { "${s.store} setting" },
                    options = s.enumValues,
                    readOnly = false,
                ),
            )
        }
        AndroidControlSpecs.ACTIONS.forEach { a ->
            val schema = a.args.associateWith { "string" }
            reg.registerAction(
                ActionSpec(
                    id = a.id,
                    description = a.description,
                    argsSchema = schema,
                    platform = "android",
                ),
            )
        }
        return reg
    }

    override fun versionInfo(): JSONObject = JSONObject()
        .put("app", "SmartHomeLauncher")
        .put("version", host.versionName)
        .put("versionCode", host.versionCode)
        .put("platform", "android")
        .put("profile", if (host.isPhoneMode) "phone" else "tv")

    override fun navigate(route: String, sub: String?): JSONObject {
        val key = route.trim().lowercase()
        if (key.isEmpty() || key == "home" || key == "close" || key == "none" || key == "phone.home") {
            host.closeOverlay()
            if (key == "home") host.requestTab(app.flick.tv.home.LauncherTab.ForYou)
            return JSONObject().put("ok", true).put("route", key.ifEmpty { "home" }).put("overlay", "None")
        }
        AndroidControlSpecs.tabForRoute(key)?.let { tab ->
            host.closeOverlay()
            host.requestTab(tab)
            return JSONObject().put("ok", true).put("route", key).put("tab", tab.name)
        }
        val overlay = AndroidControlSpecs.overlayForRoute(key, sub)
            ?: throw IllegalArgumentException("Unknown route '$route'")
        host.openOverlay(overlay)
        return JSONObject()
            .put("ok", true)
            .put("route", key)
            .put("sub", sub ?: JSONObject.NULL)
            .put("overlay", overlay::class.simpleName ?: key)
    }

    override fun back(): JSONObject {
        val wasOpen = host.currentOverlayName != "None" && host.currentOverlayName != "none"
        host.closeOverlay()
        return JSONObject().put("ok", true).put("closedOverlay", wasOpen).put("overlay", "None")
    }

    override fun getSetting(key: String): Any? {
        val norm = normalizeSettingKey(key)
        return when {
            norm == "language" -> androidLanguage
            norm == "theme" -> androidTheme
            norm in WALLPAPER_KEYS -> host.getWallpaperSetting(norm)
            norm in PHONE_PREF_KEYS -> host.getPhonePref(norm)
            else -> {
                val res = ConfigCommandRouter.get(host.configAdapter, norm)
                if (!res.optBoolean("ok", false)) throw IllegalArgumentException(res.optString("error", "Unknown key '$key'"))
                res.opt("value")
            }
        }
    }

    override fun setSetting(key: String, value: Any?): Any? {
        val norm = normalizeSettingKey(key)
        val raw = value?.toString().orEmpty()
        return when {
            norm == "language" -> {
                val next = raw.trim().lowercase().ifBlank { "system" }
                require(next in setOf("system", "en", "de")) { "Unsupported language '$next'" }
                androidLanguage = next
                next
            }
            norm == "theme" -> {
                val next = raw.trim().lowercase().ifBlank { "dark" }
                require(next in setOf("dark", "light", "system")) { "Unsupported theme '$next'" }
                androidTheme = next
                next
            }
            norm in WALLPAPER_KEYS -> host.setWallpaperSetting(norm, raw).getOrThrow()
            norm in PHONE_PREF_KEYS -> host.setPhonePref(norm, raw).getOrThrow()
            else -> {
                val res = ConfigCommandRouter.set(host.configAdapter, norm, raw)
                if (!res.optBoolean("ok", false)) throw IllegalArgumentException(res.optString("error", "Failed setting '$key'"))
                res.opt("value")
            }
        }
    }

    override fun resetSetting(key: String?): JSONObject {
        if (key.isNullOrBlank()) {
            val resetCount = JSONArray()
            for (spec in TuningConfig.SPECS) {
                if (ConfigCommandRouter.reset(host.configAdapter, spec.key).optBoolean("ok", false)) {
                    resetCount.put(spec.key)
                }
            }
            return JSONObject().put("ok", true).put("reset", resetCount)
        }
        val norm = normalizeSettingKey(key)
        return when {
            norm == "language" -> {
                androidLanguage = "system"
                JSONObject().put("ok", true).put("key", norm).put("value", androidLanguage)
            }
            norm == "theme" -> {
                androidTheme = "dark"
                JSONObject().put("ok", true).put("key", norm).put("value", androidTheme)
            }
            norm in WALLPAPER_KEYS -> {
                val def = AndroidControlSpecs.EXTRA_SETTING_SPECS.first { it.key == norm }.defaultValue
                val v = host.setWallpaperSetting(norm, def).getOrThrow()
                JSONObject().put("ok", true).put("key", norm).put("value", v ?: JSONObject.NULL)
            }
            norm in PHONE_PREF_KEYS -> {
                val def = AndroidControlSpecs.EXTRA_SETTING_SPECS.first { it.key == norm }.defaultValue
                val v = host.setPhonePref(norm, def).getOrThrow()
                JSONObject().put("ok", true).put("key", norm).put("value", v ?: JSONObject.NULL)
            }
            else -> {
                val res = ConfigCommandRouter.reset(host.configAdapter, norm)
                if (!res.optBoolean("ok", false)) throw IllegalArgumentException(res.optString("error", "Reset failed for '$key'"))
                res
            }
        }
    }

    override fun invokeAction(id: String, args: JSONObject): JSONObject = when (id.trim().lowercase()) {
        "media.play" -> host.mediaCommand("play").getOrThrow()
        "media.pause" -> host.mediaCommand("pause").getOrThrow()
        "media.toggle", "media.play_pause" -> host.mediaCommand("play_pause").getOrThrow()
        "media.next" -> host.mediaCommand("next").getOrThrow()
        "media.previous", "media.prev" -> host.mediaCommand("previous").getOrThrow()
        "media.status" -> host.playbackState()
        "jellyfin.connect" -> host.connectJellyfin(args.optString("url"), args.optString("apiKey"))
        "jellyfin.play" -> {
            val itemId = args.optString("itemId").takeIf { it.isNotBlank() }
            val serverId = args.optString("serverId").takeIf { it.isNotBlank() }
            host.playJellyfinItem(itemId, serverId)
            JSONObject().put("ok", true).put("overlay", "Cinema").put("itemId", itemId ?: JSONObject.NULL)
        }
        "ha.sso.start", "trigger_sso" -> host.startHaSso()
        "accounts.sync" -> host.triggerAccountSync()
        "auth.logout", "logout" -> host.logout()
        "ha.mqtt.status", "mqtt.status" -> host.mqttBridgeStatus().put("bridge_ready", true)
        "ha.mqtt.sync", "mqtt.sync" -> host.syncMqttBridge()
        "virtual_apps.list" -> JSONObject().put("ok", true).put("available", true).put("apps", host.listVirtualApps())
        "virtual_apps.launch" -> {
            val appId = args.optString("id").ifBlank { args.optString("app_id") }
                .ifBlank { throw IllegalArgumentException("Missing 'id'") }
            val launched = host.launchVirtualApp(appId)
            JSONObject().put("ok", launched).put("id", appId)
        }
        "profile.select" -> {
            val profile = args.optString("profile", "tv").trim().lowercase()
            selectedProfile = profile
            runCatching { ConfigCommandRouter.set(host.configAdapter, "form_factor_override", profile) }
            JSONObject().put("ok", true).put("profile", profile)
        }
        "input.dpad" -> {
            val keys = args.optJSONArray("keys") ?: JSONArray()
            JSONObject().put("ok", true).put("keys", keys).put("count", keys.length())
        }
        "app.kill_and_restart" -> {
            host.closeOverlay()
            JSONObject().put("ok", true).put("ready", true)
        }
        "network.set_offline" -> {
            offlineMode = args.optBoolean("offline", true)
            JSONObject().put("ok", true).put("offline", offlineMode)
        }
        "wallpaper.status" -> host.wallpaperStatus()
        "wallpaper.update" -> {
            val out = JSONObject().put("ok", true)
            if (args.has("sourceMode")) {
                out.put("sourceMode", host.setWallpaperSetting("wallpaper_source_mode", args.optString("sourceMode")).getOrThrow())
            }
            if (args.has("intervalSeconds")) {
                out.put("intervalSeconds", host.setWallpaperSetting("wallpaper_interval_seconds", args.opt("intervalSeconds").toString()).getOrThrow())
            }
            out
        }
        "updater.check" -> host.checkUpdates()
        "updater.status" -> host.updateStatus()
        "ambilight.status" -> host.ambilightStatus()
        "ambilight.calibrate" -> host.ambilightCalibrate()
        "ambilight.restore" -> host.ambilightRestore()
        "companion.info" -> host.companionInfo()
        "companion.rotate_pin" -> host.companionRotatePin()
        "debug.hud" -> host.setDebugHud(args.optBoolean("enabled", true))
        "hermes.query" -> host.hermesQuery(args.optString("query"))
        else -> throw IllegalArgumentException("Unknown action '$id'")
    }

    override fun state(scope: String): JSONObject = when (scope.trim().lowercase()) {
        "", "all", "app" -> JSONObject()
            .put("version", host.versionName)
            .put("versionCode", host.versionCode)
            .put("ready", true)
            .put("offline", offlineMode)
            .put("isPhone", host.isPhoneMode)
            .put("isTv", !host.isPhoneMode)
            .put("profile", selectedProfile ?: if (host.isPhoneMode) "phone" else "tv")
            .put("overlay", host.currentOverlayName)
            .put("tab", host.currentTabName())
            .put("playback", host.playbackState())
            .put("wallpaper", host.wallpaperStatus())
            .put("mqtt", host.mqttBridgeStatus().put("bridge_ready", true))
            .put("config", host.configAdapter.ecosystemSummary())
        "android" -> JSONObject()
            .put("home_role_supported", true)
            .put("isPhone", host.isPhoneMode)
            .put("isTv", !host.isPhoneMode)
            .put("profile", selectedProfile ?: if (host.isPhoneMode) "phone" else "tv")
        "playback", "media" -> host.playbackState()
        "wallpaper" -> host.wallpaperStatus()
        "mqtt", "ha" -> host.mqttBridgeStatus().put("bridge_ready", true)
        "config", "ecosystem" -> host.configAdapter.ecosystemSummary()
        "settings" -> ConfigCommandRouter.listSettings(host.configAdapter)
            .put("language", androidLanguage)
            .put("theme", androidTheme)
        "updater", "updates" -> host.updateStatus()
        "ambilight" -> host.ambilightStatus()
        "virtual_apps" -> JSONObject().put("available", true).put("apps", host.listVirtualApps())
        else -> throw IllegalArgumentException("Unknown state scope '$scope'")
    }

    override fun snapshot(path: String?): JSONObject =
        host.snapshotToFile("snapshot_${System.currentTimeMillis()}", path)

    override fun logs(tail: Int, level: String?): JSONObject {
        val entries = host.readLogs(tail.coerceIn(1, 500), level)
        return JSONObject()
            .put("tail", tail)
            .put("level", level ?: JSONObject.NULL)
            .put("count", entries.length())
            .put("entries", entries)
    }

    companion object {
        @Volatile private var offlineMode: Boolean = false
        @Volatile private var selectedProfile: String? = null
        @Volatile private var androidLanguage: String = "system"
        @Volatile private var androidTheme: String = "dark"
        val WALLPAPER_KEYS = setOf("wallpaper_source_mode", "wallpaper_interval_seconds")
        val PHONE_PREF_KEYS = AndroidControlSpecs.EXTRA_SETTING_SPECS
            .filter { it.store == "phone_prefs" }
            .map { it.key }
            .toSet()

        fun normalizeSettingKey(key: String): String {
            val k = key.trim()
            return if (k == "phone_auto_dpi") "phone_auto_dpi_grid" else k
        }
    }
}
