// SPDX-License-Identifier: MIT
package app.flick.tv.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsIconsAndPalette
import de.faserf.settingsui.SettingsSegmentedShapeSpec

@Composable
internal fun DeepLinkCardGroup(
    group: SettingsCardGroup,
    entries: List<SettingsEntry>,
    isDark: Boolean,
    onOpenChoice: (SettingsEntry.SingleChoice) -> Unit,
    onOpenSubPage: (SettingsEntry.SubPage) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth()) {
        if (!group.title.isNullOrBlank()) {
            Text(
                text = group.title!!,
                style = MaterialTheme.typography.labelLarge,
                color = scheme.primary,
                modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentedShapeSpec.ITEM_GAP_DP.dp)) {
            entries.forEachIndexed { idx, entry ->
                DeepLinkEntryCard(
                    entry = entry,
                    shape = SettingsIconsAndPalette.segmentedShape(idx, entries.size),
                    isDark = isDark,
                    onOpenChoice = onOpenChoice,
                    onOpenSubPage = onOpenSubPage,
                )
            }
        }
    }
}

@Composable
internal fun DeepLinkEntryCard(
    entry: SettingsEntry,
    shape: RoundedCornerShape,
    isDark: Boolean,
    onOpenChoice: (SettingsEntry.SingleChoice) -> Unit,
    onOpenSubPage: (SettingsEntry.SubPage) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val (iconBg, iconTint) = SettingsIconsAndPalette.tintPair(entry.iconTint, isDark)
    var localChecked by remember(entry.id, (entry as? SettingsEntry.Toggle)?.checked) {
        mutableStateOf((entry as? SettingsEntry.Toggle)?.checked == true)
    }
    var sliderVal by remember(entry.id, (entry as? SettingsEntry.SliderStep)?.value) {
        mutableFloatStateOf((entry as? SettingsEntry.SliderStep)?.value ?: 0f)
    }

    val onRowClick: (() -> Unit)? = when (entry) {
        is SettingsEntry.Toggle -> if (entry.enabled) {
            {
                val next = !localChecked
                localChecked = next
                entry.onCheckedChange(next)
            }
        } else {
            null
        }
        is SettingsEntry.SingleChoice -> ({ onOpenChoice(entry) })
        is SettingsEntry.Action -> entry.onClick
        is SettingsEntry.OsSystemEntry -> entry.onOpen
        is SettingsEntry.SubPage -> ({ onOpenSubPage(entry) })
        is SettingsEntry.StatusPill -> entry.onClick
        is SettingsEntry.SliderStep -> null
    }

    val subtitle = when (entry) {
        is SettingsEntry.Toggle -> if (localChecked) entry.summaryOn ?: entry.summary else entry.summaryOff ?: entry.summary
        is SettingsEntry.SingleChoice -> entry.selectedLabel()
        is SettingsEntry.SliderStep -> entry.summary
        else -> entry.summary
    }

    Surface(
        shape = shape,
        color = scheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .then(if (onRowClick != null) Modifier.clickable(onClick = onRowClick) else Modifier),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(40.dp).clip(CircleShape).background(iconBg),
                ) {
                    Icon(
                        imageVector = SettingsIconsAndPalette.iconFor(entry.iconKey),
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.title,
                        fontSize = 16.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Normal,
                        color = if (entry is SettingsEntry.Action && entry.destructive) scheme.error else scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            fontSize = 13.sp,
                            lineHeight = 17.sp,
                            color = scheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                when (entry) {
                    is SettingsEntry.Toggle -> {
                        Spacer(Modifier.width(10.dp))
                        Switch(
                            checked = localChecked,
                            enabled = entry.enabled,
                            onCheckedChange = {
                                localChecked = it
                                entry.onCheckedChange(it)
                            },
                            thumbContent = {
                                Icon(
                                    imageVector = if (localChecked) Icons.Rounded.Check else Icons.Rounded.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize),
                                )
                            },
                        )
                    }
                    is SettingsEntry.StatusPill -> {
                        Spacer(Modifier.width(10.dp))
                        val (bg, tint) = SettingsIconsAndPalette.tintPair(entry.tone, isDark)
                        Surface(shape = RoundedCornerShape(999.dp), color = bg) {
                            Text(entry.statusLabel, color = tint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                        }
                    }
                    is SettingsEntry.Action -> entry.badge?.let { badge ->
                        Spacer(Modifier.width(10.dp))
                        val (bg, tint) = SettingsIconsAndPalette.tintPair(badge.tone, isDark)
                        Surface(shape = RoundedCornerShape(999.dp), color = bg) {
                            Text(badge.label, color = tint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                        }
                    }
                    is SettingsEntry.SliderStep -> {
                        Spacer(Modifier.width(10.dp))
                        Text(entry.valueFormatter(sliderVal), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                    }
                    is SettingsEntry.SingleChoice, is SettingsEntry.OsSystemEntry, is SettingsEntry.SubPage -> Unit
                }
            }
            if (entry is SettingsEntry.SliderStep) {
                Spacer(Modifier.height(6.dp))
                Slider(value = sliderVal.coerceIn(entry.valueRange.start, entry.valueRange.endInclusive), onValueChange = { sliderVal = it; entry.onValueChange(it) }, valueRange = entry.valueRange, steps = entry.steps, modifier = Modifier.padding(start = 54.dp))
            }
        }
    }
}
