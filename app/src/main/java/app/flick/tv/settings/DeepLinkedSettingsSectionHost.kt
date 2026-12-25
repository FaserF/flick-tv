// SPDX-License-Identifier: MIT
package app.flick.tv.settings

import android.os.Build
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import app.flick.tv.phone.PhoneHaptics
import de.faserf.designsystem.tokens.FaserfEco
import de.faserf.designsystem.tokens.FaserfShapes
import de.faserf.designsystem.tokens.FaserfTheme
import de.faserf.designsystem.tokens.FaserfTypography
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsFormFactor
import de.faserf.settingsui.SettingsIconsAndPalette
import de.faserf.settingsui.SettingsSection
import de.faserf.settingsui.SettingsSegmentedShapeSpec
import kotlinx.coroutines.CancellationException

/**
 * Pixel Android 17 Expressive exact-section settings host used when deep-linking from
 * Home Edit Overview / shortcuts (`initialSectionId != null`).
 * Shares the exact unified dark/Monet surface, segmented 28.dp/6.dp card groups, and
 * solid-pastel circular icons with [de.faserf.settingsui.Pixel11ProSettingsShell].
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
    val context = LocalContext.current
    val isDark = isTv || isSystemInDarkTheme()
    val useSystemDynamic = useDynamicColor && !isTv && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    if (useSystemDynamic) {
        val dynamicScheme = remember(isDark, context) {
            if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        MaterialTheme(
            colorScheme = dynamicScheme,
            typography = FaserfTypography,
            shapes = FaserfShapes,
        ) {
            DeepLinkedSettingsContent(
                section = section,
                isTv = isTv,
                isDark = isDark,
                onOpenAllSettings = onOpenAllSettings,
                onExit = onExit,
                modifier = modifier,
            )
        }
    } else {
        FaserfTheme(eco = FaserfEco.APP, darkTheme = isDark) {
            DeepLinkedSettingsContent(
                section = section,
                isTv = isTv,
                isDark = isDark,
                onOpenAllSettings = onOpenAllSettings,
                onExit = onExit,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun DeepLinkedSettingsContent(
    section: SettingsSection,
    isTv: Boolean,
    isDark: Boolean,
    onOpenAllSettings: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val scheme = MaterialTheme.colorScheme
    val formFactor = if (isTv) SettingsFormFactor.TV else SettingsFormFactor.PHONE
    var backProgress by remember { mutableFloatStateOf(0f) }
    var activeChoiceId by remember { mutableStateOf<String?>(null) }
    var activeSubPageId by remember { mutableStateOf<String?>(null) }

    val activeSubPage = remember(section, activeSubPageId) {
        val targetId = activeSubPageId ?: return@remember null
        fun walk(list: List<SettingsCardGroup>): SettingsEntry.SubPage? {
            for (g in list) {
                for (e in g.entries) {
                    if (e is SettingsEntry.SubPage) {
                        if (e.id == targetId) return e
                        walk(e.groups)?.let { return it }
                    }
                }
            }
            return null
        }
        walk(section.groups)
    }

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
            if (activeSubPageId != null) activeSubPageId = null else onExit()
        } catch (_: CancellationException) {
            backProgress = 0f
        }
    }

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
            .background(scheme.surfaceContainerLowest)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 16.dp, top = 10.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                IconButton(onClick = { if (activeSubPageId != null) activeSubPageId = null else onExit() }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = scheme.onSurface,
                    )
                }
                Spacer(Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayTitle,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Medium,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val sub = activeSubPage?.summary ?: section.subtitle
                    if (!sub.isNullOrBlank()) {
                        Text(
                            text = sub,
                            fontSize = 13.sp,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Surface(
                onClick = onOpenAllSettings,
                shape = RoundedCornerShape(999.dp),
                color = scheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.5f)),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = stringResource(R.string.settings_all_settings),
                        tint = scheme.onSurface,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.settings_all_settings),
                        color = scheme.onSurface,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (isTv) 32.dp else 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(SettingsSegmentedShapeSpec.GROUP_GAP_DP.dp),
        ) {
            groups.forEach { group ->
                val visibleEntries = group.entries.filter { it.isVisibleOn(formFactor) }
                if (visibleEntries.isNotEmpty()) {
                    DeepLinkCardGroup(
                        group = group,
                        entries = visibleEntries,
                        isDark = isDark,
                        onOpenChoice = { activeChoiceId = it.id },
                        onOpenSubPage = { activeSubPageId = it.id },
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    val activeChoice = remember(groups, activeChoiceId) {
        val targetId = activeChoiceId ?: return@remember null
        groups.asSequence().flatMap { it.entries.asSequence() }
            .filterIsInstance<SettingsEntry.SingleChoice>()
            .firstOrNull { it.id == targetId }
    }
    activeChoice?.let { choice ->
        AlertDialog(
            onDismissRequest = { activeChoiceId = null },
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
                                    activeChoiceId = null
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
            confirmButton = {
                TextButton(onClick = { activeChoiceId = null }) {
                    Text(stringResource(R.string.settings_close))
                }
            },
        )
    }
}
