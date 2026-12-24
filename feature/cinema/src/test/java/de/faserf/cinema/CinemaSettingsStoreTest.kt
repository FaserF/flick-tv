package de.faserf.cinema

import android.content.SharedPreferences
import de.faserf.cinema.engine.mpv.DolbyVisionConversion
import de.faserf.cinema.engine.mpv.HdrToSdr
import de.faserf.cinema.state.CinemaSettingsStore
import de.faserf.cinemaproto.settings.DeinterlaceMode
import de.faserf.cinemaproto.settings.DolbyVisionP7Mode
import de.faserf.cinemaproto.settings.HwDecodeMode
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.cinemaproto.settings.TrackMemoryEntry
import de.faserf.cinemaproto.settings.TrackMemoryScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaSettingsStoreTest {
    @Test
    fun roundTripsSettingsAndTrackMemoryViaJson() {
        val store = CinemaSettingsStore(InMemoryPrefs())
        store.update {
            it.copy(
                dolbyVisionP7Mode = DolbyVisionP7Mode.CONVERT_TO_P81,
                shaderPreset = ShaderPreset.ANIME4K_HQ,
                maxVolumePercent = 180,
                hdmiSwitchDelayMs = 2000,
                subtitleRenderScale = 0.75,
                trackMemoryScope = TrackMemoryScope.PER_SERIES,
            )
        }
        store.setAmbientLightingEnabled(true)
        store.setDebugLoggingEnabled(true)
        store.setTrailerBackendOverride("smarttube")
        store.rememberTrackSelection(
            serverId = "srv-1",
            itemId = "ep-1",
            seriesId = "show-1",
            entry = TrackMemoryEntry(audioStreamIndex = 2, subtitleStreamIndex = 5, playbackSpeed = 1.25),
        )

        val exported = store.exportAllJson()
        val restored = CinemaSettingsStore(InMemoryPrefs())
        val importResult = restored.importAllJson(exported)

        assertTrue(importResult.isSuccess)
        assertEquals(DolbyVisionP7Mode.CONVERT_TO_P81, restored.current.dolbyVisionP7Mode)
        assertEquals(ShaderPreset.ANIME4K_HQ, restored.current.shaderPreset)
        assertEquals(180, restored.current.maxVolumePercent)
        assertTrue(restored.ambientLightingEnabled.value)
        assertTrue(restored.debugLoggingEnabled.value)
        assertEquals("smarttube", restored.trailerBackendOverride.value)

        val resolved = restored.resolveTrackSelection("srv-1", "ep-9", "show-1")
        assertEquals(2, resolved?.audioStreamIndex)
        assertEquals(5, resolved?.subtitleStreamIndex)
        assertEquals(1.25, resolved?.playbackSpeed ?: 0.0, 0.001)
    }

    @Test
    fun mapsSettingsSafelyIntoEngineConfig() {
        val store = CinemaSettingsStore(InMemoryPrefs())
        store.update {
            it.copy(
                dolbyVisionEnabled = true,
                dolbyVisionP7Mode = DolbyVisionP7Mode.FORCE_HDR10,
                hdrToSdrToneMapping = true,
                hwDecodeMode = HwDecodeMode.MEDIACODEC_COPY,
                deinterlaceMode = DeinterlaceMode.ON,
                bufferDurationSeconds = 60,
                bufferMaxSizeMb = 256,
                centerChannelBoostDb = 4.5,
                hdmiSwitchDelayMs = 15_000,
                subtitleRenderScale = 1.8,
                maxVolumePercent = 250,
            )
        }
        val cfg = store.toEngineConfig()
        assertEquals(true, cfg.hdrEnabled)
        assertEquals(HdrToSdr.PLAYER, cfg.hdrToSdrConversion)
        assertEquals(false, cfg.disableDolbyVision)
        assertEquals(DolbyVisionConversion.STRIP_TO_BASE_LAYER, cfg.dolbyVisionConversion)
        assertEquals("mediacodec-copy", cfg.hwDecodeMode)
        assertEquals("yes", cfg.deinterlaceMode)
        assertEquals(60, cfg.bufferDurationSeconds)
        assertEquals(256, cfg.bufferMaxSizeMb)
        assertEquals(4.5, cfg.centerChannelBoostDb, 0.001)
        assertEquals(10, cfg.displaySwitchDelaySeconds)
        assertEquals(1.0, cfg.subtitleRenderScale, 0.001)
        assertEquals(200, cfg.maxVolume)
    }

    private class InMemoryPrefs : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()
        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            data[key] as? MutableSet<String> ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = EditorImpl(data)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        private class EditorImpl(private val target: MutableMap<String, Any?>) : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private var clearAll = false
            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clearAll) target.clear()
                pending.forEach { (k, v) -> if (v == null) target.remove(k) else target[k] = v }
                pending.clear()
                clearAll = false
            }
        }
    }
}
