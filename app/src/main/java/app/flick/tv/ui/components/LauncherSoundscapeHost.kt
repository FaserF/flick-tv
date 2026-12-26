// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ui.components

import android.content.Context
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.LauncherSoundscapeConfig
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsTone
import de.faserf.settingsui.sound.LauncherSoundConfig
import de.faserf.settingsui.sound.LauncherSoundSurface
import de.faserf.settingsui.sound.LauncherSoundscapeEngine
import de.faserf.settingsui.sound.SoundCue
import de.faserf.settingsui.sound.SoundscapeProfile

/**
 * Process-scoped bridge wrapping [LauncherSoundscapeEngine], synced strictly to [EcosystemConfigStore].
 * Plays subtle synthesized chimes ONLY on [LauncherSoundSurface.LAUNCHER_HOME] and
 * [LauncherSoundSurface.LAUNCHER_SETTINGS] — strictly silent in media/cinema/music/other apps.
 */
object LauncherSoundscapeHost {
    @Volatile
    private var cached: LauncherSoundscapeEngine? = null

    fun engine(context: Context): LauncherSoundscapeEngine =
        cached ?: synchronized(this) {
            cached ?: LauncherSoundscapeEngine.createAndroid(
                context = context.applicationContext,
                initialConfig = toSoundConfig(EcosystemConfigStore.get(context.applicationContext).current),
            ).also { cached = it }
        }

    fun syncFromConfig(context: Context, cfg: FaserfRuntimeConfig): LauncherSoundscapeEngine {
        val eng = engine(context)
        eng.updateConfig(toSoundConfig(cfg))
        return eng
    }

    fun play(context: Context, cue: SoundCue, surface: LauncherSoundSurface): Boolean {
        if (!de.faserf.common.minios.MiniOsProviderBridge.isPluginActive("soundscapes")) return false
        return engine(context).play(cue, surface)
    }

    fun preview(context: Context, profileId: String, volumePct: Int) {
        engine(context).preview(SoundscapeProfile.fromId(profileId), volumePct.coerceIn(10, 100))
    }

    fun surfaceForOverlay(overlay: app.flick.tv.EcosystemOverlay): LauncherSoundSurface = when (overlay) {
        app.flick.tv.EcosystemOverlay.None -> LauncherSoundSurface.LAUNCHER_HOME
        is app.flick.tv.EcosystemOverlay.LauncherSettings,
        app.flick.tv.EcosystemOverlay.WallpaperAndStyle,
        app.flick.tv.EcosystemOverlay.SetupWizard,
        -> LauncherSoundSurface.LAUNCHER_SETTINGS
        is app.flick.tv.EcosystemOverlay.Cinema -> LauncherSoundSurface.CINEMA_PLAYER
        app.flick.tv.EcosystemOverlay.Music -> LauncherSoundSurface.MUSIC_PLAYER
        is app.flick.tv.EcosystemOverlay.Media,
        app.flick.tv.EcosystemOverlay.MediaHub,
        is app.flick.tv.EcosystemOverlay.Video,
        is app.flick.tv.EcosystemOverlay.Shorts,
        -> LauncherSoundSurface.IN_APP_MEDIA
        else -> LauncherSoundSurface.BACKGROUND
    }

    fun toSoundConfig(cfg: FaserfRuntimeConfig): LauncherSoundConfig = LauncherSoundConfig(
        enabled = cfg.launcherSoundscapesEnabled,
        profile = SoundscapeProfile.fromId(LauncherSoundscapeConfig.normalizeProfile(cfg.launcherSoundscapeProfile)),
        volumePct = LauncherSoundscapeConfig.normalizeVolumePct(cfg.launcherSoundscapeVolumePct),
    )

    internal fun buildSettingsGroup(
        configStore: EcosystemConfigStore,
        soundscapeEngine: LauncherSoundscapeEngine,
    ): SettingsCardGroup {
        val cfg = configStore.current
        val normalizedProfile = LauncherSoundscapeConfig.normalizeProfile(cfg.launcherSoundscapeProfile)
        return SettingsCardGroup(
            id = "launcher_soundscapes",
            title = "Launcher Soundscapes",
            entries = listOf(
                SettingsEntry.Toggle(
                    id = "launcher_soundscapes_enabled",
                    title = "Calming Launcher Soundscapes",
                    summary = "Subtle synthesized chimes on Home & Settings only — silent in media/apps",
                    iconKey = "tune",
                    iconTint = SettingsTone.TEAL,
                    checked = cfg.launcherSoundscapesEnabled,
                    keywords = listOf("sound", "soundscape", "chime", "marimba", "raindrop", "zen", "audio"),
                    onCheckedChange = { enabled ->
                        configStore.update { it.copy(launcherSoundscapesEnabled = enabled) }
                        val next = configStore.current
                        soundscapeEngine.updateConfig(toSoundConfig(next))
                        if (enabled) soundscapeEngine.play(SoundCue.TOGGLE_CHIME, LauncherSoundSurface.LAUNCHER_SETTINGS)
                    },
                ),
                SettingsEntry.SingleChoice(
                    id = "launcher_soundscape_profile",
                    title = "Soundscape Profile",
                    summary = SoundscapeProfile.fromId(normalizedProfile).subtitle,
                    iconKey = "music",
                    iconTint = SettingsTone.PURPLE,
                    selectedId = normalizedProfile,
                    keywords = listOf("marimba", "raindrop", "glass", "zen", "chime", "rosewood", "felt"),
                    options = listOf(
                        SettingsChoiceOption(
                            SoundscapeProfile.WARM_FELT_MARIMBA.id,
                            "Warm Felt & Rosewood Marimba",
                            SoundscapeProfile.WARM_FELT_MARIMBA.subtitle,
                        ),
                        SettingsChoiceOption(
                            SoundscapeProfile.PENTATONIC_RAINDROP_GLASS.id,
                            "Pentatonic Raindrop Glass",
                            SoundscapeProfile.PENTATONIC_RAINDROP_GLASS.subtitle,
                        ),
                        SettingsChoiceOption(
                            SoundscapeProfile.VELVET_AIR_ZEN_CHIME.id,
                            "Velvet Air & Zen Chime",
                            SoundscapeProfile.VELVET_AIR_ZEN_CHIME.subtitle,
                        ),
                    ),
                    onSelect = { profileId ->
                        configStore.update { it.copy(launcherSoundscapeProfile = profileId) }
                        val next = configStore.current
                        soundscapeEngine.updateConfig(toSoundConfig(next))
                        soundscapeEngine.preview(
                            SoundscapeProfile.fromId(profileId),
                            LauncherSoundscapeConfig.normalizeVolumePct(next.launcherSoundscapeVolumePct),
                        )
                    },
                ),
                SettingsEntry.SliderStep(
                    id = "launcher_soundscape_volume_pct",
                    title = "Soundscape Volume",
                    summary = "Subtle acoustic level (10–100%)",
                    iconKey = "tune",
                    value = cfg.launcherSoundscapeVolumePct.coerceIn(10, 100).toFloat(),
                    valueRange = 10f..100f,
                    steps = 8,
                    valueFormatter = { "${it.toInt()}%" },
                    onValueChange = { v ->
                        val pct = v.toInt().coerceIn(10, 100)
                        configStore.update { it.copy(launcherSoundscapeVolumePct = pct) }
                        soundscapeEngine.updateConfig(toSoundConfig(configStore.current))
                    },
                ),
            ),
        )
    }
}
