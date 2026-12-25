// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.videoengine.SponsorAction
import de.faserf.videoengine.SponsorCategory
import de.faserf.videoengine.VideoAudioTrack
import de.faserf.videoengine.VideoCaptionTrack
import de.faserf.videoengine.VideoPlayerEngineMode
import de.faserf.videoengine.VideoSettingsConfig
import de.faserf.videohub.R
import de.faserf.videohub.VideoHubDesign

private val QUALITY_OPTIONS = listOf("auto", "2160p", "1440p", "1080p", "720p", "480p", "360p")
private val CODEC_OPTIONS = listOf("auto", "av01", "vp9", "h264")
private val SPEED_OPTIONS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
private val BOOST_DB_OPTIONS = listOf(0, 3, 6, 9, 12)
private val TRANSLATE_LANG_OPTIONS = listOf("" to "Off", "en" to "EN", "de" to "DE", "es" to "ES", "fr" to "FR", "ja" to "JA")

/**
 * Slide-over in-player Quick-Settings drawer for engine switching (Media3/libmpv),
 * quality/codec/speed, original audio, subtitles + auto-translate, zoom-to-fill,
 * DRC/volume boost, SponsorBlock, DeArrow/RYD, AFR/HDR/Ambient Glow, and handoff.
 */
@Composable
fun VideoPlayerQuickDrawer(
    settings: VideoSettingsConfig,
    audioTracks: List<VideoAudioTrack>,
    captionTracks: List<VideoCaptionTrack>,
    selectedAudioTrackId: String?,
    selectedCaptionLang: String?,
    translateToLang: String = "",
    zoomToFill: Boolean = false,
    drcNormalization: Boolean = false,
    volumeBoostDb: Int = 0,
    onUpdateSettings: ((VideoSettingsConfig) -> VideoSettingsConfig) -> Unit,
    onSelectAudioTrack: (VideoAudioTrack?) -> Unit,
    onSelectCaption: (VideoCaptionTrack?) -> Unit,
    onSelectTranslateLang: (String) -> Unit = {},
    onToggleZoomFill: (Boolean) -> Unit = {},
    onToggleDrcNormalization: (Boolean) -> Unit = {},
    onSelectVolumeBoostDb: (Int) -> Unit = {},
    onAddBookmark: () -> Unit,
    onAudioOnlyHandoff: (() -> Unit)?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .width(340.dp)
            .fillMaxHeight()
            .background(VideoHubDesign.SurfaceElevated.copy(alpha = 0.96f))
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.video_quick_settings), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, stringResource(R.string.video_close), tint = Color.White) }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = onAddBookmark, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.video_add_bookmark), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (onAudioOnlyHandoff != null) {
                Button(onClick = onAudioOnlyHandoff, colors = ButtonDefaults.buttonColors(containerColor = VideoHubDesign.AccentBlue), modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Headphones, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.video_audio_only), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

        SectionLabel(stringResource(R.string.video_engine_label))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DrawerChip(stringResource(R.string.video_engine_media3), settings.playerEngine == VideoPlayerEngineMode.MEDIA3) {
                onUpdateSettings { it.copy(playerEngine = VideoPlayerEngineMode.MEDIA3) }
            }
            DrawerChip(stringResource(R.string.video_engine_libmpv), settings.playerEngine == VideoPlayerEngineMode.LIBMPV) {
                onUpdateSettings { it.copy(playerEngine = VideoPlayerEngineMode.LIBMPV) }
            }
        }

        SectionLabel(stringResource(R.string.video_quality_label))
        ChipRow(QUALITY_OPTIONS, settings.maxResolution, { if (it == "auto") stringResource(R.string.video_auto) else it }) { q ->
            onUpdateSettings { it.copy(maxResolution = q, force4k = q == "2160p") }
        }

        SectionLabel(stringResource(R.string.video_codec_label))
        ChipRow(CODEC_OPTIONS, settings.preferredCodec, { if (it == "auto") stringResource(R.string.video_auto) else it.uppercase() }) { c ->
            onUpdateSettings { it.copy(preferredCodec = c) }
        }

        SectionLabel(stringResource(R.string.video_speed_label))
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SPEED_OPTIONS.forEach { spd ->
                DrawerChip("${spd}x", kotlin.math.abs(settings.defaultSpeed - spd) < 0.01f) {
                    onUpdateSettings { it.copy(defaultSpeed = spd) }
                }
            }
        }
        ToggleRow(stringResource(R.string.video_pitch_lock), settings.pitchLock) { c -> onUpdateSettings { it.copy(pitchLock = c) } }
        ToggleRow(stringResource(R.string.video_zoom_fill), zoomToFill, onToggleZoomFill)

        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
        ToggleRow(stringResource(R.string.video_original_audio), settings.forceOriginalAudio) { c -> onUpdateSettings { it.copy(forceOriginalAudio = c) } }
        ToggleRow(stringResource(R.string.video_audio_drc_norm), drcNormalization, onToggleDrcNormalization)
        SectionLabel(stringResource(R.string.video_audio_boost, volumeBoostDb))
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            BOOST_DB_OPTIONS.forEach { db ->
                DrawerChip(if (db == 0) stringResource(R.string.video_off) else "+${db}dB", volumeBoostDb == db) { onSelectVolumeBoostDb(db) }
            }
        }

        if (audioTracks.isNotEmpty()) {
            SectionLabel(stringResource(R.string.video_audio_track_label))
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                audioTracks.forEach { track ->
                    val label = track.displayName.ifBlank { track.languageCode.ifBlank { track.id } }
                    DrawerChip(label, selectedAudioTrackId == track.id) { onSelectAudioTrack(track) }
                }
            }
        }

        if (captionTracks.isNotEmpty()) {
            SectionLabel(stringResource(R.string.video_subtitles_label))
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DrawerChip(stringResource(R.string.video_off), selectedCaptionLang.isNullOrBlank()) { onSelectCaption(null) }
                captionTracks.forEach { cap ->
                    DrawerChip(cap.name.ifBlank { cap.languageCode }, selectedCaptionLang == cap.languageCode) { onSelectCaption(cap) }
                }
            }
            SectionLabel(stringResource(R.string.video_auto_translate))
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TRANSLATE_LANG_OPTIONS.forEach { (code, label) ->
                    DrawerChip(label, translateToLang.equals(code, ignoreCase = true)) { onSelectTranslateLang(code) }
                }
            }
        }

        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
        ToggleRow(stringResource(R.string.video_sponsorblock_label), settings.sponsorBlockEnabled) { c -> onUpdateSettings { it.copy(sponsorBlockEnabled = c) } }
        if (settings.sponsorBlockEnabled) {
            SponsorCategory.entries.forEach { cat ->
                val action = settings.sponsorActionFor(cat)
                Row(
                    modifier = Modifier.fillMaxWidth().clickable {
                        val nextAction = when (action) {
                            SponsorAction.AUTO_SKIP -> SponsorAction.TOAST
                            SponsorAction.TOAST -> SponsorAction.MARKER
                            SponsorAction.MARKER -> SponsorAction.OFF
                            SponsorAction.OFF -> SponsorAction.AUTO_SKIP
                        }
                        onUpdateSettings { it.copy(sponsorPolicy = it.sponsorPolicy + (cat to nextAction)) }
                    }.padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(sponsorCategoryLabelRes(cat)), color = VideoHubDesign.sponsorColor(cat), fontSize = 13.sp)
                    Text(action.name, color = Color.White.copy(alpha = 0.78f), fontSize = 11.sp)
                }
            }
        }

        HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
        SectionLabel(stringResource(R.string.video_enhancements_label))
        ToggleRow(stringResource(R.string.video_dearrow_toggle), settings.deArrowEnabled) { c -> onUpdateSettings { it.copy(deArrowEnabled = c) } }
        ToggleRow(stringResource(R.string.video_ryd_toggle), settings.rydEnabled) { c -> onUpdateSettings { it.copy(rydEnabled = c) } }
        ToggleRow(stringResource(R.string.video_stats_for_nerds), settings.statsForNerds) { c -> onUpdateSettings { it.copy(statsForNerds = c) } }
        ToggleRow(stringResource(R.string.video_ambient_glow), settings.ambientGlow) { c -> onUpdateSettings { it.copy(ambientGlow = c) } }
        ToggleRow(stringResource(R.string.video_afr_toggle), settings.afrEnabled) { c -> onUpdateSettings { it.copy(afrEnabled = c) } }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text = text, color = Color.White.copy(alpha = 0.72f), fontSize = 12.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(text = label, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun ChipRow(options: List<String>, selected: String, labelOf: @Composable (String) -> String, onSelect: (String) -> Unit) {
    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { option -> DrawerChip(labelOf(option), selected.equals(option, ignoreCase = true)) { onSelect(option) } }
    }
}

@Composable
private fun DrawerChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(text = label, fontSize = 12.sp, maxLines = 1) },
        shape = RoundedCornerShape(VideoHubDesign.PillRadius),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = VideoHubDesign.AccentRed.copy(alpha = 0.35f),
            selectedLabelColor = Color.White,
            labelColor = Color.White.copy(alpha = 0.8f),
        ),
    )
}

internal fun sponsorCategoryLabelRes(category: SponsorCategory): Int = when (category) {
    SponsorCategory.SPONSOR -> R.string.video_sb_sponsor
    SponsorCategory.SELFPROMO -> R.string.video_sb_selfpromo
    SponsorCategory.INTERACTION -> R.string.video_sb_interaction
    SponsorCategory.INTRO -> R.string.video_sb_intro
    SponsorCategory.OUTRO -> R.string.video_sb_outro
    SponsorCategory.PREVIEW -> R.string.video_sb_preview
    SponsorCategory.MUSIC_OFFTOPIC -> R.string.video_sb_music_offtopic
    SponsorCategory.FILLER -> R.string.video_sb_filler
    SponsorCategory.POI_HIGHLIGHT -> R.string.video_sb_poi_highlight
}
