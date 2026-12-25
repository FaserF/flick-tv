// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Press gesture type supported by the Universal Button & Key Mapper. */
enum class ButtonPressType {
    SINGLE,
    DOUBLE,
    LONG,
    SEQUENCE,
}

/** Action kind executed when a mapped button or OEM app-launch trigger fires. */
enum class ButtonActionKind {
    LAUNCH_CHAIN,
    REMAP_KEY,
    SYSTEM_ACTION,
    HA_SERVICE,
    CUSTOM_INTENT,
}

/** Target form-factor filter for a mapping rule. */
enum class ButtonDeviceFilter {
    ALL,
    TV,
    PHONE,
}

/** Hardware keycode/scancode and/or OEM vendor app-launch trigger definition. */
data class ButtonTrigger(
    val keyCode: Int = 0,
    val scanCode: Int = 0,
    val oemInterceptPackage: String = "",
    val pressType: ButtonPressType = ButtonPressType.SINGLE,
    val doublePressWindowMs: Long = 380L,
    val longPressDelayMs: Long = 520L,
)

/** Execution payload triggered by a rule match. */
data class ButtonAction(
    val kind: ButtonActionKind = ButtonActionKind.LAUNCH_CHAIN,
    val launchTargets: List<String> = emptyList(),
    val targetKeyCode: Int = 0,
    val burstCount: Int = 1,
    val burstDelayMs: Long = 40L,
    val systemAction: String = "",
    val haService: String = "",
    val intentUri: String = "",
)

/** Optional conditions restricting when a button rule is active. */
data class ButtonConstraint(
    val onlyInPackages: Set<String> = emptySet(),
    val exceptInPackages: Set<String> = emptySet(),
    val deviceFilter: ButtonDeviceFilter = ButtonDeviceFilter.ALL,
    val screenOnOnly: Boolean = true,
    val mediaPlayingOnly: Boolean = false,
)

/** Single configurable button remapping rule. */
data class ButtonRule(
    val id: String,
    val label: String,
    val enabled: Boolean = true,
    val trigger: ButtonTrigger,
    val action: ButtonAction,
    val constraint: ButtonConstraint = ButtonConstraint(),
)

/** Persisted configuration for the optional Universal Button & Key Mapper (default OFF). */
data class ButtonMapperConfig(
    val enabled: Boolean = false,
    val rules: List<ButtonRule> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("enabled", enabled)
        put("rules", JSONArray().apply { rules.forEach { put(it.toJson()) } })
    }

    companion object {
        fun fromJson(raw: String?): ButtonMapperConfig {
            if (raw.isNullOrBlank()) return ButtonMapperConfig()
            return runCatching {
                val obj = JSONObject(raw)
                val arr = obj.optJSONArray("rules") ?: JSONArray()
                val parsed = buildList<ButtonRule> {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { add(buttonRuleFromJson(it)) }
                    }
                }
                ButtonMapperConfig(enabled = obj.optBoolean("enabled", false), rules = parsed)
            }.getOrDefault(ButtonMapperConfig())
        }
    }
}

private fun ButtonRule.toJson(): JSONObject = JSONObject().apply {
    put("id", id)
    put("label", label)
    put("enabled", enabled)
    put("trigger", JSONObject().apply {
        put("keyCode", trigger.keyCode)
        put("scanCode", trigger.scanCode)
        put("oemInterceptPackage", trigger.oemInterceptPackage)
        put("pressType", trigger.pressType.name)
        put("doublePressWindowMs", trigger.doublePressWindowMs)
        put("longPressDelayMs", trigger.longPressDelayMs)
    })
    put("action", JSONObject().apply {
        put("kind", action.kind.name)
        put("launchTargets", JSONArray(action.launchTargets))
        put("targetKeyCode", action.targetKeyCode)
        put("burstCount", action.burstCount)
        put("burstDelayMs", action.burstDelayMs)
        put("systemAction", action.systemAction)
        put("haService", action.haService)
        put("intentUri", action.intentUri)
    })
    put("constraint", JSONObject().apply {
        put("onlyInPackages", JSONArray(constraint.onlyInPackages.toList()))
        put("exceptInPackages", JSONArray(constraint.exceptInPackages.toList()))
        put("deviceFilter", constraint.deviceFilter.name)
        put("screenOnOnly", constraint.screenOnOnly)
        put("mediaPlayingOnly", constraint.mediaPlayingOnly)
    })
}

private fun buttonRuleFromJson(obj: JSONObject): ButtonRule {
    val t = obj.optJSONObject("trigger") ?: JSONObject()
    val a = obj.optJSONObject("action") ?: JSONObject()
    val c = obj.optJSONObject("constraint") ?: JSONObject()
    return ButtonRule(
        id = obj.optString("id", "rule_${System.currentTimeMillis()}"),
        label = obj.optString("label", "Rule"),
        enabled = obj.optBoolean("enabled", true),
        trigger = ButtonTrigger(
            keyCode = t.optInt("keyCode", 0),
            scanCode = t.optInt("scanCode", 0),
            oemInterceptPackage = t.optString("oemInterceptPackage", ""),
            pressType = enumOrDefault(t.optString("pressType"), ButtonPressType.SINGLE),
            doublePressWindowMs = t.optLong("doublePressWindowMs", 380L),
            longPressDelayMs = t.optLong("longPressDelayMs", 520L),
        ),
        action = ButtonAction(
            kind = enumOrDefault(a.optString("kind"), ButtonActionKind.LAUNCH_CHAIN),
            launchTargets = a.optJSONArray("launchTargets").toStringList(),
            targetKeyCode = a.optInt("targetKeyCode", 0),
            burstCount = a.optInt("burstCount", 1).coerceIn(1, 20),
            burstDelayMs = a.optLong("burstDelayMs", 40L).coerceIn(10L, 500L),
            systemAction = a.optString("systemAction", ""),
            haService = a.optString("haService", ""),
            intentUri = a.optString("intentUri", ""),
        ),
        constraint = ButtonConstraint(
            onlyInPackages = c.optJSONArray("onlyInPackages").toStringList().toSet(),
            exceptInPackages = c.optJSONArray("exceptInPackages").toStringList().toSet(),
            deviceFilter = enumOrDefault(c.optString("deviceFilter"), ButtonDeviceFilter.ALL),
            screenOnOnly = c.optBoolean("screenOnOnly", true),
            mediaPlayingOnly = c.optBoolean("mediaPlayingOnly", false),
        ),
    )
}

private inline fun <reified T : Enum<T>> enumOrDefault(raw: String, fallback: T): T =
    runCatching { enumValueOf<T>(raw.uppercase()) }.getOrDefault(fallback)

private fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    return buildList {
        for (i in 0 until length()) {
            optString(i).takeIf { it.isNotBlank() }?.let(::add)
        }
    }
}

/** SharedPreferences-backed store & built-in presets for Universal Button & Key Mapper. */
object ButtonMapperStore {
    const val PREFS_NAME = "faserf_button_mapper_prefs"
    private const val KEY_CONFIG_JSON = "config_json"

    @Volatile
    private var cachedConfig: ButtonMapperConfig? = null

    fun load(context: Context): ButtonMapperConfig {
        cachedConfig?.let { return it }
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CONFIG_JSON, null)
        return ButtonMapperConfig.fromJson(raw).also { cachedConfig = it }
    }

    fun save(context: Context, config: ButtonMapperConfig) {
        cachedConfig = config
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CONFIG_JSON, config.toJson().toString())
            .apply()
    }

    fun setEnabled(context: Context, enabled: Boolean): ButtonMapperConfig {
        val next = load(context).copy(enabled = enabled)
        save(context, next)
        return next
    }

    fun applyPreset(context: Context, presetId: String, enable: Boolean = true): ButtonMapperConfig {
        val rules = when (presetId.lowercase()) {
            "tcl_smart_tv_pro", "tcl" -> ButtonMapperPresets.tclSmartTvProRules()
            "mx3_air_mouse", "mx3" -> ButtonMapperPresets.mx3AirMouseRules()
            "clear", "none" -> emptyList()
            else -> load(context).rules
        }
        val next = ButtonMapperConfig(enabled = enable && rules.isNotEmpty(), rules = rules)
        save(context, next)
        return next
    }
}

/** Ready-to-use 1-tap presets combining TCL Smart TV Pro and MX3 Air Mouse layouts. */
object ButtonMapperPresets {
    fun tclSmartTvProRules(): List<ButtonRule> = listOf(
        ButtonRule(
            id = "tcl_netflix",
            label = "Netflix -> Morphe / Official / Cinema",
            trigger = ButtonTrigger(oemInterceptPackage = "com.netflix.ninja"),
            action = ButtonAction(
                kind = ButtonActionKind.LAUNCH_CHAIN,
                launchTargets = listOf("package:com.netflix.ninja.clone", "package:com.netflix.ninja", "virtual:cinema"),
            ),
            constraint = ButtonConstraint(deviceFilter = ButtonDeviceFilter.TV),
        ),
        ButtonRule(
            id = "tcl_guard",
            label = "Guard -> Cinema (Jellyfin/Emby)",
            trigger = ButtonTrigger(oemInterceptPackage = "com.tcl.guard"),
            action = ButtonAction(
                kind = ButtonActionKind.LAUNCH_CHAIN,
                launchTargets = listOf("virtual:cinema"),
            ),
            constraint = ButtonConstraint(deviceFilter = ButtonDeviceFilter.TV),
        ),
        ButtonRule(
            id = "tcl_media",
            label = "Media -> Cinema (Jellyfin/Emby)",
            trigger = ButtonTrigger(oemInterceptPackage = "com.tcl.ui_mediaCenter"),
            action = ButtonAction(
                kind = ButtonActionKind.LAUNCH_CHAIN,
                launchTargets = listOf("virtual:cinema"),
            ),
            constraint = ButtonConstraint(deviceFilter = ButtonDeviceFilter.TV),
        ),
        ButtonRule(
            id = "tcl_youtube",
            label = "YouTube -> Video Player / SmartTube",
            trigger = ButtonTrigger(oemInterceptPackage = "com.google.android.youtube.tv"),
            action = ButtonAction(
                kind = ButtonActionKind.LAUNCH_CHAIN,
                launchTargets = listOf("virtual:video", "package:org.smarttube.stable"),
            ),
            constraint = ButtonConstraint(deviceFilter = ButtonDeviceFilter.TV),
        ),
        ButtonRule(
            id = "tcl_channel_plus",
            label = "TCL Channel -> Hermes AI",
            trigger = ButtonTrigger(oemInterceptPackage = "com.tcl.channelplus"),
            action = ButtonAction(
                kind = ButtonActionKind.LAUNCH_CHAIN,
                launchTargets = listOf("virtual:hermes"),
            ),
            constraint = ButtonConstraint(deviceFilter = ButtonDeviceFilter.TV),
        ),
        ButtonRule(
            id = "tcl_channel_overlay",
            label = "TCL Channel Overlay -> Hermes AI",
            trigger = ButtonTrigger(oemInterceptPackage = "com.tcl.tclchannel.overlay"),
            action = ButtonAction(
                kind = ButtonActionKind.LAUNCH_CHAIN,
                launchTargets = listOf("virtual:hermes"),
            ),
            constraint = ButtonConstraint(deviceFilter = ButtonDeviceFilter.TV),
        ),
    )

    fun mx3AirMouseRules(): List<ButtonRule> = listOf(
        ButtonRule(
            id = "mx3_ch_up_burst",
            label = "MX3 Page Up -> 5x D-Pad Up (outside Live TV)",
            trigger = ButtonTrigger(scanCode = 104),
            action = ButtonAction(kind = ButtonActionKind.REMAP_KEY, targetKeyCode = 19, burstCount = 5, burstDelayMs = 35L),
            constraint = ButtonConstraint(exceptInPackages = setOf("com.tcl.tv", "com.mediatek.wwtv.tvcenter"), deviceFilter = ButtonDeviceFilter.TV),
        ),
        ButtonRule(
            id = "mx3_ch_down_burst",
            label = "MX3 Page Down -> 5x D-Pad Down (outside Live TV)",
            trigger = ButtonTrigger(scanCode = 109),
            action = ButtonAction(kind = ButtonActionKind.REMAP_KEY, targetKeyCode = 20, burstCount = 5, burstDelayMs = 35L),
            constraint = ButtonConstraint(exceptInPackages = setOf("com.tcl.tv", "com.mediatek.wwtv.tvcenter"), deviceFilter = ButtonDeviceFilter.TV),
        ),
    )
}
