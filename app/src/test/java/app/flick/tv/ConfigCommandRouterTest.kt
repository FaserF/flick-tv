package app.flick.tv

import app.flick.tv.settings.LauncherSettings
import app.flick.tv.settings.NavigationSound
import de.faserf.common.EcosystemConfigKeys
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.ParsedSettingValue
import de.faserf.common.SettingSpec
import de.faserf.common.TuningConfig
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigCommandRouterTest {
    private class FakeAdapter : ConfigStoreAdapter {
        var tuning = TuningConfig()
        var launcher = LauncherSettings()
        var eco = FaserfRuntimeConfig(haToken = "super-secret-token")

        override fun tuningGet(key: String) = tuning.getValue(key)
        override fun tuningSet(key: String, rawValue: String): Result<Any?> {
            val spec = TuningConfig.specFor(key) ?: return Result.failure(IllegalArgumentException("unknown"))
            return de.faserf.common.SettingParser.parse(spec, rawValue).map {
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
            if (patch.has("launcher_tile_hidden")) eco = eco.copy(launcherTileHidden = patch.getBoolean("launcher_tile_hidden"))
        }
        override fun ecosystemList(): JSONArray = EcosystemConfigKeys.listSpecsWithValues(eco)
        override fun ecosystemSummary(): JSONObject = JSONObject().put("ok", true)
    }

    @Test
    fun routesSetAndGetAcrossAllThreeStoresAndRedactsSecrets() {
        val adapter = FakeAdapter()

        val r1 = ConfigCommandRouter.set(adapter, "ui_text_scale", "1.3")
        assertTrue(r1.getBoolean("ok"))
        assertEquals("tuning", r1.getString("store"))
        assertEquals(1.3f, adapter.tuning.uiTextScale, 0.001f)

        val r2 = ConfigCommandRouter.set(adapter, "navigation_sound", "soft")
        assertTrue(r2.getBoolean("ok"))
        assertEquals("launcher", r2.getString("store"))
        assertEquals(NavigationSound.Soft, adapter.launcher.navigationSound)

        val r3 = ConfigCommandRouter.set(adapter, "home_top_spacer_dp", "96")
        assertTrue(r3.getBoolean("ok"))
        assertEquals("ecosystem", r3.getString("store"))
        assertEquals(96, adapter.eco.homeTopSpacerDp)

        val secretRead = ConfigCommandRouter.get(adapter, "ha_token")
        assertTrue(secretRead.getBoolean("ok"))
        assertEquals("[REDACTED]", secretRead.getString("value"))
    }

    @Test
    fun applyJsonDistributesKeysAndReportsErrors() {
        val adapter = FakeAdapter()
        val patch = JSONObject()
            .put("ambilight_enabled", true)
            .put("navigation_sound", "off")
            .put("launcher_tile_hidden", true)
            .put("nonexistent_key", 123)
        val res = ConfigCommandRouter.applyJson(adapter, patch)
        assertFalse(res.getBoolean("ok"))
        assertTrue(adapter.tuning.ambilightEnabled)
        assertEquals(NavigationSound.Off, adapter.launcher.navigationSound)
        assertTrue(adapter.eco.launcherTileHidden)
        assertEquals(1, res.getJSONArray("errors").length())
    }
}
