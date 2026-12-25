// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import de.faserf.cinemaproto.api.MusicBitratePreset
import de.faserf.cinemaproto.api.StreamQualityPreset
import de.faserf.cinemaproto.settings.AudioChannelLimit
import de.faserf.cinemaproto.settings.CinemaSettings
import de.faserf.cinemaproto.settings.DeinterlaceMode
import de.faserf.cinemaproto.settings.DolbyVisionP7Mode
import de.faserf.cinemaproto.settings.HwDecodeMode
import de.faserf.cinemaproto.settings.PlaybackEngine
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.cinemaproto.settings.SkipSegmentMode
import de.faserf.cinemaproto.settings.TrackMemoryScope
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsSection
import de.faserf.settingsui.SettingsTone

/**
 * Cinema playback, rendering, display/HDR, audio, quality & UX settings (~35 fields).
 * Subtitle settings live in [buildCinemaSubtitlesSection].
 */
internal fun buildCinemaSection(
    cinema: CinemaSettings,
    onUpdate: ((CinemaSettings) -> CinemaSettings) -> Unit,
    onOpenCinema: () -> Unit,
    onExportJson: () -> Unit,
    onImportJson: () -> Unit,
    onEditMpvConf: () -> Unit = {},
    libraryBadgeMappingSummary: String = "",
    onEditLibraryBadges: () -> Unit = {},
    mediaQualityEnabled: Boolean = true,
    onToggleMediaQuality: (Boolean) -> Unit = {},
    spatialAudioEnabled: Boolean = true,
    onToggleSpatialAudio: (Boolean) -> Unit = {},
    mediaQualityStatus: String = "TV 16 MQ / TV 11+ AFR",
    spatialAudioStatus: String = "IAMF / Spatializer / Atmos",
): SettingsSection {
    val engineGroup = SettingsCardGroup(
        id = "cinema_engine",
        title = "Engine & Rendering",
        entries = listOf(
            SettingsEntry.Action("open_cinema_hub", "Open Cinema", "Movies, series, Live TV EPG, Seerr requests & downloads", iconKey = "cinema", iconTint = SettingsTone.PRIMARY, onClick = onOpenCinema),
            SettingsEntry.SingleChoice(
                "cinema_engine_backend", "Playback Engine", selectedId = cinema.playbackEngine.wireName,
                options = listOf(
                    SettingsChoiceOption(PlaybackEngine.MPV.wireName, "Native mpv (Recommended)"),
                    SettingsChoiceOption(PlaybackEngine.PLATFORM_NATIVE.wireName, "Platform Media3"),
                    SettingsChoiceOption(PlaybackEngine.EXTERNAL.wireName, "External Player"),
                ),
                onSelect = { v -> onUpdate { it.copy(playbackEngine = PlaybackEngine.fromWire(v)) } },
            ),
            SettingsEntry.SingleChoice(
                "cinema_shader_preset", "GLSL Shader Preset", selectedId = cinema.shaderPreset.wireName,
                options = ShaderPreset.entries.map { SettingsChoiceOption(it.wireName, it.label) },
                onSelect = { v -> onUpdate { it.copy(shaderPreset = ShaderPreset.fromWire(v)) } },
            ),
            SettingsEntry.SingleChoice(
                "cinema_hw_decode", "Hardware Decoding", selectedId = cinema.hwDecodeMode.wireName,
                options = HwDecodeMode.entries.map { SettingsChoiceOption(it.wireName, it.wireName) },
                onSelect = { v -> onUpdate { it.copy(hwDecodeMode = HwDecodeMode.fromWire(v)) } },
            ),
            SettingsEntry.SliderStep(
                "cinema_buffer_secs", "Buffer Duration", value = cinema.bufferDurationSeconds.toFloat(), valueRange = 5f..300f, steps = 58,
                valueFormatter = { "${it.toInt()}s" },
                onValueChange = { v -> onUpdate { it.copy(bufferDurationSeconds = v.toInt()) } },
            ),
            SettingsEntry.SliderStep(
                "cinema_buffer_mb", "Buffer Size Limit", value = cinema.bufferMaxSizeMb.toFloat(), valueRange = 16f..1024f, steps = 31,
                valueFormatter = { "${it.toInt()} MB" },
                onValueChange = { v -> onUpdate { it.copy(bufferMaxSizeMb = v.toInt()) } },
            ),
            SettingsEntry.Toggle(id = "cinema_auto_pip", title = "Auto Picture-in-Picture", summary = "Enter PiP automatically when leaving playback", checked = cinema.autoPipOnLeave) { v -> onUpdate { it.copy(autoPipOnLeave = v) } },
            SettingsEntry.Toggle(id = "cinema_external_player", title = "Use External Player", summary = "Hand off playback to ${cinema.externalPlayerPackage.ifBlank { "chooser" }}", checked = cinema.useExternalPlayer) { v -> onUpdate { it.copy(useExternalPlayer = v) } },
            SettingsEntry.StatusPill(id = "cinema_ext_pkg", title = "External Player Package", summary = cinema.externalPlayerPackage.ifBlank { "System default" }, statusLabel = if (cinema.externalPlayerPackage.isBlank()) "Auto" else "Custom", tone = SettingsTone.INFO),
            SettingsEntry.Action("cinema_mpv_conf", "Custom mpv.conf", cinema.mpvCustomConfig.take(64).ifBlank { "Tap to edit custom mpv lines" }, iconKey = "settings", onClick = onEditMpvConf),
        ),
    )

    val displayGroup = SettingsCardGroup(
        id = "cinema_display",
        title = "Display, AFR & HDR",
        entries = listOf(
            SettingsEntry.Toggle(id = "cinema_afr", title = "Auto Frame Rate Matching", summary = "Seamless 23.976–60 Hz TV 11+ AFR via TvDisplayQualityBridge", checked = cinema.autoFrameRate) { v -> onUpdate { it.copy(autoFrameRate = v) } },
            SettingsEntry.Toggle(id = "cinema_mq_profile", title = "TV 16 MediaQualityManager Profile", summary = "Auto-select HDR/Cinema picture profile when available", checked = mediaQualityEnabled, onCheckedChange = onToggleMediaQuality),
            SettingsEntry.StatusPill(id = "cinema_mq_status", title = "Display Quality Engine", summary = "Active HDR & refresh-rate matching bridge", statusLabel = mediaQualityStatus, tone = SettingsTone.INFO),
            SettingsEntry.Toggle(id = "cinema_res_match", title = "Match Display Resolution", summary = "Match TV output resolution to source video", checked = cinema.matchDisplayResolution) { v -> onUpdate { it.copy(matchDisplayResolution = v) } },
            SettingsEntry.SliderStep(
                "cinema_hdmi_delay", "HDMI Switch Delay", value = cinema.hdmiSwitchDelayMs.toFloat(), valueRange = 0f..5000f, steps = 20,
                valueFormatter = { "${it.toInt()} ms" },
                onValueChange = { v -> onUpdate { it.copy(hdmiSwitchDelayMs = v.toInt()) } },
            ),
            SettingsEntry.Toggle(id = "cinema_dv_enabled", title = "Dolby Vision Support", summary = "Enable DV output when supported by display", checked = cinema.dolbyVisionEnabled) { v -> onUpdate { it.copy(dolbyVisionEnabled = v) } },
            SettingsEntry.SingleChoice(
                "cinema_dv_p7", "Dolby Vision Profile 7 Mode", selectedId = cinema.dolbyVisionP7Mode.wireName,
                options = DolbyVisionP7Mode.entries.map { SettingsChoiceOption(it.wireName, it.name.replace('_', ' ')) },
                onSelect = { v -> onUpdate { it.copy(dolbyVisionP7Mode = DolbyVisionP7Mode.fromWire(v)) } },
            ),
            SettingsEntry.Toggle(id = "cinema_hdr_sdr", title = "HDR to SDR Tone Mapping", summary = "Apply libplacebo tone mapping on SDR displays", checked = cinema.hdrToSdrToneMapping) { v -> onUpdate { it.copy(hdrToSdrToneMapping = v) } },
            SettingsEntry.SingleChoice(
                "cinema_deinterlace", "Deinterlace Mode", selectedId = cinema.deinterlaceMode.wireName,
                options = DeinterlaceMode.entries.map { SettingsChoiceOption(it.wireName, it.name) },
                onSelect = { v -> onUpdate { it.copy(deinterlaceMode = DeinterlaceMode.fromWire(v)) } },
            ),
            SettingsEntry.Toggle(id = "cinema_cutout", title = "Extend Into Display Cutout", summary = "Edge-to-edge video playback on cutout displays", checked = cinema.extendIntoDisplayCutout) { v -> onUpdate { it.copy(extendIntoDisplayCutout = v) } },
        ),
    )

    val audioGroup = SettingsCardGroup(
        id = "cinema_audio",
        title = "Audio & Passthrough",
        entries = listOf(
            SettingsEntry.Toggle(id = "cinema_passthrough", title = "HDMI Audio Passthrough", summary = "Bitstream TrueHD, DTS-HD, EAC3 & Atmos when supported", checked = cinema.audioPassthroughEnabled) { v -> onUpdate { it.copy(audioPassthroughEnabled = v) } },
            SettingsEntry.Toggle(id = "cinema_spatial_iamf", title = "IAMF / Eclipsa & Spatial Audio", summary = "Auto-negotiate TV 16 IAMF/Eclipsa, Spatializer, Atmos or DSP", checked = spatialAudioEnabled, onCheckedChange = onToggleSpatialAudio),
            SettingsEntry.StatusPill(id = "cinema_spatial_status", title = "Spatial Audio Tier", summary = "Active multichannel rendering pipeline", statusLabel = spatialAudioStatus, tone = SettingsTone.INFO),
            SettingsEntry.SingleChoice(
                "cinema_ch_limit", "Channel Limit", selectedId = cinema.audioChannelLimit.wireName,
                options = AudioChannelLimit.entries.map { SettingsChoiceOption(it.wireName, it.name.replace('_', ' ')) },
                onSelect = { v -> onUpdate { it.copy(audioChannelLimit = AudioChannelLimit.fromWire(v)) } },
            ),
            SettingsEntry.SliderStep(
                "cinema_center_boost", "Center Channel Boost", value = cinema.centerChannelBoostDb.toFloat(), valueRange = 0f..12f, steps = 24,
                valueFormatter = { "+%.1f dB".format(it) },
                onValueChange = { v -> onUpdate { it.copy(centerChannelBoostDb = v.toDouble()) } },
            ),
            SettingsEntry.Toggle(id = "cinema_downmix_norm", title = "Normalize Downmix", summary = "Prevent clipping when downmixing surround audio", checked = cinema.downmixNormalize) { v -> onUpdate { it.copy(downmixNormalize = v) } },
            SettingsEntry.SliderStep(
                "cinema_max_vol", "Max Volume Boost", value = cinema.maxVolumePercent.toFloat(), valueRange = 100f..200f, steps = 20,
                valueFormatter = { "${it.toInt()}%" },
                onValueChange = { v -> onUpdate { it.copy(maxVolumePercent = v.toInt()) } },
            ),
        ),
    )

    val qualityAndUxGroup = SettingsCardGroup(
        id = "cinema_quality_ux",
        title = "Streaming Quality & UX",
        entries = listOf(
            SettingsEntry.Toggle(id = "cinema_direct_play", title = "Prefer Direct Play", summary = "Avoid server transcoding whenever codec is supported", checked = cinema.preferDirectPlay) { v -> onUpdate { it.copy(preferDirectPlay = v) } },
            SettingsEntry.SingleChoice(
                "cinema_q_default", "Default Video Quality", selectedId = cinema.defaultQualityPreset.wireName,
                options = StreamQualityPreset.entries.map { SettingsChoiceOption(it.wireName, it.wireName) },
                onSelect = { v -> onUpdate { it.copy(defaultQualityPreset = StreamQualityPreset.fromWire(v)) } },
            ),
            SettingsEntry.SingleChoice(
                "cinema_q_cellular", "Cellular Video Quality", selectedId = cinema.cellularQualityPreset.wireName,
                options = StreamQualityPreset.entries.map { SettingsChoiceOption(it.wireName, it.wireName) },
                onSelect = { v -> onUpdate { it.copy(cellularQualityPreset = StreamQualityPreset.fromWire(v)) } },
            ),
            SettingsEntry.SingleChoice(
                "cinema_q_remote", "Remote Video Quality", selectedId = cinema.remoteQualityPreset.wireName,
                options = StreamQualityPreset.entries.map { SettingsChoiceOption(it.wireName, it.wireName) },
                onSelect = { v -> onUpdate { it.copy(remoteQualityPreset = StreamQualityPreset.fromWire(v)) } },
            ),
            SettingsEntry.SingleChoice(
                "cinema_music_q", "Music Bitrate (Wi-Fi/LAN)", selectedId = cinema.musicBitratePreset.wireName,
                options = MusicBitratePreset.entries.map { SettingsChoiceOption(it.wireName, it.wireName) },
                onSelect = { v -> onUpdate { it.copy(musicBitratePreset = MusicBitratePreset.fromWire(v)) } },
            ),
            SettingsEntry.SingleChoice(
                "cinema_music_cell_q", "Music Bitrate (Cellular)", selectedId = cinema.musicCellularBitratePreset.wireName,
                options = MusicBitratePreset.entries.map { SettingsChoiceOption(it.wireName, it.wireName) },
                onSelect = { v -> onUpdate { it.copy(musicCellularBitratePreset = MusicBitratePreset.fromWire(v)) } },
            ),
            SettingsEntry.SingleChoice(
                "cinema_skip_intro", "Skip Intro", selectedId = cinema.skipIntroMode.wireName,
                options = SkipSegmentMode.entries.map { SettingsChoiceOption(it.wireName, it.name.replace('_', ' ')) },
                onSelect = { v -> onUpdate { it.copy(skipIntroMode = SkipSegmentMode.fromWire(v)) } },
            ),
            SettingsEntry.SingleChoice(
                "cinema_skip_credits", "Skip Credits", selectedId = cinema.skipCreditsMode.wireName,
                options = SkipSegmentMode.entries.map { SettingsChoiceOption(it.wireName, it.name.replace('_', ' ')) },
                onSelect = { v -> onUpdate { it.copy(skipCreditsMode = SkipSegmentMode.fromWire(v)) } },
            ),
            SettingsEntry.Toggle(id = "cinema_autoplay_next", title = "Auto-Play Next Episode", summary = "Continue automatically at end of episode", checked = cinema.autoPlayNextEpisode) { v -> onUpdate { it.copy(autoPlayNextEpisode = v) } },
            SettingsEntry.SliderStep(
                "cinema_seek_fwd", "Seek Forward Step", value = cinema.seekForwardSeconds.toFloat(), valueRange = 5f..120f, steps = 23,
                valueFormatter = { "+${it.toInt()}s" },
                onValueChange = { v -> onUpdate { it.copy(seekForwardSeconds = v.toInt()) } },
            ),
            SettingsEntry.SliderStep(
                "cinema_seek_back", "Seek Backward Step", value = cinema.seekBackwardSeconds.toFloat(), valueRange = 5f..120f, steps = 23,
                valueFormatter = { "-${it.toInt()}s" },
                onValueChange = { v -> onUpdate { it.copy(seekBackwardSeconds = v.toInt()) } },
            ),
            SettingsEntry.Toggle(id = "cinema_double_tap", title = "Double-Tap Seek", summary = "Double-tap left/right edges on touch devices", checked = cinema.doubleTapSeekEnabled) { v -> onUpdate { it.copy(doubleTapSeekEnabled = v) } },
            SettingsEntry.Toggle(id = "cinema_touch_gestures", title = "Touch Brightness/Volume Gestures", summary = "Vertical edge swipe gestures on phone/tablet", checked = cinema.touchGesturesEnabled) { v -> onUpdate { it.copy(touchGesturesEnabled = v) } },
            SettingsEntry.SingleChoice(
                "cinema_track_memory", "Track Memory Scope", selectedId = cinema.trackMemoryScope.wireName,
                options = TrackMemoryScope.entries.map { SettingsChoiceOption(it.wireName, it.name.replace('_', ' ')) },
                onSelect = { v -> onUpdate { it.copy(trackMemoryScope = TrackMemoryScope.fromWire(v)) } },
            ),
            SettingsEntry.StatusPill(id = "cinema_audio_lang", title = "Preferred Audio Language", summary = cinema.audioPreferredLanguage.ifBlank { "Auto / original" }, statusLabel = if (cinema.audioPreferredLanguage.isBlank()) "Auto" else cinema.audioPreferredLanguage.uppercase(), tone = SettingsTone.INFO),
            SettingsEntry.Action(
                id = "cinema_library_badges",
                title = "Jellyfin Library Badge Mapping",
                summary = libraryBadgeMappingSummary.ifBlank { "Serien → Jellyfin · Filme → Jellyfin · others exact name" },
                iconKey = "cinema",
                iconTint = SettingsTone.INFO,
                onClick = onEditLibraryBadges,
            ),
            SettingsEntry.Action("cinema_export_json", "Export Cinema Settings (JSON)", "Copy full ~49-field configuration snapshot", iconKey = "backup", onClick = onExportJson),
            SettingsEntry.Action("cinema_import_json", "Import Cinema Settings (JSON)", "Apply saved configuration from clipboard", iconKey = "restore", onClick = onImportJson),
        ),
    )

    return SettingsSection(
        id = "section_cinema",
        title = "Cinema & Player",
        subtitle = "mpv engine, shaders, AFR/HDR, Dolby Vision, audio & quality",
        iconKey = "cinema",
        iconTint = SettingsTone.PRIMARY,
        order = 3,
        keywords = listOf("cinema", "mpv", "shader", "hdr", "dolby", "afr", "passthrough", "quality", "intro"),
        groups = listOf(engineGroup, displayGroup, audioGroup, qualityAndUxGroup),
    )
}
