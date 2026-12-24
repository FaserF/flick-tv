// SPDX-License-Identifier: MIT
package app.flick.tv.settings

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.phone.PhoneHaptics
import app.flick.tv.phone.PhoneMonetTheme
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsFormFactor
import de.faserf.settingsui.SettingsSection
import kotlinx.coroutines.CancellationException

/**
 * Material-You-themed exact-section settings host used when deep-linking from
 * Home Edit Overview / shortcuts (`initialSectionId != null`).
 * Provides a one-tap "All Settings" button transitioning cleanly to [AdaptiveFaserfSettingsHost].
 */
@Composable
fun DeepLinkedSettingsSectionHost(
    section: SettingsSection,
    isTv: Boolean,
    useDynamicColor: Boolean,
    onOpenAllSettings: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val formFactor = if (isTv) SettingsFormFactor.TV else SettingsFormFactor.PHONE
    var backProgress by remember { mutableFloatStateOf(0f) }
    var activeChoice by remember { mutableStateOf<SettingsEntry.SingleChoice?>(null) }
    var activeSubPage by remember { mutableStateOf<SettingsEntry.SubPage?>(null) }

    PredictiveBackHandler { flow ->
        try {
            var crossed = false
            flow.collect { ev ->
                backProgress = ev.progress
                if (!crossed && ev.progress > 0.35f) {
                    crossed = true
                    PhoneHaptics.tick(view)
                }
            }
            backProgress = 0f
            if (activeSubPage != null) activeSubPage = null else onExit()
        } catch (_: CancellationException) {
            backProgress = 0f
        }
    }

    PhoneMonetTheme(useDynamicColor = useDynamicColor) {
        val scheme = MaterialTheme.colorScheme
        val displayTitle = activeSubPage?.title ?: section.title
        val groups = activeSubPage?.groups ?: section.groups

        Column(
            modifier = modifier
                .fillMaxSize()
                .graphicsLayer {
                    val s = 1f - backProgress * 0.05f
                    scaleX = s
                    scaleY = s
                    alpha = 1f - backProgress * 0.14f
                }
                .background(scheme.background)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    IconButton(onClick = { if (activeSubPage != null) activeSubPage = null else onExit() }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = scheme.onBackground)
                    }
                    Column {
                        Text(displayTitle, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, color = scheme.onBackground)
                        val sub = activeSubPage?.summary ?: section.subtitle
                        if (!sub.isNullOrBlank()) {
                            Text(sub, fontSize = 12.sp, color = scheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
                FilledTonalButton(
                    onClick = onOpenAllSettings,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Icon(Icons.Rounded.Apps, null)
                    Spacer(Modifier.width(6.dp))
                    Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.settings_all_settings))
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = if (isTv) 32.dp else 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                groups.forEach { group ->
                    val visibleEntries = group.entries.filter { it.isVisibleOn(formFactor) }
                    if (visibleEntries.isNotEmpty()) {
                        DeepLinkCardGroup(
                            group = group,
                            entries = visibleEntries,
                            onOpenChoice = { activeChoice = it },
                            onOpenSubPage = { activeSubPage = it },
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }

        activeChoice?.let { choice ->
            AlertDialog(
                onDismissRequest = { activeChoice = null },
                title = { Text(choice.title) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        choice.options.forEach { opt ->
                            val isSelected = opt.id == choice.selectedId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (isSelected) scheme.primaryContainer else scheme.surfaceContainer)
                                    .clickable {
                                        choice.onSelect(opt.id)
                                        activeChoice = null
                                    }
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        opt.label,
                                        color = if (isSelected) scheme.onPrimaryContainer else scheme.onSurface,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                    if (!opt.subtitle.isNullOrBlank()) {
                                        Text(
                                            opt.subtitle!!,
                                            fontSize = 12.sp,
                                            color = if (isSelected) scheme.onPrimaryContainer.copy(alpha = 0.8f) else scheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                if (isSelected) Icon(Icons.Rounded.Check, null, tint = scheme.onPrimaryContainer)
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { activeChoice = null }) { Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.settings_close)) } },
            )
        }
    }
}

@Composable
private fun DeepLinkCardGroup(
    group: SettingsCardGroup,
    entries: List<SettingsEntry>,
    onOpenChoice: (SettingsEntry.SingleChoice) -> Unit,
    onOpenSubPage: (SettingsEntry.SubPage) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!group.title.isNullOrBlank()) {
            Text(
                text = group.title!!,
                color = scheme.primary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 10.dp),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(scheme.surfaceContainer),
        ) {
            entries.forEachIndexed { idx, entry ->
                if (idx > 0) {
                    HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.35f), modifier = Modifier.padding(horizontal = 16.dp))
                }
                when (entry) {
                    is SettingsEntry.Toggle -> {
                        var localChecked by remember(entry.id, entry.checked) { mutableStateOf(entry.checked) }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = entry.enabled) {
                                    val next = !localChecked
                                    localChecked = next
                                    entry.onCheckedChange(next)
                                }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(entry.title, color = scheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                entry.resolvedSummary()?.let { Text(it, color = scheme.onSurfaceVariant, fontSize = 12.5.sp) }
                            }
                            Switch(
                                checked = localChecked,
                                enabled = entry.enabled,
                                onCheckedChange = {
                                    localChecked = it
                                    entry.onCheckedChange(it)
                                },
                            )
                        }
                    }
                    is SettingsEntry.SingleChoice -> Row(
                        modifier = Modifier.fillMaxWidth().clickable { onOpenChoice(entry) }.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.title, color = scheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(entry.selectedLabel(), color = scheme.primary, fontSize = 12.5.sp)
                        }
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = scheme.onSurfaceVariant)
                    }
                    is SettingsEntry.Action -> Row(
                        modifier = Modifier.fillMaxWidth().clickable { entry.onClick() }.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                entry.title,
                                color = if (entry.destructive) scheme.error else scheme.onSurface,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            entry.summary?.let { Text(it, color = scheme.onSurfaceVariant, fontSize = 12.5.sp) }
                        }
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = scheme.onSurfaceVariant)
                    }
                    is SettingsEntry.OsSystemEntry -> Row(
                        modifier = Modifier.fillMaxWidth().clickable { entry.onOpen() }.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.title, color = scheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            entry.summary?.let { Text(it, color = scheme.onSurfaceVariant, fontSize = 12.5.sp) }
                        }
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = scheme.onSurfaceVariant)
                    }
                    is SettingsEntry.SubPage -> Row(
                        modifier = Modifier.fillMaxWidth().clickable { onOpenSubPage(entry) }.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.title, color = scheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            entry.summary?.let { Text(it, color = scheme.onSurfaceVariant, fontSize = 12.5.sp) }
                        }
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = scheme.onSurfaceVariant)
                    }
                    is SettingsEntry.SliderStep -> {
                        var sliderVal by remember(entry.id, entry.value) { mutableFloatStateOf(entry.value) }
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(entry.title, color = scheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Text(entry.valueFormatter(sliderVal), color = scheme.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Slider(
                                value = sliderVal.coerceIn(entry.valueRange.start, entry.valueRange.endInclusive),
                                onValueChange = { sliderVal = it; entry.onValueChange(it) },
                                valueRange = entry.valueRange,
                                steps = entry.steps,
                            )
                        }
                    }
                    is SettingsEntry.StatusPill -> Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .let { mod -> if (entry.onClick != null) mod.clickable { entry.onClick?.invoke() } else mod }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.title, color = scheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            entry.summary?.let { Text(it, color = scheme.onSurfaceVariant, fontSize = 12.5.sp) }
                        }
                        Box(
                            modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(scheme.secondaryContainer).padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(entry.statusLabel, color = scheme.onSecondaryContainer, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}
