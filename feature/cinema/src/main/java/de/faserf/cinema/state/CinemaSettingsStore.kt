package de.faserf.cinema.state

import android.content.Context
import android.content.SharedPreferences
import de.faserf.cinema.engine.CinemaEngineConfig
import de.faserf.cinema.engine.mpv.Anime4kMode
import de.faserf.cinema.engine.mpv.Anime4kQuality
import de.faserf.cinema.engine.mpv.ArtCnnModel
import de.faserf.cinema.engine.mpv.ArtCnnVariant
import de.faserf.cinema.engine.mpv.DolbyVisionConversion
import de.faserf.cinema.engine.mpv.HdrToSdr
import de.faserf.cinema.engine.mpv.ShaderPreset as EngineShaderPreset
import de.faserf.cinemaproto.settings.CinemaSettings
import de.faserf.cinemaproto.settings.DolbyVisionP7Mode
import de.faserf.cinemaproto.settings.ScopedTrackMemoryStore
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.cinemaproto.settings.TrackMemoryEntry
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Persists all V3 [CinemaSettings] (~49 fields including ambient glow, sleep timer default,
 * video trailer backend override, and debug logging), [ScopedTrackMemoryStore], and JSON import/export.
 */
class CinemaSettingsStore(
    private val prefs: SharedPreferences,
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
    )

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<CinemaSettings> = _settings.asStateFlow()

    private val _ambientLightingEnabled = MutableStateFlow(prefs.getBoolean(KEY_AMBIENT_GLOW, false))
    val ambientLightingEnabled: StateFlow<Boolean> = _ambientLightingEnabled.asStateFlow()

    private val _debugLoggingEnabled = MutableStateFlow(prefs.getBoolean(KEY_DEBUG_LOGGING, false))
    val debugLoggingEnabled: StateFlow<Boolean> = _debugLoggingEnabled.asStateFlow()

    private val _trailerBackendOverride = MutableStateFlow(
        prefs.getString(KEY_TRAILER_BACKEND, "auto").orEmpty().ifBlank { "auto" },
    )
    val trailerBackendOverride: StateFlow<String> = _trailerBackendOverride.asStateFlow()

    val trackMemory: ScopedTrackMemoryStore = loadTrackMemory()

    val current: CinemaSettings get() = _settings.value

    fun update(transform: (CinemaSettings) -> CinemaSettings) {
        val next = transform(_settings.value).normalized()
        _settings.value = next
        prefs.edit().putString(KEY_SETTINGS_JSON, next.exportJson(0)).apply()
    }

    fun setAmbientLightingEnabled(enabled: Boolean) {
        _ambientLightingEnabled.value = enabled
        prefs.edit().putBoolean(KEY_AMBIENT_GLOW, enabled).apply()
    }

    fun setDebugLoggingEnabled(enabled: Boolean) {
        _debugLoggingEnabled.value = enabled
        prefs.edit().putBoolean(KEY_DEBUG_LOGGING, enabled).apply()
    }

    fun setTrailerBackendOverride(tierOrPkg: String) {
        val clean = tierOrPkg.trim().ifBlank { "auto" }
        _trailerBackendOverride.value = clean
        prefs.edit().putString(KEY_TRAILER_BACKEND, clean).apply()
    }

    fun rememberTrackSelection(serverId: String, itemId: String, seriesId: String?, entry: TrackMemoryEntry) {
        trackMemory.remember(current.trackMemoryScope, serverId, itemId, seriesId, entry)
        persistTrackMemory()
    }

    fun resolveTrackSelection(serverId: String, itemId: String, seriesId: String?): TrackMemoryEntry? =
        trackMemory.resolve(current.trackMemoryScope, serverId, itemId, seriesId)

    fun exportAllJson(indent: Int = 2): String = JSONObject().apply {
        put("schemaVersion", SCHEMA_VERSION)
        put("settings", _settings.value.toJson())
        put("ambientLightingEnabled", _ambientLightingEnabled.value)
        put("debugLoggingEnabled", _debugLoggingEnabled.value)
        put("trailerBackendOverride", _trailerBackendOverride.value)
        put("trackMemory", JSONObject(trackMemory.toJsonString(0)))
    }.toString(indent)

    fun importAllJson(raw: String): Result<CinemaSettings> = runCatching {
        val root = JSONObject(raw)
        val settingsObj = root.optJSONObject("settings") ?: root
        val imported = CinemaSettings.fromJson(settingsObj).normalized()
        _settings.value = imported
        if (root.has("ambientLightingEnabled")) {
            setAmbientLightingEnabled(root.optBoolean("ambientLightingEnabled", false))
        }
        if (root.has("debugLoggingEnabled")) {
            setDebugLoggingEnabled(root.optBoolean("debugLoggingEnabled", false))
        }
        if (root.has("trailerBackendOverride")) {
            setTrailerBackendOverride(root.optString("trailerBackendOverride", "auto"))
        }
        root.optJSONObject("trackMemory")?.let { memObj ->
            val parsed = ScopedTrackMemoryStore.fromJsonString(memObj.toString())
            trackMemory.clear()
            parsed.snapshot().forEach { (key, value) ->
                val parts = key.split(':')
                if (parts.size >= 3) {
                    val scope = if (parts[0] == "series") {
                        de.faserf.cinemaproto.settings.TrackMemoryScope.PER_SERIES
                    } else {
                        de.faserf.cinemaproto.settings.TrackMemoryScope.PER_ITEM
                    }
                    val series = if (parts[0] == "series") parts[2] else null
                    val item = parts[2]
                    trackMemory.remember(scope, parts[1], item, series, value)
                }
            }
            persistTrackMemory()
        }
        prefs.edit().putString(KEY_SETTINGS_JSON, imported.exportJson(0)).apply()
        imported
    }.onFailure {
        FaserfLogger.w(TAG, "Failed to import Cinema settings JSON", it)
    }

    fun reloadFromPrefs() {
        _settings.value = loadSettings()
        _ambientLightingEnabled.value = prefs.getBoolean(KEY_AMBIENT_GLOW, false)
        _debugLoggingEnabled.value = prefs.getBoolean(KEY_DEBUG_LOGGING, false)
        _trailerBackendOverride.value = prefs.getString(KEY_TRAILER_BACKEND, "auto").orEmpty().ifBlank { "auto" }
    }

    fun applySnapshotJson(raw: String) {
        runCatching { CinemaSettings.importJson(raw).normalized() }
            .onSuccess { _settings.value = it }
            .onFailure { FaserfLogger.w(TAG, "Failed applying CinemaSettings snapshot", it) }
    }

    fun toEngineConfig(): CinemaEngineConfig = mapToEngineConfig(
        settings = _settings.value,
        ambientLightingEnabled = _ambientLightingEnabled.value,
        debugLoggingEnabled = _debugLoggingEnabled.value,
    )

    private fun loadSettings(): CinemaSettings {
        val raw = prefs.getString(KEY_SETTINGS_JSON, null) ?: return CinemaSettings()
        return runCatching { CinemaSettings.importJson(raw).normalized() }
            .onFailure { FaserfLogger.w(TAG, "Failed to load CinemaSettings; using defaults", it) }
            .getOrDefault(CinemaSettings())
    }

    private fun loadTrackMemory(): ScopedTrackMemoryStore {
        val raw = prefs.getString(KEY_TRACK_MEMORY_JSON, null) ?: return ScopedTrackMemoryStore()
        return runCatching { ScopedTrackMemoryStore.fromJsonString(raw) }
            .onFailure { FaserfLogger.w(TAG, "Failed to load track memory; resetting", it) }
            .getOrDefault(ScopedTrackMemoryStore())
    }

    private fun persistTrackMemory() {
        prefs.edit().putString(KEY_TRACK_MEMORY_JSON, trackMemory.toJsonString(0)).apply()
    }

    companion object {
        private const val TAG = "CinemaSettingsStore"
        private const val SCHEMA_VERSION = 1
        private const val PREFS_NAME = "cinema_settings_store"
        private const val KEY_SETTINGS_JSON = "settings_json"
        private const val KEY_TRACK_MEMORY_JSON = "track_memory_json"
        private const val KEY_AMBIENT_GLOW = "ambient_glow_enabled"
        private const val KEY_DEBUG_LOGGING = "debug_logging_enabled"
        private const val KEY_TRAILER_BACKEND = "trailer_backend_override"

        fun mapToEngineConfig(
            settings: CinemaSettings,
            ambientLightingEnabled: Boolean = false,
            debugLoggingEnabled: Boolean = false,
        ): CinemaEngineConfig = CinemaEngineConfig(
            hdrEnabled = true,
            disableDolbyVision = !settings.dolbyVisionEnabled,
            dolbyVisionConversion = when (settings.dolbyVisionP7Mode) {
                DolbyVisionP7Mode.AUTO -> DolbyVisionConversion.AUTO
                DolbyVisionP7Mode.CONVERT_TO_P81 -> DolbyVisionConversion.CONVERT_TO_81
                DolbyVisionP7Mode.FORCE_HDR10 -> DolbyVisionConversion.STRIP_TO_BASE_LAYER
                DolbyVisionP7Mode.PASSTHROUGH -> DolbyVisionConversion.NATIVE
            },
            hdrToSdrConversion = if (settings.hdrToSdrToneMapping) HdrToSdr.PLAYER else HdrToSdr.AUTO,
            matchFrameRate = settings.autoFrameRate,
            matchResolution = settings.matchDisplayResolution,
            matchDynamicRange = settings.dolbyVisionEnabled,
            displaySwitchDelaySeconds = (settings.hdmiSwitchDelayMs / 1000).coerceIn(0, 10),
            audioPassthrough = settings.audioPassthroughEnabled,
            maxVolume = settings.maxVolumePercent.coerceIn(100, 200),
            subtitleRenderScale = settings.subtitleRenderScale.coerceIn(0.25, 1.0),
            shaderPreset = when (settings.shaderPreset) {
                ShaderPreset.NONE, ShaderPreset.CUSTOM -> EngineShaderPreset.Off
                ShaderPreset.ANIME4K_FAST -> EngineShaderPreset.Anime4k(Anime4kQuality.FAST, Anime4kMode.A)
                ShaderPreset.ANIME4K_HQ -> EngineShaderPreset.Anime4k(Anime4kQuality.HQ, Anime4kMode.A)
                ShaderPreset.ARTCNN_C4F16 -> EngineShaderPreset.ArtCnn(ArtCnnModel.C4F16, ArtCnnVariant.NEUTRAL)
                ShaderPreset.NVSCALER -> EngineShaderPreset.NvScaler
            },
            ambientLightingEnabled = ambientLightingEnabled,
            hwDecodeMode = settings.hwDecodeMode.wireName,
            bufferDurationSeconds = settings.bufferDurationSeconds.coerceIn(5, 300),
            bufferMaxSizeMb = settings.bufferMaxSizeMb.coerceIn(16, 1024),
            deinterlaceMode = settings.deinterlaceMode.wireName,
            centerChannelBoostDb = settings.centerChannelBoostDb.coerceIn(0.0, 12.0),
            mpvConfigText = settings.mpvCustomConfig,
            debugLogging = debugLoggingEnabled,
        )
    }
}
