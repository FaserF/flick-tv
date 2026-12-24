// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.control

import app.flick.tv.ConfigStoreAdapter
import app.flick.tv.EcosystemOverlay
import app.flick.tv.LauncherSettingKeys
import app.flick.tv.home.LauncherTab
import app.flick.tv.settings.LauncherSettings
import app.flick.tv.settings.NavigationSound
import de.faserf.common.EcosystemConfigKeys
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.ParsedSettingValue
import de.faserf.common.SettingParser
import de.faserf.common.SettingSpec
import de.faserf.common.TuningConfig
import de.faserf.control.ControlDispatcher
import de.faserf.control.ControlRequest
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidControlTargetTest {
    private class FakeHost : AndroidControlHost {
        var tuning = TuningConfig()
        var launcher = LauncherSettings()
        var eco = FaserfRuntimeConfig(haToken = "secret-ha-token")
        var wallpaperMode = "local"
        var wallpaperInterval = 45
        val phonePrefs = mutableMapOf<String, Any>("phone_grid_cols" to 4, "phone_themed_icons" to false)
        var overlay: EcosystemOverlay = EcosystemOverlay.None
        var tab: LauncherTab = LauncherTab.ForYou
        val actionsInvoked = mutableListOf<String>()

        override val configAdapter = object : ConfigStoreAdapter {
            override fun tuningGet(key: String) = tuning.getValue(key)
            override fun tuningSet(key: String, rawValue: String): Result<Any?> {
                val spec = TuningConfig.specFor(key) ?: return Result.failure(IllegalArgumentException("unknown"))
                return SettingParser.parse(spec, rawValue).map {
                    tuning = tuning.withParsed(key, it)
                    tuning.getValue(key)
                }
            }
            override fun tuningReset(key: String): Result<Any?> {
                val spec = TuningConfig.specFor(key) ?: return Result.failure(IllegalArgumentException("unknown"))
                return tuningSet(key, spec.defaultValue)
            }
            override fun tuningList(): JSONArray = JSONArray().apply {
                TuningConfig.SPECS.forEach { put(it.toJson(tuning.getValue(it.key))) }
            }
            override fun launcherGet(key: String) = LauncherSettingKeys.getValue(launcher, key)
            override fun launcherSet(spec: SettingSpec, parsed: ParsedSettingValue): Any? {
                launcher = LauncherSettingKeys.applyParsed(launcher, spec.key, parsed)
                return LauncherSettingKeys.getValue(launcher, spec.key)
            }
            override fun launcherCurrent() = launcher
            override fun ecosystemCurrent() = eco
            override fun ecosystemApplyPatch(patch: JSONObject) {
                if (patch.has("home_top_spacer_dp")) eco = eco.copy(homeTopSpacerDp = patch.getInt("home_top_spacer_dp"))
                if (patch.has("ha_token")) eco = eco.copy(haToken = patch.getString("ha_token"))
            }
            override fun ecosystemList(): JSONArray = EcosystemConfigKeys.listSpecsWithValues(eco)
            override fun ecosystemSummary(): JSONObject = JSONObject().put("ok", true)
        }

        override val versionName = "0.5.7-test"
        override val versionCode = 277
        override val isPhoneMode = false
        override val currentOverlayName get() = overlay::class.simpleName ?: "None"

        override fun openOverlay(overlay: EcosystemOverlay) { this.overlay = overlay }
        override fun closeOverlay() { this.overlay = EcosystemOverlay.None }
        override fun requestTab(tab: LauncherTab) { this.tab = tab }
        override fun currentTabName() = tab.name

        override fun getWallpaperSetting(key: String): Any? =
            if (key == "wallpaper_source_mode") wallpaperMode else wallpaperInterval
        override fun setWallpaperSetting(key: String, rawValue: String): Result<Any?> = runCatching {
            if (key == "wallpaper_source_mode") { wallpaperMode = rawValue; rawValue }
            else { val v = rawValue.toInt(); wallpaperInterval = v; v }
        }
        override fun wallpaperStatus() = JSONObject().put("mode", wallpaperMode).put("interval", wallpaperInterval)

        override fun getPhonePref(key: String): Any? = phonePrefs[key]
        override fun setPhonePref(key: String, rawValue: String): Result<Any?> = runCatching {
            val v: Any = when (key) {
                "phone_themed_icons" -> rawValue.toBoolean()
                "phone_grid_cols" -> rawValue.toInt()
                else -> rawValue
            }
            phonePrefs[key] = v
            v
        }

        override fun mediaCommand(action: String): Result<JSONObject> = Result.success(JSONObject().put("ok", true).put("action", action))
        override fun playbackState() = JSONObject().put("isPlaying", false).put("title", "Track")
        override fun connectJellyfin(url: String, apiKey: String): JSONObject {
            actionsInvoked.add("jellyfin.connect:$url")
            return JSONObject().put("ok", true).put("jellyfinConfigured", url.isNotBlank())
        }
        override fun playJellyfinItem(itemId: String?, serverId: String?) {
            actionsInvoked.add("jellyfin.play:$itemId")
            overlay = EcosystemOverlay.Cinema(itemId, serverId)
        }
        override fun startHaSso(): JSONObject { actionsInvoked.add("ha.sso.start"); return JSONObject().put("ok", true) }
        override fun triggerAccountSync(): JSONObject { actionsInvoked.add("accounts.sync"); return JSONObject().put("ok", true) }
        override fun logout(): JSONObject { actionsInvoked.add("auth.logout"); return JSONObject().put("ok", true) }
        override fun mqttBridgeStatus() = JSONObject().put("ok", true).put("mqttConfigured", true)
        override fun syncMqttBridge(): JSONObject { actionsInvoked.add("ha.mqtt.sync"); return JSONObject().put("ok", true) }
        override fun listVirtualApps() = JSONArray().put(JSONObject().put("packageName", "de.faserf.virtual.music").put("name", "Music"))
        override fun launchVirtualApp(id: String): Boolean { actionsInvoked.add("virtual_apps.launch:$id"); return true }
        override fun checkUpdates() = JSONObject().put("ok", true).put("phase", "Idle")
        override fun updateStatus() = JSONObject().put("ok", true).put("phase", "Idle")
        override fun ambilightStatus() = JSONObject().put("ok", true).put("running", false)
        override fun ambilightCalibrate() = JSONObject().put("ok", true)
        override fun ambilightRestore() = JSONObject().put("ok", true)
        override fun companionInfo() = JSONObject().put("ok", true).put("port", 8766)
        override fun companionRotatePin() = JSONObject().put("ok", true)
        override fun setDebugHud(enabled: Boolean) = JSONObject().put("ok", true).put("debugHud", enabled)
        override fun hermesQuery(query: String) = JSONObject().put("ok", true).put("badge", "LOCAL").put("title", query)
        override fun readLogs(tail: Int, level: String?) = JSONArray().put(JSONObject().put("msg", "ok"))
        override fun writeControlArtifact(id: String, extension: String, content: String) = "/tmp/$id.$extension"
        override fun snapshotToFile(id: String, path: String?) = JSONObject().put("ok", true).put("path", "/tmp/$id.json")
    }

    @Test
    fun dispatchesNavigationTabsOverlaysAndBack() {
        val host = FakeHost()
        val dispatcher = ControlDispatcher(AndroidControlTarget(host))

        val r1 = dispatcher.dispatch(ControlRequest("1", "navigate", JSONObject().put("route", "tab.movies")))
        assertTrue(r1.ok)
        assertEquals(LauncherTab.Movies, host.tab)
        assertEquals(EcosystemOverlay.None, host.overlay)

        val r2 = dispatcher.dispatch(ControlRequest("2", "navigate", JSONObject().put("route", "settings").put("sub", "phone_home_gestures")))
        assertTrue(r2.ok)
        assertEquals(EcosystemOverlay.LauncherSettings("phone_home_gestures"), host.overlay)

        val r3 = dispatcher.dispatch(ControlRequest("3", "back"))
        assertTrue(r3.ok)
        assertEquals(EcosystemOverlay.None, host.overlay)

        val r4 = dispatcher.dispatch(ControlRequest("4", "navigate", JSONObject().put("route", "does_not_exist")))
        assertFalse(r4.ok)
    }

    @Test
    fun routesSettingsAcrossAllStoresAndRedactsSecrets() {
        val host = FakeHost()
        val dispatcher = ControlDispatcher(AndroidControlTarget(host))

        assertTrue(dispatcher.dispatch(ControlRequest("s1", "settings.set", JSONObject().put("key", "navigation_sound").put("value", "soft"))).ok)
        assertEquals(NavigationSound.Soft, host.launcher.navigationSound)

        assertTrue(dispatcher.dispatch(ControlRequest("s2", "settings.set", JSONObject().put("key", "wallpaper_source_mode").put("value", "seerr"))).ok)
        assertEquals("seerr", host.wallpaperMode)

        assertTrue(dispatcher.dispatch(ControlRequest("s3", "settings.set", JSONObject().put("key", "phone_grid_cols").put("value", 5))).ok)
        assertEquals(5, host.phonePrefs["phone_grid_cols"])

        val secret = dispatcher.dispatch(ControlRequest("s4", "settings.get", JSONObject().put("key", "ha_token")))
        assertTrue(secret.ok)
        assertEquals("[REDACTED]", (secret.data as JSONObject).optString("value"))
    }

    @Test
    fun invokesActionsAndQueriesStateAndLogs() {
        val host = FakeHost()
        val dispatcher = ControlDispatcher(AndroidControlTarget(host))

        assertTrue(dispatcher.dispatch(ControlRequest("a1", "action", JSONObject().put("id", "jellyfin.connect").put("args", JSONObject().put("url", "http://jf:8096")))).ok)
        assertTrue(dispatcher.dispatch(ControlRequest("a2", "action", JSONObject().put("id", "ha.sso.start"))).ok)
        assertTrue(dispatcher.dispatch(ControlRequest("a3", "action", JSONObject().put("id", "accounts.sync"))).ok)
        assertTrue(dispatcher.dispatch(ControlRequest("a4", "action", JSONObject().put("id", "ha.mqtt.sync"))).ok)
        assertTrue(dispatcher.dispatch(ControlRequest("a5", "action", JSONObject().put("id", "virtual_apps.launch").put("args", JSONObject().put("id", "music")))).ok)
        assertTrue(host.actionsInvoked.contains("jellyfin.connect:http://jf:8096"))
        assertTrue(host.actionsInvoked.contains("ha.sso.start"))
        assertTrue(host.actionsInvoked.contains("accounts.sync"))
        assertTrue(host.actionsInvoked.contains("ha.mqtt.sync"))
        assertTrue(host.actionsInvoked.contains("virtual_apps.launch:music"))

        val stateRes = dispatcher.dispatch(ControlRequest("st1", "state", JSONObject().put("scope", "all")))
        assertTrue(stateRes.ok)
        val logsRes = dispatcher.dispatch(ControlRequest("l1", "logs", JSONObject().put("tail", 10)))
        assertTrue(logsRes.ok)
    }

    @Test
    fun exportsManifestJson() {
        val target = AndroidControlTarget(FakeHost())
        val manifest = target.registry.manifestJson()
        assertEquals("android", manifest.getString("platform"))
        assertTrue(manifest.getJSONArray("routes").length() >= 20)
        assertTrue(manifest.getJSONArray("settings").length() >= 50)
        assertTrue(manifest.getJSONArray("actions").length() >= 20)

        val outPath = System.getProperty("control.manifest.out")
        if (!outPath.isNullOrBlank()) {
            val file = File(outPath)
            file.parentFile?.mkdirs()
            file.writeText(manifest.toString(2), Charsets.UTF_8)
            assertNotNull(file.takeIf { it.exists() && it.length() > 0 })
        }
    }
}
