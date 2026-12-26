package de.faserf.common

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class SettingType { Bool, Int, Float, String, Enum }

data class SettingSpec(
    val key: String,
    val type: SettingType,
    val defaultValue: String,
    val min: Double? = null,
    val max: Double? = null,
    val enumValues: List<String> = emptyList(),
    val secret: Boolean = false,
    val description: String = "",
    val store: String = "tuning",
) {
    fun toJson(currentValue: Any? = null): JSONObject = JSONObject().apply {
        put("key", key)
        put("store", store)
        put("type", type.name.lowercase())
        put("default", defaultValue)
        if (min != null) put("min", min)
        if (max != null) put("max", max)
        if (enumValues.isNotEmpty()) put("values", JSONArray(enumValues))
        if (secret) put("secret", true)
        if (description.isNotBlank()) put("description", description)
        if (currentValue != null) {
            put("value", if (secret && currentValue.toString().isNotBlank()) "[REDACTED]" else currentValue)
        }
    }
}

sealed interface ParsedSettingValue {
    data class BoolVal(val value: Boolean) : ParsedSettingValue
    data class IntVal(val value: Int) : ParsedSettingValue
    data class FloatVal(val value: Float) : ParsedSettingValue
    data class StringVal(val value: String) : ParsedSettingValue
}

object SettingParser {
    fun parse(spec: SettingSpec, raw: String): Result<ParsedSettingValue> = runCatching {
        val trimmed = raw.trim()
        when (spec.type) {
            SettingType.Bool -> when (trimmed.lowercase()) {
                "true", "1", "on", "yes" -> ParsedSettingValue.BoolVal(true)
                "false", "0", "off", "no" -> ParsedSettingValue.BoolVal(false)
                else -> error("Invalid boolean '$raw' for ${spec.key} (expected true|false|1|0|on|off)")
            }
            SettingType.Int -> {
                val parsed = trimmed.toIntOrNull()
                    ?: error("Invalid int '$raw' for ${spec.key}")
                if (spec.min != null && parsed < spec.min.toInt()) {
                    error("Value $parsed below min ${spec.min.toInt()} for ${spec.key}")
                }
                if (spec.max != null && parsed > spec.max.toInt()) {
                    error("Value $parsed above max ${spec.max.toInt()} for ${spec.key}")
                }
                ParsedSettingValue.IntVal(parsed)
            }
            SettingType.Float -> {
                val parsed = trimmed.toFloatOrNull()
                    ?.takeIf { it.isFinite() }
                    ?: error("Invalid float '$raw' for ${spec.key}")
                if (spec.min != null && parsed < spec.min.toFloat()) {
                    error("Value $parsed below min ${spec.min} for ${spec.key}")
                }
                if (spec.max != null && parsed > spec.max.toFloat()) {
                    error("Value $parsed above max ${spec.max} for ${spec.key}")
                }
                ParsedSettingValue.FloatVal(parsed)
            }
            SettingType.Enum -> {
                val match = spec.enumValues.firstOrNull { it.equals(trimmed, ignoreCase = true) }
                    ?: error("Invalid value '$raw' for ${spec.key} (expected one of ${spec.enumValues.joinToString("|")})")
                ParsedSettingValue.StringVal(match)
            }
            SettingType.String -> ParsedSettingValue.StringVal(raw)
        }
    }
}

/**
 * Non-secret launcher tuning configuration (Ambilight, Smart Feed rotation, UI density/text scale).
 * Persisted in plain SharedPreferences so it stays fast and readable from background services.
 */
data class TuningConfig(
    val ambilightEnabled: Boolean = false,
    val ambilightProfile: String = "calm",
    val ambilightWarmthBias: Float = 0.25f,
    val ambilightSegmentEntities: String = DEFAULT_SEGMENT_ENTITIES,
    val ambilightParentEntity: String = "",
    val ambilightWholeEntities: String = "",
    val ambilightRoomProfile: String = "living_room",
    val ambilightLampsJson: String = "",
    val ambilightDynamicBrightness: Boolean = true,
    val ambilightNightMaxBrightness: Int = 45,
    val ambilightAutoTurnOnDark: Boolean = true,
    val ambilightAdaptiveLightingSwitch: String = "",
    val ambilightLayout: String = DEFAULT_LAYOUT,
    val ambilightMinIntervalMs: Int = 5000,
    val ambilightWholeMinIntervalMs: Int = 4500,
    val ambilightDeltaE: Float = 16f,
    val ambilightMergeDeltaE: Float = 8f,
    val ambilightDailyBudget: Int = 8000,
    val ambilightCaptureFps: Int = 3,
    val ambilightSmoothing: Float = 0.72f,
    val ambilightSaturationBoost: Float = 1.05f,
    val smartFeedRotateSeconds: Int = 30,
    val smartFeedInlineQr: Boolean = true,
    val uiTextScale: Float = 1.2f,
    val uiCompact: Boolean = true,
    val haSyncedEntities: String = "",
    val haPinnedEntities: String = "",
    val haHiddenEntities: String = "",
    val haExcludedPatterns: String = "",
    val haShowHidden: Boolean = false,
    val eyeCareEnabled: Boolean = false,
    val eyeCareProfile: String = "circadian_3stage",
    val eyeCareCinemaPauseUntilMin: Int = 0,
    val eyeCareBreakReminders: Boolean = false,
    val eyeCarePhoneLimitMin: Int = 60,
    val eyeCareTvLimitMin: Int = 120,
    val eyeCare202020Dot: Boolean = false,
    val eyeCareWindDown: Boolean = false,
    val eyeCareReadingComfort: Boolean = false,
    val eyeCareAutoBiasLight: Boolean = false,
    val eyeCareBiasBrightnessPct: Int = 15,
    val eyeCareBiasKelvin: Int = 2700,
    val pgvectorEnrichmentEnabled: Boolean = false,
) {
    fun segmentEntityList(): List<String> = ambilightSegmentEntities
        .split(',')
        .map { it.trim() }
        .filter { it.isNotBlank() }

    fun wholeEntityList(): List<String> = ambilightWholeEntities
        .split(',')
        .map { it.trim() }
        .filter { it.isNotBlank() }

    fun getValue(key: String): Any? = when (key) {
        "ambilight_enabled" -> ambilightEnabled
        "ambilight_profile" -> ambilightProfile
        "ambilight_warmth_bias" -> ambilightWarmthBias
        "ambilight_segment_entities" -> ambilightSegmentEntities
        "ambilight_parent_entity" -> ambilightParentEntity
        "ambilight_whole_entities" -> ambilightWholeEntities
        "ambilight_room_profile" -> ambilightRoomProfile
        "ambilight_lamps_json" -> ambilightLampsJson
        "ambilight_dynamic_brightness" -> ambilightDynamicBrightness
        "ambilight_night_max_brightness" -> ambilightNightMaxBrightness
        "ambilight_auto_turn_on_dark" -> ambilightAutoTurnOnDark
        "ambilight_adaptive_lighting_switch" -> ambilightAdaptiveLightingSwitch
        "ambilight_layout" -> ambilightLayout
        "ambilight_min_interval_ms" -> ambilightMinIntervalMs
        "ambilight_whole_min_interval_ms" -> ambilightWholeMinIntervalMs
        "ambilight_delta_e" -> ambilightDeltaE
        "ambilight_merge_delta_e" -> ambilightMergeDeltaE
        "ambilight_daily_budget" -> ambilightDailyBudget
        "ambilight_capture_fps" -> ambilightCaptureFps
        "ambilight_smoothing" -> ambilightSmoothing
        "ambilight_saturation_boost" -> ambilightSaturationBoost
        "smart_feed_rotate_seconds" -> smartFeedRotateSeconds
        "smart_feed_inline_qr" -> smartFeedInlineQr
        "ui_text_scale" -> uiTextScale
        "ui_compact" -> uiCompact
        "ha_synced_entities" -> haSyncedEntities
        "ha_pinned_entities" -> haPinnedEntities
        "ha_hidden_entities" -> haHiddenEntities
        "ha_excluded_patterns" -> haExcludedPatterns
        "ha_show_hidden" -> haShowHidden
        "eye_care_enabled" -> eyeCareEnabled
        "eye_care_profile" -> eyeCareProfile
        "eye_care_cinema_pause_until_min" -> eyeCareCinemaPauseUntilMin
        "eye_care_break_reminders" -> eyeCareBreakReminders
        "eye_care_phone_limit_min" -> eyeCarePhoneLimitMin
        "eye_care_tv_limit_min" -> eyeCareTvLimitMin
        "eye_care_202020_dot" -> eyeCare202020Dot
        "eye_care_wind_down" -> eyeCareWindDown
        "eye_care_reading_comfort" -> eyeCareReadingComfort
        "eye_care_auto_bias_light" -> eyeCareAutoBiasLight
        "eye_care_bias_brightness_pct" -> eyeCareBiasBrightnessPct
        "eye_care_bias_kelvin" -> eyeCareBiasKelvin
        "pgvector_enrichment_enabled" -> pgvectorEnrichmentEnabled
        else -> null
    }

    fun withParsed(key: String, value: ParsedSettingValue): TuningConfig = when (key) {
        "ambilight_enabled" -> copy(ambilightEnabled = (value as ParsedSettingValue.BoolVal).value)
        "ambilight_profile" -> copy(ambilightProfile = (value as ParsedSettingValue.StringVal).value)
        "ambilight_warmth_bias" -> copy(ambilightWarmthBias = (value as ParsedSettingValue.FloatVal).value)
        "ambilight_segment_entities" -> copy(ambilightSegmentEntities = (value as ParsedSettingValue.StringVal).value)
        "ambilight_parent_entity" -> copy(ambilightParentEntity = (value as ParsedSettingValue.StringVal).value)
        "ambilight_whole_entities" -> copy(ambilightWholeEntities = (value as ParsedSettingValue.StringVal).value)
        "ambilight_room_profile" -> copy(ambilightRoomProfile = (value as ParsedSettingValue.StringVal).value)
        "ambilight_lamps_json" -> copy(ambilightLampsJson = (value as ParsedSettingValue.StringVal).value)
        "ambilight_dynamic_brightness" -> copy(ambilightDynamicBrightness = (value as ParsedSettingValue.BoolVal).value)
        "ambilight_night_max_brightness" -> copy(ambilightNightMaxBrightness = (value as ParsedSettingValue.IntVal).value)
        "ambilight_auto_turn_on_dark" -> copy(ambilightAutoTurnOnDark = (value as ParsedSettingValue.BoolVal).value)
        "ambilight_adaptive_lighting_switch" -> copy(ambilightAdaptiveLightingSwitch = (value as ParsedSettingValue.StringVal).value)
        "ambilight_layout" -> copy(ambilightLayout = (value as ParsedSettingValue.StringVal).value)
        "ambilight_min_interval_ms" -> copy(ambilightMinIntervalMs = (value as ParsedSettingValue.IntVal).value)
        "ambilight_whole_min_interval_ms" -> copy(ambilightWholeMinIntervalMs = (value as ParsedSettingValue.IntVal).value)
        "ambilight_delta_e" -> copy(ambilightDeltaE = (value as ParsedSettingValue.FloatVal).value)
        "ambilight_merge_delta_e" -> copy(ambilightMergeDeltaE = (value as ParsedSettingValue.FloatVal).value)
        "ambilight_daily_budget" -> copy(ambilightDailyBudget = (value as ParsedSettingValue.IntVal).value)
        "ambilight_capture_fps" -> copy(ambilightCaptureFps = (value as ParsedSettingValue.IntVal).value)
        "ambilight_smoothing" -> copy(ambilightSmoothing = (value as ParsedSettingValue.FloatVal).value)
        "ambilight_saturation_boost" -> copy(ambilightSaturationBoost = (value as ParsedSettingValue.FloatVal).value)
        "smart_feed_rotate_seconds" -> copy(smartFeedRotateSeconds = (value as ParsedSettingValue.IntVal).value)
        "smart_feed_inline_qr" -> copy(smartFeedInlineQr = (value as ParsedSettingValue.BoolVal).value)
        "ui_text_scale" -> copy(uiTextScale = (value as ParsedSettingValue.FloatVal).value)
        "ui_compact" -> copy(uiCompact = (value as ParsedSettingValue.BoolVal).value)
        "ha_synced_entities" -> copy(haSyncedEntities = (value as ParsedSettingValue.StringVal).value)
        "ha_pinned_entities" -> copy(haPinnedEntities = (value as ParsedSettingValue.StringVal).value)
        "ha_hidden_entities" -> copy(haHiddenEntities = (value as ParsedSettingValue.StringVal).value)
        "ha_excluded_patterns" -> copy(haExcludedPatterns = (value as ParsedSettingValue.StringVal).value)
        "ha_show_hidden" -> copy(haShowHidden = (value as ParsedSettingValue.BoolVal).value)
        "eye_care_enabled" -> copy(eyeCareEnabled = (value as ParsedSettingValue.BoolVal).value)
        "eye_care_profile" -> copy(eyeCareProfile = (value as ParsedSettingValue.StringVal).value)
        "eye_care_cinema_pause_until_min" -> copy(eyeCareCinemaPauseUntilMin = (value as ParsedSettingValue.IntVal).value)
        "eye_care_break_reminders" -> copy(eyeCareBreakReminders = (value as ParsedSettingValue.BoolVal).value)
        "eye_care_phone_limit_min" -> copy(eyeCarePhoneLimitMin = (value as ParsedSettingValue.IntVal).value)
        "eye_care_tv_limit_min" -> copy(eyeCareTvLimitMin = (value as ParsedSettingValue.IntVal).value)
        "eye_care_202020_dot" -> copy(eyeCare202020Dot = (value as ParsedSettingValue.BoolVal).value)
        "eye_care_wind_down" -> copy(eyeCareWindDown = (value as ParsedSettingValue.BoolVal).value)
        "eye_care_reading_comfort" -> copy(eyeCareReadingComfort = (value as ParsedSettingValue.BoolVal).value)
        "eye_care_auto_bias_light" -> copy(eyeCareAutoBiasLight = (value as ParsedSettingValue.BoolVal).value)
        "eye_care_bias_brightness_pct" -> copy(eyeCareBiasBrightnessPct = (value as ParsedSettingValue.IntVal).value)
        "eye_care_bias_kelvin" -> copy(eyeCareBiasKelvin = (value as ParsedSettingValue.IntVal).value)
        "pgvector_enrichment_enabled" -> copy(pgvectorEnrichmentEnabled = (value as ParsedSettingValue.BoolVal).value)
        else -> this
    }

    companion object {
        const val DEFAULT_SEGMENT_ENTITIES: String = ""
        const val DEFAULT_LAYOUT = "start=bottom_left,dir=cw,left=3,top=5,right=3,bottom=0"

        val SPECS: List<SettingSpec> = listOf(
            SettingSpec("ambilight_enabled", SettingType.Bool, "false", description = "Enable screen-to-HA ambilight sync"),
            SettingSpec("ambilight_profile", SettingType.Enum, "calm", enumValues = listOf("calm", "cinema", "dynamic"), description = "Ambilight pacing profile (calm|cinema|dynamic)"),
            SettingSpec("ambilight_warmth_bias", SettingType.Float, "0.25", 0.0, 0.5, description = "Warm white-balance correction for RGB LED strips"),
            SettingSpec("ambilight_segment_entities", SettingType.String, DEFAULT_SEGMENT_ENTITIES, description = "Comma-separated HA segment light entities (empty = whole-strip mode)"),
            SettingSpec("ambilight_parent_entity", SettingType.String, "", description = "Fallback whole-strip HA light entity"),
            SettingSpec("ambilight_whole_entities", SettingType.String, "", description = "Comma-separated dominant-color HA lights"),
            SettingSpec("ambilight_room_profile", SettingType.Enum, "living_room", enumValues = listOf("living_room", "bedroom", "wohnzimmer", "schlafzimmer", "custom"), description = "Spatial room lighting preset"),
            SettingSpec("ambilight_lamps_json", SettingType.String, "", description = "JSON array of spatial lamp configs (empty = use room preset)"),
            SettingSpec("ambilight_dynamic_brightness", SettingType.Bool, "true", description = "Scale lamp brightness dynamically from zone luminance"),
            SettingSpec("ambilight_night_max_brightness", SettingType.Int, "45", 15.0, 100.0, description = "Night/sleep ceiling brightness (%) while honoring lamp min"),
            SettingSpec("ambilight_auto_turn_on_dark", SettingType.Bool, "true", description = "Turn on configured room lamps automatically when dark on sync start"),
            SettingSpec("ambilight_adaptive_lighting_switch", SettingType.String, "", description = "Override Adaptive Lighting switch (empty = auto per room)"),
            SettingSpec("ambilight_layout", SettingType.String, DEFAULT_LAYOUT, description = "Segment edge layout mapping"),
            SettingSpec("ambilight_min_interval_ms", SettingType.Int, "5000", 1000.0, 60000.0, description = "Minimum interval between segment updates"),
            SettingSpec("ambilight_whole_min_interval_ms", SettingType.Int, "4500", 500.0, 60000.0, description = "Minimum interval between whole-light updates"),
            SettingSpec("ambilight_delta_e", SettingType.Float, "16.0", 1.0, 60.0, description = "Delta-E threshold to trigger color update"),
            SettingSpec("ambilight_merge_delta_e", SettingType.Float, "8.0", 0.0, 40.0, description = "Merge adjacent segments closer than Delta-E"),
            SettingSpec("ambilight_daily_budget", SettingType.Int, "8000", 0.0, 100000.0, description = "Daily HA segment command budget"),
            SettingSpec("ambilight_capture_fps", SettingType.Int, "3", 1.0, 15.0, description = "Screen capture analysis rate (fps)"),
            SettingSpec("ambilight_smoothing", SettingType.Float, "0.72", 0.0, 0.95, description = "EMA smoothing factor (0=instant, 0.95=slow)"),
            SettingSpec("ambilight_saturation_boost", SettingType.Float, "1.05", 0.5, 2.0, description = "Color saturation multiplier"),
            SettingSpec("smart_feed_rotate_seconds", SettingType.Int, "30", 0.0, 120.0, description = "Smart Feed hero auto-rotate interval (0=off)"),
            SettingSpec("smart_feed_inline_qr", SettingType.Bool, "true", description = "Show inline QR code inside Smart Feed hero"),
            SettingSpec("ui_text_scale", SettingType.Float, "1.2", 0.8, 1.6, description = "Global UI font scale multiplier"),
            SettingSpec("ui_compact", SettingType.Bool, "true", description = "Use compact TV layout spacing and tiles"),
            SettingSpec("ha_synced_entities", SettingType.String, "", description = "Comma-separated curated HA entity allowlist for TV dashboard"),
            SettingSpec("ha_pinned_entities", SettingType.String, "", description = "Comma-separated HA entities pinned to top of dashboard"),
            SettingSpec("ha_hidden_entities", SettingType.String, "", description = "Comma-separated HA entities hidden from TV dashboard"),
            SettingSpec("ha_excluded_patterns", SettingType.String, "", description = "Comma-separated HA entity IDs or glob patterns (*, ?) excluded across launcher & search"),
            SettingSpec("ha_show_hidden", SettingType.Bool, "false", description = "Show hidden HA entities and Hidden filter chip"),
            SettingSpec("eye_care_enabled", SettingType.Bool, "false", description = "Opt-in circadian eye-care blue-light filter"),
            SettingSpec("eye_care_profile", SettingType.Enum, "circadian_3stage", enumValues = listOf("circadian_3stage", "fixed_evening", "all_day_mild"), description = "Eye-care circadian profile"),
            SettingSpec("eye_care_cinema_pause_until_min", SettingType.Int, "0", 0.0, 2_000_000_000.0, description = "Epoch minute until 2h cinema pause ends (0=inactive)"),
            SettingSpec("eye_care_break_reminders", SettingType.Bool, "false", description = "Opt-in context-aware screen-break reminders"),
            SettingSpec("eye_care_phone_limit_min", SettingType.Int, "45", 20.0, 180.0, description = "Phone continuous usage break threshold (minutes)"),
            SettingSpec("eye_care_tv_limit_min", SettingType.Int, "90", 30.0, 240.0, description = "TV continuous usage break threshold (minutes)"),
            SettingSpec("eye_care_202020_dot", SettingType.Bool, "false", description = "Opt-in wordless 6dp 20-20-20 corner dot"),
            SettingSpec("eye_care_wind_down", SettingType.Bool, "false", description = "Opt-in 23:30 late-night wind-down desaturation/grayscale"),
            SettingSpec("eye_care_reading_comfort", SettingType.Bool, "false", description = "Opt-in +10% evening reading comfort scale after 21:30"),
            SettingSpec("eye_care_auto_bias_light", SettingType.Bool, "false", description = "Opt-in dark-room warm TV bias light via HA with snapshot restore"),
            SettingSpec("eye_care_bias_brightness_pct", SettingType.Int, "15", 5.0, 60.0, description = "TV bias light brightness (%)"),
            SettingSpec("eye_care_bias_kelvin", SettingType.Int, "2700", 2000.0, 4000.0, description = "TV bias light warm color temperature (Kelvin)"),
            SettingSpec("pgvector_enrichment_enabled", SettingType.Bool, "false", description = "Opt-in distilled launcher insights sync to Hermes PG18 pgvector"),
        )

        private val byKey: Map<String, SettingSpec> = SPECS.associateBy { it.key }
        fun specFor(key: String): SettingSpec? = byKey[key]
    }
}

class TuningConfigStore(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<TuningConfig> = _state.asStateFlow()
    val current: TuningConfig get() = _state.value

    private fun load(): TuningConfig {
        var cfg = TuningConfig()
        for (spec in TuningConfig.SPECS) {
            val raw = prefs.getString(spec.key, null) ?: continue
            val parsed = SettingParser.parse(spec, raw).getOrNull() ?: continue
            cfg = cfg.withParsed(spec.key, parsed)
        }
        return cfg
    }

    fun update(transform: (TuningConfig) -> TuningConfig) {
        val next = transform(_state.value)
        val editor = prefs.edit()
        for (spec in TuningConfig.SPECS) {
            val value = next.getValue(spec.key)?.toString() ?: continue
            editor.putString(spec.key, value)
        }
        editor.apply()
        _state.value = next
    }

    fun setByKey(key: String, rawValue: String): Result<Any?> {
        val spec = TuningConfig.specFor(key)
            ?: return Result.failure(IllegalArgumentException("Unknown tuning setting '$key'"))
        return SettingParser.parse(spec, rawValue).map { parsed ->
            val next = _state.value.withParsed(key, parsed)
            prefs.edit().putString(key, rawValue.trim()).apply()
            _state.value = next
            next.getValue(key)
        }
    }

    fun resetByKey(key: String): Result<Any?> {
        val spec = TuningConfig.specFor(key)
            ?: return Result.failure(IllegalArgumentException("Unknown tuning setting '$key'"))
        return setByKey(key, spec.defaultValue)
    }

    fun getRedacted(key: String): Any? = _state.value.getValue(key)

    fun listSpecsWithValues(): JSONArray = JSONArray().apply {
        val cur = _state.value
        for (spec in TuningConfig.SPECS) {
            put(spec.toJson(cur.getValue(spec.key)))
        }
    }

    companion object {
        const val PREFS_NAME = "faserf_tuning"
    }
}
