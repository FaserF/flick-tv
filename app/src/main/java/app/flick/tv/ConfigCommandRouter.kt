package app.flick.tv

import app.flick.tv.settings.LauncherSettings
import app.flick.tv.settings.NavigationSound
import de.faserf.common.EcosystemConfigKeys
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.ParsedSettingValue
import de.faserf.common.SettingParser
import de.faserf.common.SettingSpec
import de.faserf.common.SettingType
import de.faserf.common.TuningConfig
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure routing layer bridging ADB CONFIG_CMD operations across the three config stores:
 *  1. [TuningConfig] (Ambilight, Smart Feed rotation, UI scale/density)
 *  2. [LauncherSettings] (Navigation sound, clock, weather, tiles, continue row)
 *  3. [FaserfRuntimeConfig] (Ecosystem, HA/MQTT, Media Hub, layout)
 */
internal interface ConfigStoreAdapter {
    fun tuningGet(key: String): Any?
    fun tuningSet(key: String, rawValue: String): Result<Any?>
    fun tuningReset(key: String): Result<Any?>
    fun tuningList(): JSONArray

    fun launcherGet(key: String): Any?
    fun launcherSet(spec: SettingSpec, parsed: ParsedSettingValue): Any?
    fun launcherCurrent(): LauncherSettings

    fun ecosystemCurrent(): FaserfRuntimeConfig
    fun ecosystemApplyPatch(patch: JSONObject)
    fun ecosystemList(): JSONArray
    fun ecosystemSummary(): JSONObject
}

internal object LauncherSettingKeys {
    val SPECS: List<SettingSpec> = listOf(
        SettingSpec("navigation_sound", SettingType.Enum, "off", enumValues = listOf("soft", "system", "off"), description = "Launcher navigation sound mode (opt-in)", store = "launcher"),
        SettingSpec("large_text", SettingType.Bool, "false", description = "Enable larger launcher typography", store = "launcher"),
        SettingSpec("compact_tiles", SettingType.Bool, "true", description = "Use compact app tiles", store = "launcher"),
        SettingSpec("show_home_assistant", SettingType.Bool, "true", description = "Show Home Assistant controls button", store = "launcher"),
        SettingSpec("show_settings", SettingType.Bool, "true", description = "Show Settings button", store = "launcher"),
        SettingSpec("show_wallpaper", SettingType.Bool, "true", description = "Show Wallpaper control", store = "launcher"),
        SettingSpec("show_weather", SettingType.Bool, "true", description = "Show weather in clock header", store = "launcher"),
        SettingSpec("clock24", SettingType.Bool, "true", description = "Use 24-hour clock format", store = "launcher"),
        SettingSpec("show_continue", SettingType.Bool, "true", description = "Show Continue watching row", store = "launcher"),
    )

    private val byKey = SPECS.associateBy { it.key }
    fun specFor(key: String): SettingSpec? = byKey[key]

    fun getValue(s: LauncherSettings, key: String): Any? = when (key) {
        "navigation_sound" -> s.navigationSound.name.lowercase()
        "large_text" -> s.largeText
        "compact_tiles" -> s.compactTiles
        "show_home_assistant" -> s.showHomeAssistant
        "show_settings" -> s.showSettings
        "show_wallpaper" -> s.showWallpaper
        "show_weather" -> s.showWeather
        "clock24" -> s.clock24
        "show_continue" -> s.showContinue
        else -> null
    }

    fun applyParsed(s: LauncherSettings, key: String, value: ParsedSettingValue): LauncherSettings = when (key) {
        "navigation_sound" -> {
            val mode = when ((value as ParsedSettingValue.StringVal).value.lowercase()) {
                "soft" -> NavigationSound.Soft
                "system" -> NavigationSound.System
                else -> NavigationSound.Off
            }
            s.copy(navigationSound = mode)
        }
        "large_text" -> s.copy(largeText = (value as ParsedSettingValue.BoolVal).value)
        "compact_tiles" -> s.copy(compactTiles = (value as ParsedSettingValue.BoolVal).value)
        "show_home_assistant" -> s.copy(showHomeAssistant = (value as ParsedSettingValue.BoolVal).value)
        "show_settings" -> s.copy(showSettings = (value as ParsedSettingValue.BoolVal).value)
        "show_wallpaper" -> s.copy(showWallpaper = (value as ParsedSettingValue.BoolVal).value)
        "show_weather" -> s.copy(showWeather = (value as ParsedSettingValue.BoolVal).value)
        "clock24" -> s.copy(clock24 = (value as ParsedSettingValue.BoolVal).value)
        "show_continue" -> s.copy(showContinue = (value as ParsedSettingValue.BoolVal).value)
        else -> s
    }

    fun listSpecsWithValues(s: LauncherSettings): JSONArray = JSONArray().apply {
        for (spec in SPECS) put(spec.toJson(getValue(s, spec.key)))
    }
}

internal object ConfigCommandRouter {
    fun set(adapter: ConfigStoreAdapter, key: String, rawValue: String): JSONObject {
        val k = key.trim()
        if (k.isEmpty()) return errorJson("Missing key")

        TuningConfig.specFor(k)?.let { spec ->
            return adapter.tuningSet(k, rawValue).fold(
                onSuccess = { okJson(k, "tuning", it, spec.secret) },
                onFailure = { errorJson(it.message ?: "Invalid value for $k") },
            )
        }
        LauncherSettingKeys.specFor(k)?.let { spec ->
            return SettingParser.parse(spec, rawValue).fold(
                onSuccess = { parsed -> okJson(k, "launcher", adapter.launcherSet(spec, parsed), spec.secret) },
                onFailure = { errorJson(it.message ?: "Invalid value for $k") },
            )
        }
        EcosystemConfigKeys.specFor(k)?.let { spec ->
            return SettingParser.parse(spec, rawValue).fold(
                onSuccess = { parsed ->
                    adapter.ecosystemApplyPatch(EcosystemConfigKeys.toPatchJson(spec, parsed))
                    val value = EcosystemConfigKeys.getValue(adapter.ecosystemCurrent(), k)
                    okJson(k, "ecosystem", value, spec.secret)
                },
                onFailure = { errorJson(it.message ?: "Invalid value for $k") },
            )
        }
        return errorJson("Unknown setting key '$k'")
    }

    fun get(adapter: ConfigStoreAdapter, key: String): JSONObject {
        val k = key.trim()
        if (k.isEmpty()) return errorJson("Missing key")

        TuningConfig.specFor(k)?.let { spec ->
            return okJson(k, "tuning", adapter.tuningGet(k), spec.secret)
        }
        LauncherSettingKeys.specFor(k)?.let { spec ->
            return okJson(k, "launcher", adapter.launcherGet(k), spec.secret)
        }
        EcosystemConfigKeys.specFor(k)?.let { spec ->
            return okJson(k, "ecosystem", EcosystemConfigKeys.getValue(adapter.ecosystemCurrent(), k), spec.secret)
        }
        return errorJson("Unknown setting key '$k'")
    }

    fun reset(adapter: ConfigStoreAdapter, key: String): JSONObject {
        val k = key.trim()
        if (k.isEmpty()) return errorJson("Missing key")

        TuningConfig.specFor(k)?.let { spec ->
            return adapter.tuningReset(k).fold(
                onSuccess = { okJson(k, "tuning", it, spec.secret) },
                onFailure = { errorJson(it.message ?: "Reset failed for $k") },
            )
        }
        LauncherSettingKeys.specFor(k)?.let { spec ->
            return set(adapter, k, spec.defaultValue)
        }
        EcosystemConfigKeys.specFor(k)?.let { spec ->
            return set(adapter, k, spec.defaultValue)
        }
        return errorJson("Unknown setting key '$k'")
    }

    fun listSettings(adapter: ConfigStoreAdapter): JSONObject {
        val all = JSONArray()
        val sources = listOf(
            adapter.tuningList(),
            LauncherSettingKeys.listSpecsWithValues(adapter.launcherCurrent()),
            adapter.ecosystemList(),
        )
        for (arr in sources) {
            for (i in 0 until arr.length()) all.put(arr.get(i))
        }
        return JSONObject().put("ok", true).put("count", all.length()).put("settings", all)
    }

    fun applyJson(adapter: ConfigStoreAdapter, obj: JSONObject): JSONObject {
        val applied = JSONArray()
        val errors = JSONArray()
        val ecoPatch = JSONObject()

        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val raw = obj.opt(k)?.toString().orEmpty()
            when {
                TuningConfig.specFor(k) != null -> {
                    adapter.tuningSet(k, raw).fold(
                        onSuccess = { applied.put(k) },
                        onFailure = { errors.put("$k: ${it.message}") },
                    )
                }
                LauncherSettingKeys.specFor(k) != null -> {
                    val spec = LauncherSettingKeys.specFor(k)!!
                    SettingParser.parse(spec, raw).fold(
                        onSuccess = {
                            adapter.launcherSet(spec, it)
                            applied.put(k)
                        },
                        onFailure = { errors.put("$k: ${it.message}") },
                    )
                }
                EcosystemConfigKeys.specFor(k) != null -> {
                    val spec = EcosystemConfigKeys.specFor(k)!!
                    SettingParser.parse(spec, raw).fold(
                        onSuccess = { parsed ->
                            val single = EcosystemConfigKeys.toPatchJson(spec, parsed)
                            ecoPatch.put(k, single.get(k))
                            applied.put(k)
                        },
                        onFailure = { errors.put("$k: ${it.message}") },
                    )
                }
                else -> errors.put("$k: unknown key")
            }
        }
        if (ecoPatch.length() > 0) adapter.ecosystemApplyPatch(ecoPatch)
        return JSONObject()
            .put("ok", errors.length() == 0)
            .put("applied", applied)
            .put("errors", errors)
            .put("ecosystem", adapter.ecosystemSummary())
    }

    private fun okJson(key: String, store: String, value: Any?, secret: Boolean): JSONObject {
        val safeValue = if (secret && value?.toString()?.isNotBlank() == true) "[REDACTED]" else (value ?: JSONObject.NULL)
        return JSONObject()
            .put("ok", true)
            .put("key", key)
            .put("store", store)
            .put("value", safeValue)
    }

    private fun errorJson(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)
}
