// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import de.faserf.cinemaproto.settings.CinemaSettings
import de.faserf.cinemaproto.settings.SubtitleAnchor
import de.faserf.cinemaproto.settings.SubtitleAssOverride
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsSection
import de.faserf.settingsui.SettingsTone

/** Subtitle styling, ASS overrides, fractional render scale, colors, borders & margins. */
internal fun buildCinemaSubtitlesSection(
    cinema: CinemaSettings,
    onUpdate: ((CinemaSettings) -> CinemaSettings) -> Unit,
): SettingsSection {
    val textColors = listOf(
        SettingsChoiceOption("#FFFFFFFF", "White"),
        SettingsChoiceOption("#FFFFEB3B", "Yellow"),
        SettingsChoiceOption("#FF90CAF9", "Soft Blue"),
        SettingsChoiceOption("#FFE0E0E0", "Light Gray"),
    )
    val bgColors = listOf(
        SettingsChoiceOption("#00000000", "Transparent"),
        SettingsChoiceOption("#80000000", "50% Black"),
        SettingsChoiceOption("#CC000000", "80% Black"),
        SettingsChoiceOption("#FF000000", "Solid Black"),
    )
    val borderColors = listOf(
        SettingsChoiceOption("#FF000000", "Black"),
        SettingsChoiceOption("#FF1E293B", "Slate"),
        SettingsChoiceOption("#00000000", "None"),
    )

    return SettingsSection(
        id = "section_cinema_subtitles",
        title = "Subtitles",
        subtitle = "ASS override, render scale, font, colors, borders & anchor",
        iconKey = "text",
        iconTint = SettingsTone.TEAL,
        order = 4,
        keywords = listOf("subtitles", "ass", "ssa", "font", "scale", "margin", "anchor", "border"),
        groups = listOf(
            SettingsCardGroup(
                id = "subtitles_rendering",
                title = "Rendering & Scale",
                entries = listOf(
                    SettingsEntry.SingleChoice(
                        "sub_ass_override", "ASS/SSA Override Mode", selectedId = cinema.subtitleAssOverride.wireName,
                        options = SubtitleAssOverride.entries.map { SettingsChoiceOption(it.wireName, it.name) },
                        onSelect = { v -> onUpdate { it.copy(subtitleAssOverride = SubtitleAssOverride.fromWire(v)) } },
                    ),
                    SettingsEntry.SliderStep(
                        "sub_render_scale", "Subtitle Render Scale", value = cinema.subtitleRenderScale.toFloat().coerceIn(0.5f, 1.0f), valueRange = 0.5f..1.0f, steps = 10,
                        valueFormatter = { "%.2fx".format(it) },
                        onValueChange = { v -> onUpdate { it.copy(subtitleRenderScale = v.toDouble()) } },
                    ),
                    SettingsEntry.SliderStep(
                        "sub_font_size", "Font Size", value = cinema.subtitleFontSize.toFloat(), valueRange = 12f..96f, steps = 21,
                        valueFormatter = { "${it.toInt()} px" },
                        onValueChange = { v -> onUpdate { it.copy(subtitleFontSize = v.toInt()) } },
                    ),
                    SettingsEntry.StatusPill(id = "sub_lang", title = "Preferred Subtitle Language", summary = cinema.subtitlePreferredLanguage.ifBlank { "Auto / match profile" }, statusLabel = if (cinema.subtitlePreferredLanguage.isBlank()) "Auto" else cinema.subtitlePreferredLanguage.uppercase(), tone = SettingsTone.INFO),
                ),
            ),
            SettingsCardGroup(
                id = "subtitles_style",
                title = "Colors & Border",
                entries = listOf(
                    SettingsEntry.SingleChoice(
                        "sub_text_color", "Text Color", selectedId = cinema.subtitleTextColorHex,
                        options = textColors,
                        onSelect = { v -> onUpdate { it.copy(subtitleTextColorHex = v) } },
                    ),
                    SettingsEntry.SingleChoice(
                        "sub_bg_color", "Background Box Color", selectedId = cinema.subtitleBackgroundColorHex,
                        options = bgColors,
                        onSelect = { v -> onUpdate { it.copy(subtitleBackgroundColorHex = v) } },
                    ),
                    SettingsEntry.SingleChoice(
                        "sub_border_color", "Outline Color", selectedId = cinema.subtitleBorderColorHex,
                        options = borderColors,
                        onSelect = { v -> onUpdate { it.copy(subtitleBorderColorHex = v) } },
                    ),
                    SettingsEntry.SliderStep(
                        "sub_border_width", "Outline Width", value = cinema.subtitleBorderWidth.toFloat(), valueRange = 0f..8f, steps = 16,
                        valueFormatter = { "%.1f px".format(it) },
                        onValueChange = { v -> onUpdate { it.copy(subtitleBorderWidth = v.toDouble()) } },
                    ),
                ),
            ),
            SettingsCardGroup(
                id = "subtitles_layout",
                title = "Position & Margins",
                entries = listOf(
                    SettingsEntry.SingleChoice(
                        "sub_anchor", "Vertical Anchor", selectedId = cinema.subtitleAnchor.wireName,
                        options = SubtitleAnchor.entries.map { SettingsChoiceOption(it.wireName, it.name) },
                        onSelect = { v -> onUpdate { it.copy(subtitleAnchor = SubtitleAnchor.fromWire(v)) } },
                    ),
                    SettingsEntry.SliderStep(
                        "sub_position", "Vertical Position", value = cinema.subtitlePositionPercent.toFloat(), valueRange = 50f..100f, steps = 25,
                        valueFormatter = { "${it.toInt()}%" },
                        onValueChange = { v -> onUpdate { it.copy(subtitlePositionPercent = v.toInt()) } },
                    ),
                    SettingsEntry.SliderStep(
                        "sub_margin_v", "Vertical Margin", value = cinema.subtitleMarginVertical.toFloat(), valueRange = 0f..200f, steps = 20,
                        valueFormatter = { "${it.toInt()} px" },
                        onValueChange = { v -> onUpdate { it.copy(subtitleMarginVertical = v.toInt()) } },
                    ),
                    SettingsEntry.SliderStep(
                        "sub_margin_h", "Horizontal Margin", value = cinema.subtitleMarginHorizontal.toFloat(), valueRange = 0f..200f, steps = 20,
                        valueFormatter = { "${it.toInt()} px" },
                        onValueChange = { v -> onUpdate { it.copy(subtitleMarginHorizontal = v.toInt()) } },
                    ),
                ),
            ),
        ),
    )
}
